import {
  type ArtworkId,
  absurd,
  type ComponentKey,
  type CustomerId,
  dec,
  type EmployeeId,
  err,
  type Instant,
  LocalizedString,
  Money,
  type NonEmptyString,
  ok,
  type Quantity,
  type Result,
  TaxRate,
} from '@mpb/shared'
import { type OrderAccessKey, OrderLineId } from './ids.ts'
import { type LinePriceSnapshot, type OrderLine, ProductionNote } from './lines.ts'
import {
  type EditOrderLineCmd,
  type OrderActor,
  type OrderError,
  OrderStatus,
  type OrderStatusKind,
  OrderView,
  type PlaceOrderCmd,
} from './orders.ts'
import type { PaymentStatus } from './payment.ts'
import { orderTotals } from './totals.ts'

/** The order aggregate as stored: the public view plus the status to restore after `OnHold`. */
const schema = OrderView.extend({ previousStatusBeforeHold: OrderStatus.optional() })
export type Order = OrderView & { previousStatusBeforeHold?: OrderStatus | undefined }

type Changed = Result<Order, OrderError>

const System: OrderActor = { _tag: 'System' }

/** Records a status event; the status changes when `to` differs. */
const record = (o: Order, to: OrderStatus, actor: OrderActor, note: string | undefined, now: Instant): Order => ({
  ...o,
  status: to,
  statusHistory: [...o.statusHistory, { from: o.status, to, actor, note, occurredAt: now }],
})
const invalid = (o: Order, to: OrderStatus): Changed =>
  err({ _tag: 'InvalidStatusTransition', orderId: o.id, from: o.status, to })

/** Statuses each stage can be entered from. */
const allowedFrom: Record<OrderStatusKind, readonly OrderStatusKind[]> = {
  Placed: [],
  AwaitingPayment: [],
  Confirmed: [],
  Accepted: ['Placed', 'AwaitingPayment', 'Confirmed'],
  InProduction: ['Confirmed', 'Accepted'],
  ReadyForDispatch: ['Accepted', 'InProduction'],
  Dispatched: ['ReadyForDispatch'],
  Completed: ['Dispatched', 'ReadyForDispatch'],
  OnHold: ['Placed', 'AwaitingPayment', 'Confirmed', 'Accepted', 'InProduction', 'ReadyForDispatch', 'Dispatched'],
  Cancelled: ['Placed', 'AwaitingPayment', 'Confirmed', 'Accepted', 'OnHold'],
}

const paymentLabels: Record<PaymentStatus, string> = {
  Confirmed: 'Payment marked as Paid',
  Pending: 'Payment marked as Unpaid (Pending)',
  Authorized: 'Payment marked as Authorized',
  Failed: 'Payment marked as Failed',
  Refunded: 'Payment marked as Refunded',
}

/** The per-copy price scaled to a new run quantity. */
const rescaled = (price: LinePriceSnapshot, from: Quantity, to: Quantity): LinePriceSnapshot => {
  if (from === to) return price
  const netAmount = Money.rounded(price.netAmount.times(dec(to).dividedBy(from)))
  const taxAmount = TaxRate.taxOnNet(price.taxRate, netAmount)
  return { ...price, netAmount, taxAmount, grossAmount: Money.add(netAmount, taxAmount) }
}

const withLine = (o: Order, line: OrderLine): Order => ({
  ...o,
  lines: o.lines.map(l => (l.lineId === line.lineId ? line : l)),
})
const lineName = (l: OrderLine) => LocalizedString.text(l.product.categoryName, 'En')

