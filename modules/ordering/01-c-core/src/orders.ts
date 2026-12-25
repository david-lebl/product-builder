import {
  Address,
  ArtworkId,
  absurd,
  Currency,
  CustomerId,
  CustomerSegment,
  EmailAddress,
  EmployeeId,
  Instant,
  Language,
  list,
  ManufacturingSpeed,
  Money,
  NonEmptyString,
  OrderId,
  Quantity,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import { DeliverySelection } from './delivery.ts'
import { DeliveryOptionId, OrderAccessKey, OrderLineId, OrderNumber } from './ids.ts'
import { AppliedPromoSnapshot, OrderLine, OrderPriority } from './lines.ts'
import { PaymentMethod, PaymentRecord, PaymentStatus } from './payment.ts'

export const OrderCustomerSnapshot = z.object({
  customerId: CustomerId.optional(),
  segment: CustomerSegment,
  fullName: NonEmptyString,
  email: EmailAddress,
  phone: NonEmptyString.optional(),
  companyName: NonEmptyString.optional(),
  companyRegNo: NonEmptyString.optional(),
  vatId: NonEmptyString.optional(),
  /** The language the customer shopped in; customer e-mails about the order are written in it. */
  language: Language.default('Cs'),
})
export type OrderCustomerSnapshot = z.infer<typeof OrderCustomerSnapshot>

const orderStatus = tagged(
  variant('Placed'),
  variant('AwaitingPayment'),
  variant('Confirmed'),
  variant('Accepted'),
  variant('InProduction'),
  variant('ReadyForDispatch'),
  variant('Dispatched'),
  variant('Completed'),
  variant('OnHold', { reason: NonEmptyString }),
  variant('Cancelled', { reason: NonEmptyString }),
)
export type OrderStatus = z.infer<typeof orderStatus>
export const OrderStatus = Object.assign(orderStatus, {
  kind: (s: OrderStatus): OrderStatusKind => s._tag,
  isTerminal: (s: OrderStatus): boolean => s._tag === 'Completed' || s._tag === 'Cancelled',
  /** Customers may upload or replace print artwork freely while the order has not yet been accepted. */
  allowsCustomerArtworkUpload: (s: OrderStatus): boolean =>
    s._tag === 'Placed' || s._tag === 'AwaitingPayment' || s._tag === 'Confirmed',
  /** `Accepted`, `OnHold(Waiting for stock)`: as error messages print a status. */
  show: (s: OrderStatus): string => ('reason' in s ? `${s._tag}(${s.reason})` : s._tag),
})

export const OrderStatusKind = z.enum([
  'Placed',
  'AwaitingPayment',
  'Confirmed',
  'Accepted',
  'InProduction',
  'ReadyForDispatch',
  'Dispatched',
  'Completed',
  'OnHold',
  'Cancelled',
])
export type OrderStatusKind = z.infer<typeof OrderStatusKind>

export const OrderActor = tagged(
  variant('System'),
  variant('Customer', { customerId: CustomerId.optional(), name: NonEmptyString }),
  variant('Employee', { employeeId: EmployeeId, name: NonEmptyString.optional() }),
)
export type OrderActor = z.infer<typeof OrderActor>

export const OrderStatusEvent = z.object({
  from: OrderStatus.optional(),
  to: OrderStatus,
  actor: OrderActor,
  note: z.string().optional(),
  occurredAt: Instant,
})
export type OrderStatusEvent = z.infer<typeof OrderStatusEvent>

export const OrderInternalNote = z.object({
  authorId: EmployeeId,
  authorName: NonEmptyString.optional(),
  text: NonEmptyString,
  createdAt: Instant,
})
export type OrderInternalNote = z.infer<typeof OrderInternalNote>

export const OrderFilter = z.object({
  /** Any of these; empty = every status. */
  statuses: list(OrderStatusKind),
  paymentStatus: PaymentStatus.optional(),
  customerId: CustomerId.optional(),
  query: z.string().optional(),
})
export type OrderFilter = z.infer<typeof OrderFilter>

export const OrderTotals = z.object({
  linesNetTotal: Money,
  shippingNet: Money,
  taxTotal: Money,
  grandTotalGross: Money,
  currency: Currency,
  promoDiscountNet: Money.default(Money.zero),
})
export type OrderTotals = z.infer<typeof OrderTotals>

const orderView = z.object({
  id: OrderId,
  orderNumber: OrderNumber,
  customer: OrderCustomerSnapshot,
  billingAddress: Address,
  delivery: DeliverySelection,
  payment: PaymentRecord,
  status: OrderStatus,
  /** Never empty. */
  lines: z.array(OrderLine).min(1),
  totals: OrderTotals,
  customerNote: z.string().optional(),
  placedAt: Instant,
  appliedPromo: AppliedPromoSnapshot.optional(),
  statusHistory: list(OrderStatusEvent),
  internalNotes: list(OrderInternalNote),
  /** The secret of a guest order's link; absent for customers' orders (see [[OrderAccessKey]]). */
  accessKey: OrderAccessKey.optional(),
})
export type OrderView = z.infer<typeof orderView>
export const OrderView = Object.assign(orderView, {
  priority: (o: OrderView): OrderPriority => OrderPriority.forLines(o.lines),
  calculatedDeadline: (o: OrderView): Instant => OrderPriority.orderDeadline(o.placedAt, o.lines),
  hasMixedSpeeds: (o: OrderView): boolean => new Set(o.lines.map(l => l.speed)).size > 1,
  isPaid: (o: OrderView): boolean => o.payment.status === 'Confirmed',
})

export const PlaceOrderCmd = z.object({
  orderId: OrderId,
  orderNumber: OrderNumber,
  customer: OrderCustomerSnapshot,
  billingAddress: Address,
  delivery: DeliverySelection,
  paymentMethod: PaymentMethod,
  invoiceApproved: z.boolean(),
  lines: z.array(OrderLine).min(1),
  customerNote: z.string().optional(),
  appliedPromo: AppliedPromoSnapshot.optional(),
})
export type PlaceOrderCmd = z.infer<typeof PlaceOrderCmd>

/** Absent fields stay as they are. */
export const EditOrderLineCmd = z.object({
  orderId: OrderId,
  lineId: OrderLineId,
  runQuantity: Quantity.optional(),
  copies: Quantity.optional(),
  speed: ManufacturingSpeed.optional(),
  /** `Some` sets the note, `None` clears it. */
  specNote: tagged(variant('Some', { value: z.string() }), variant('None')).optional(),
})
export type EditOrderLineCmd = z.infer<typeof EditOrderLineCmd>

const orderError = tagged(
  variant('CartLineNotFound', { lineId: OrderLineId }),
  variant('OrderNotFound', { orderId: OrderId }),
  variant('OrderLinkNotFound'),
  variant('OrderLineNotFound', { orderId: OrderId, lineId: OrderLineId }),
  variant('OrderNotEditable', { orderId: OrderId, status: OrderStatus }),
  variant('EmptyCart'),
  variant('CurrencyMismatch', { expected: Currency, actual: Currency }),
  variant('ArtworkAlreadyInCart', { artworkId: ArtworkId }),
  variant('InvoiceNotAllowed', { customerEmail: EmailAddress }),
  variant('DeliveryOptionNotFound', { optionId: DeliveryOptionId }),
  variant('DeliveryOptionUnavailable', { optionId: DeliveryOptionId, reason: z.string() }),
  variant('InvalidStatusTransition', { orderId: OrderId, from: OrderStatus, to: OrderStatus }),
  variant('OrderAlreadyCancelled', { orderId: OrderId }),
  variant('OrderNotOnHold', { orderId: OrderId, currentStatus: OrderStatus }),
  variant('OrderAlreadyLinked', { orderId: OrderId }),
  variant('ProductionNoteLocked', { orderId: OrderId, status: OrderStatus }),
)
export type OrderError = z.infer<typeof orderError>
export const OrderError = Object.assign(orderError, {
  message: (e: OrderError): string => {
    switch (e._tag) {
      case 'CartLineNotFound':
        return `Line '${e.lineId}' is not in the cart`
      case 'OrderNotFound':
        return `Order '${e.orderId}' not found`
      case 'OrderLinkNotFound':
        return 'This order link is not valid'
      case 'OrderLineNotFound':
        return `Line '${e.lineId}' not found in order '${e.orderId}'`
      case 'OrderNotEditable':
        return `Order '${e.orderId}' cannot be edited while in status ${OrderStatus.show(e.status)}`
      case 'EmptyCart':
        return 'Cannot place an order from an empty cart'
      case 'CurrencyMismatch':
        return `Currency mismatch: expected ${e.expected}, got ${e.actual}`
      case 'ArtworkAlreadyInCart':
        return `Artwork '${e.artworkId}' is already attached to another cart line`
      case 'InvoiceNotAllowed':
        return `Customer '${e.customerEmail}' is not approved for InvoiceOnAccount payment`
      case 'DeliveryOptionNotFound':
        return `Delivery option '${e.optionId}' not found or inactive`
      case 'DeliveryOptionUnavailable':
        return `Delivery option '${e.optionId}' is unavailable: ${e.reason}`
      case 'InvalidStatusTransition':
        return `Cannot transition order '${e.orderId}' from ${OrderStatus.show(e.from)} to ${OrderStatus.show(e.to)}`
      case 'OrderAlreadyCancelled':
        return `Order '${e.orderId}' is already cancelled`
      case 'OrderNotOnHold':
        return `Order '${e.orderId}' is not on hold (current status: ${OrderStatus.show(e.currentStatus)})`
      case 'OrderAlreadyLinked':
        return `Order '${e.orderId}' is already linked to a customer account`
      case 'ProductionNoteLocked':
        return `Production instructions of order '${e.orderId}' can no longer be changed (status: ${OrderStatus.show(e.status)})`
      default:
        return absurd(e)
    }
  },
})
