import type { Currency, CustomerId, DomainEvent, Money, OrderId } from '@mpb/shared'
import type { OrderNumber } from './ids.ts'
import type { OrderLine } from './lines.ts'
import type { OrderActor, OrderStatus } from './orders.ts'
import type { PaymentMethod, PaymentStatus } from './payment.ts'

export type OrderPlaced = DomainEvent & {
  readonly _tag: 'OrderPlaced'
  readonly orderId: OrderId
  readonly orderNumber: OrderNumber
  readonly customerId?: CustomerId | undefined
  readonly grandTotalGross: Money
  readonly currency: Currency
}

export type OrderConfirmed = DomainEvent & {
  readonly _tag: 'OrderConfirmed'
  readonly orderId: OrderId
  readonly orderNumber: OrderNumber
  readonly lines: readonly OrderLine[]
}

/** Every change of an order's lifecycle status, whoever caused it (staff, customer or `System`). The actor and note are
 * the ones recorded in the order's status history.
 */
export type OrderStatusChanged = DomainEvent & {
  readonly _tag: 'OrderStatusChanged'
  readonly orderId: OrderId
  readonly orderNumber: OrderNumber
  readonly from: OrderStatus
  readonly to: OrderStatus
  readonly actor: OrderActor
  readonly note?: string | undefined
}

/** Every change of an order's payment status (independent of whether it moved the order status too). */
export type OrderPaymentStatusChanged = DomainEvent & {
  readonly _tag: 'OrderPaymentStatusChanged'
  readonly orderId: OrderId
  readonly orderNumber: OrderNumber
  readonly method: PaymentMethod
  readonly from: PaymentStatus
  readonly to: PaymentStatus
}

export type OrderingEvent = OrderPlaced | OrderConfirmed | OrderStatusChanged | OrderPaymentStatusChanged