/** Order lifecycle: legal state transitions, each recorded in the append-only status history. */
export const Order = Object.assign(schema, {
  /** `accessKey` becomes the order's link secret when it is a guest order (customers' orders have none). */
  place(cmd: PlaceOrderCmd, now: Instant, accessKey: OrderAccessKey): Changed {
    const expected = cmd.lines[0]?.price.currency
    if (!expected) return err({ _tag: 'EmptyCart' })
    const mismatched = cmd.lines.find(l => l.price.currency !== expected)
    if (mismatched) return err({ _tag: 'CurrencyMismatch', expected, actual: mismatched.price.currency })
    const onAccount = cmd.paymentMethod === 'InvoiceOnAccount'
    if (onAccount && !cmd.invoiceApproved) return err({ _tag: 'InvoiceNotAllowed', customerEmail: cmd.customer.email })

    // Approved invoice orders skip AwaitingPayment.
    const status: OrderStatus = { _tag: onAccount ? 'Confirmed' : 'AwaitingPayment' }
    const { customerId, fullName } = cmd.customer
    return ok({
      id: cmd.orderId,
      orderNumber: cmd.orderNumber,
      customer: cmd.customer,
      billingAddress: cmd.billingAddress,
      delivery: cmd.delivery,
      payment: { method: cmd.paymentMethod, status: onAccount ? 'Authorized' : 'Pending' },
      status,
      lines: cmd.lines,
      totals: orderTotals(cmd.lines, cmd.delivery, cmd.appliedPromo),
      customerNote: cmd.customerNote,
      placedAt: now,
      appliedPromo: cmd.appliedPromo,
      statusHistory: [
        {
          to: status,
          actor: { _tag: 'Customer', customerId, name: fullName },
          note: cmd.customerNote,
          occurredAt: now,
        },
      ],
      internalNotes: [],
      accessKey: customerId ? undefined : accessKey,
    })
  },

  confirmPayment(o: Order, reference: string | undefined, now: Instant, actor: OrderActor = System): Changed {
    const paid: Order = {
      ...o,
      payment: {
        ...o.payment,
        status: 'Confirmed',
        externalReference: reference ?? o.payment.externalReference,
        confirmedAt: now,
      },
    }
    const note = reference === undefined ? undefined : `Payment confirmed (${reference})`
    switch (o.status._tag) {
      case 'Placed':
      case 'AwaitingPayment':
        return ok(record(paid, { _tag: 'Confirmed' }, actor, note, now))
      // Staff may confirm the payment after accepting the order or putting it on hold.
      case 'Accepted':
      case 'InProduction':
      case 'ReadyForDispatch':
      case 'OnHold':
        if (o.payment.status !== 'Confirmed') return ok(record(paid, o.status, actor, note ?? 'Payment confirmed', now))
        break
      case 'Confirmed':
      case 'Dispatched':
      case 'Completed':
      case 'Cancelled':
        break
      default:
        return absurd(o.status)
    }
    return invalid(o, { _tag: 'Confirmed' })
  },

  accept: (o: Order, actor: OrderActor, note: string | undefined, now: Instant): Changed =>
    Order.transitionTo(o, { _tag: 'Accepted' }, actor, note, now),

  putOnHold: (o: Order, reason: NonEmptyString, actor: OrderActor, now: Instant): Changed =>
    Order.transitionTo(o, { _tag: 'OnHold', reason }, actor, reason, now),

  resumeFromHold(o: Order, actor: OrderActor, note: string | undefined, now: Instant): Changed {
    if (o.status._tag !== 'OnHold') return err({ _tag: 'OrderNotOnHold', orderId: o.id, currentStatus: o.status })
    const restored = o.previousStatusBeforeHold ?? { _tag: 'Accepted' }
    return ok({ ...record(o, restored, actor, note, now), previousStatusBeforeHold: undefined })
  },

  transitionTo(o: Order, next: OrderStatus, actor: OrderActor, note: string | undefined, now: Instant): Changed {
    if (!allowedFrom[next._tag].includes(o.status._tag)) return invalid(o, next)
    return ok({
      ...record(o, next, actor, note, now),
      previousStatusBeforeHold: next._tag === 'OnHold' ? o.status : undefined,
    })
  },

  setPaymentStatus(
    o: Order,
    next: PaymentStatus,
    reference: string | undefined,
    now: Instant,
    actor: OrderActor,
  ): Changed {
    if (o.status._tag === 'Cancelled' && next !== 'Refunded')
      return err({ _tag: 'OrderAlreadyCancelled', orderId: o.id })
    const given = reference?.trim() ? reference : undefined
    const status: OrderStatus =
      next === 'Confirmed' && o.status._tag === 'AwaitingPayment' ? { _tag: 'Confirmed' } : o.status
    const label = paymentLabels[next]
    return ok({
      ...record(o, status, actor, given ? `${label} (${given})` : label, now),
      payment: {
        ...o.payment,
        status: next,
        externalReference: given ?? o.payment.externalReference,
        confirmedAt: next === 'Confirmed' ? (o.payment.confirmedAt ?? now) : undefined,
      },
    })
  },

  /** Staff edit of a line; the per-copy price follows the run quantity proportionally. */
  editLine(o: Order, cmd: EditOrderLineCmd, actor: OrderActor, now: Instant): Changed {
    if (o.status._tag === 'Dispatched' || OrderStatus.isTerminal(o.status))
      return err({ _tag: 'OrderNotEditable', orderId: o.id, status: o.status })
    const target = o.lines.find(l => l.lineId === cmd.lineId)
    if (!target) return err({ _tag: 'OrderLineNotFound', orderId: o.id, lineId: cmd.lineId })

    const runQuantity = cmd.runQuantity ?? target.runQuantity
    const line: OrderLine = {
      ...target,
      runQuantity,
      copies: cmd.copies ?? target.copies,
      speed: cmd.speed ?? target.speed,
      price: rescaled(target.price, target.runQuantity, runQuantity),
      specNote: cmd.specNote
        ? (cmd.specNote._tag === 'Some' && cmd.specNote.value.trim()) || undefined
        : target.specNote,
    }
    const edited = withLine(o, line)
    const changes = [
      line.runQuantity !== target.runQuantity && `qty ${target.runQuantity}→${line.runQuantity}`,
      line.copies !== target.copies && `copies ${target.copies}→${line.copies}`,
      line.speed !== target.speed && `speed ${target.speed}→${line.speed}`,
      line.specNote !== target.specNote && 'specification note updated',
    ].filter(Boolean)
    const summary = `Edited line ${lineName(target)}: ${changes.join(', ') || 'no changes'}`
    return ok({
      ...record(edited, o.status, actor, summary, now),
      totals: orderTotals(edited.lines, o.delivery, o.appliedPromo),
    })
  },

  addNote: (
    o: Order,
    authorId: EmployeeId,
    authorName: NonEmptyString | undefined,
    text: NonEmptyString,
    now: Instant,
  ): Order => ({ ...o, internalNotes: [...o.internalNotes, { authorId, authorName, text, createdAt: now }] }),

  updateLineProductionNote(
    o: Order,
    lineId: OrderLineId,
    note: string | undefined,
    actor: OrderActor,
    now: Instant,
  ): Changed {
    if (!OrderStatus.allowsCustomerArtworkUpload(o.status))
      return err({ _tag: 'ProductionNoteLocked', orderId: o.id, status: o.status })
    const target = o.lines.find(l => l.lineId === lineId)
    if (!target) return err({ _tag: 'OrderLineNotFound', orderId: o.id, lineId })
    const productionNote = ProductionNote.normalize(note)
    if (productionNote === target.productionNote) return ok(o)
    const summary = `Production instructions ${productionNote ? 'updated' : 'removed'} for line ${lineName(target)}`
    return ok(record(withLine(o, { ...target, productionNote }), o.status, actor, summary, now))
  },

  attachArtwork(o: Order, lineIndex: number, componentKey: ComponentKey, artworkId: ArtworkId): Changed {
    const target = o.lines[lineIndex]
    if (!target)
      return err({ _tag: 'OrderLineNotFound', orderId: o.id, lineId: OrderLineId.unsafe(`index-${lineIndex}`) })
    const line = { ...target, artworkIds: { ...target.artworkIds, [componentKey]: artworkId } }
    return ok({ ...o, lines: o.lines.with(lineIndex, line) })
  },

  /** Links a guest order to an existing customer account, revoking its bearer access key. The frozen checkout contact /
   * billing snapshot is preserved; only `customerId` is attached.
   */
  linkToCustomer(o: Order, customerId: CustomerId, actor: OrderActor, now: Instant): Changed {
    if (o.customer.customerId) return err({ _tag: 'OrderAlreadyLinked', orderId: o.id })
    return ok({
      ...record(o, o.status, actor, 'Order linked to customer account', now),
      customer: { ...o.customer, customerId },
      accessKey: undefined,
    })
  },

  toView: ({ previousStatusBeforeHold: _, ...view }: Order): OrderView => view,
})
