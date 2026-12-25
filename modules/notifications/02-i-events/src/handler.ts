import type { ArtworkChangesRequested, ArtworkOwner, ArtworkRejected } from '@mpb/artwork-core'
import {
  type DeliveryInfo,
  type NotificationContent,
  NotificationId,
  type NotificationService,
  type OrderRef,
  type PaymentInfo,
  type PickupPlace,
} from '@mpb/notifications-core'
import type {
  CheckoutOptionsService,
  OrderLine,
  OrderPaymentStatusChanged,
  OrderPlaced,
  OrderService,
  OrderStatusChanged,
  OrderView,
} from '@mpb/ordering-core'
import {
  absurd,
  type ComponentKey,
  type EventBus,
  type EventHandler,
  eventHandler,
  type HandlerAlreadyRegistered,
  Instant,
  LocalizedString,
  type OrderId,
  type Result,
} from '@mpb/shared'
import { CustomerNotificationPolicy } from './policy.ts'

/** When enqueued notifications are sent: `Inline`, right after enqueueing inside the publisher's call (in-memory
 * runtimes, tests, the static demo), or by a separate `Background` dispatcher (the API server).
 */
export type DispatchMode = 'Inline' | 'Background'

/** The events the handler declares to the bus; every other event never reaches it. */
export type Consumed =
  OrderPlaced | OrderStatusChanged | OrderPaymentStatusChanged | ArtworkChangesRequested | ArtworkRejected

/** Name of the handler on the bus; one per bus. */
const NAME = 'customer-notifications'

/** Inbound event adapter (ACL) turning ordering & artwork events into customer notifications: the only component that
 * knows both sides. It decides whether an event is worth a notification ([[CustomerNotificationPolicy]]), reads what
 * the notification needs from the publishing contexts' public APIs and hands a localised content to the outbox.
 */
export const CustomerNotificationHandler = {
  name: NAME,

  /** Subscribes a handler to `bus` for the bus's lifetime; fails if `bus` already has one. */
  register: (
    bus: EventBus,
    notifications: NotificationService,
    orders: OrderService,
    checkout: CheckoutOptionsService,
    dispatch: DispatchMode,
  ): Result<void, HandlerAlreadyRegistered> =>
    bus.register(createCustomerNotificationHandler(notifications, orders, checkout, dispatch)),
}

export function createCustomerNotificationHandler(
  notifications: NotificationService,
  orders: OrderService,
  checkout: CheckoutOptionsService,
  dispatch: DispatchMode,
): EventHandler<Consumed> {
  /** `key` identifies the triggering event within the order (kind of change + time), so the same event is enqueued once
   * while two different changes in the same millisecond (accept, then resume) stay distinct.
   */
  const enqueue = async (order: OrderView, key: string, content: NotificationContent): Promise<void> => {
    const { fullName, language, email } = order.customer
    const id = NotificationId.unsafe(`order/${order.id}/${key}/email`)
    const stored = await notifications.enqueue({
      id,
      recipient: { name: fullName, language, address: { _tag: 'Email', address: email } },
      orderId: order.id,
      content,
    })
    if (!stored.ok) console.warn(`Customer notification ${id} failed to enqueue: ${JSON.stringify(stored.error)}`)
    else if (stored.value && dispatch === 'Inline') await notifications.dispatchDue()
  }

  const findOrder = async (orderId: OrderId): Promise<OrderView | undefined> => {
    const r = await orders.getOrder(orderId)
    if (r.ok) return r.value
    console.warn(`Customer notification skipped, order ${orderId} unavailable: ${JSON.stringify(r.error)}`)
    return undefined
  }

  /** Artwork events only concern customers once the artwork belongs to an order (drafts have no recipient yet). */
  const findOrderLine = async (owner: ArtworkOwner): Promise<{ order: OrderView; line: OrderLine } | undefined> => {
    if (owner._tag === 'Draft') return undefined
    const order = await findOrder(owner.orderId)
    const line = order?.lines[owner.lineIndex]
    if (order && line) return { order, line }
    if (order) console.warn(`Customer notification skipped, order ${owner.orderId} has no line ${owner.lineIndex}`)
    return undefined
  }

  const pickupPlace = async (order: OrderView): Promise<PickupPlace | undefined> => {
    const { delivery } = order
    if (delivery._tag !== 'ShopPickup') return undefined
    const place = (await checkout.listAllPickupLocations()).find(p => (p.id as string) === delivery.locationId)
    if (!place) return undefined
    const text = (s: LocalizedString) => LocalizedString.text(s, order.customer.language)
    return {
      name: text(place.name),
      address: text(place.address),
      openingHours: place.openingHours && text(place.openingHours),
    }
  }

  const courierName = async (order: OrderView): Promise<string | undefined> => {
    const { delivery } = order
    if (delivery._tag !== 'Courier') return undefined
    const option = (await checkout.listAllCourierOptions()).find(
      o => (o.id as string) === delivery.serviceId && o.currency === order.totals.currency,
    )
    return option && LocalizedString.text(option.name, order.customer.language)
  }

  const deliveryInfo = async (order: OrderView): Promise<DeliveryInfo> => {
    const { delivery } = order
    if (delivery._tag === 'ShopPickup')
      return { _tag: 'Pickup', place: (await pickupPlace(order)) ?? { name: delivery.locationId, address: '' } }
    const { street, postalCode, city } = delivery.shippingAddress
    return {
      _tag: 'Courier',
      service: (await courierName(order)) ?? delivery.serviceId,
      address: `${street}, ${postalCode} ${city}`,
    }
  }

  const paymentInfo = async ({ payment, orderNumber, totals }: OrderView): Promise<PaymentInfo> => {
    switch (payment.method) {
      case 'Card':
        return { _tag: 'Card' }
      case 'InvoiceOnAccount':
        return { _tag: 'OnAccount' }
      case 'BankTransferQR': {
        const to = await checkout.generatePaymentInstructions(
          orderNumber,
          payment.method,
          totals.grandTotalGross,
          totals.currency,
        )
        if (to._tag !== 'BankTransferQR') return { _tag: 'Card' }
        const { iban, bic, accountHolder, variableSymbol } = to
        return { _tag: 'BankTransfer', iban, bic, accountHolder, variableSymbol }
      }
      default:
        return absurd(payment.method)
    }
  }

  const orderReceived = async (order: OrderView): Promise<NotificationContent> => ({
    _tag: 'OrderReceived',
    order: refOf(order),
    lines: order.lines.map(line => ({
      description: productName(order, line),
      quantity: line.runQuantity,
      copies: line.copies,
    })),
    totalGross: order.totals.grandTotalGross,
    currency: order.totals.currency,
    delivery: await deliveryInfo(order),
    payment: await paymentInfo(order),
  })

  const handle = async (e: Consumed): Promise<void> => {
    const at = Instant.toMillis(e.occurredAt)
    switch (e._tag) {
      case 'OrderPlaced': {
        const order = await findOrder(e.orderId)
        if (order) await enqueue(order, `placed/${at}`, await orderReceived(order))
        return
      }
      case 'OrderStatusChanged': {
        const order = await findOrder(e.orderId)
        if (!order) return
        const content = await CustomerNotificationPolicy.forStatusChange(e.from, e.to, order, refOf(order), {
          pickupPlace: () => pickupPlace(order),
          courierName: () => courierName(order),
        })
        if (content) await enqueue(order, `status/${e.from._tag}-${e.to._tag}/${at}`, content)
        return
      }
      case 'OrderPaymentStatusChanged': {
        if (e.to !== 'Confirmed') return
        const order = await findOrder(e.orderId)
        if (!order) return
        const { grandTotalGross: amount, currency } = order.totals
        await enqueue(order, `payment/${e.from}-${e.to}/${at}`, {
          _tag: 'PaymentReceived',
          order: refOf(order),
          amount,
          currency,
        })
        return
      }
      case 'ArtworkChangesRequested': {
        const found = await findOrderLine(e.owner)
        if (!found) return
        await enqueue(found.order, `artwork/${e.artworkId}/changes/${at}`, {
          _tag: 'ArtworkChangesRequested',
          order: refOf(found.order),
          item: itemName(found.order, found.line, e.componentKey),
          notes: e.notes,
        })
        return
      }
      case 'ArtworkRejected': {
        const found = await findOrderLine(e.owner)
        if (!found) return
        await enqueue(found.order, `artwork/${e.artworkId}/rejected/${at}`, {
          _tag: 'ArtworkRejected',
          order: refOf(found.order),
          item: itemName(found.order, found.line, e.componentKey),
          reason: e.reason,
        })
        return
      }
      default:
        return absurd(e)
    }
  }

  return eventHandler<Consumed>(
    NAME,
    ['OrderPlaced', 'OrderStatusChanged', 'OrderPaymentStatusChanged', 'ArtworkChangesRequested', 'ArtworkRejected'],
    handle,
  )
}

const refOf = (order: OrderView): OrderRef => ({
  number: order.orderNumber,
  page: order.accessKey === undefined ? { _tag: 'Account' } : { _tag: 'Guest', accessKey: order.accessKey },
})

const productName = (order: OrderView, line: OrderLine): string =>
  LocalizedString.text(line.product.categoryName, order.customer.language)

/** The product, naming the component too when it has several. */
const itemName = (order: OrderView, line: OrderLine, key: ComponentKey): string => {
  const product = productName(order, line)
  return line.product.components.length > 1
    ? `${product} – ${CustomerNotificationPolicy.componentName(key, order.customer.language)}`
    : product
}
