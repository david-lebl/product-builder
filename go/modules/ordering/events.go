package ordering

import "mpbuilder/shared"

// OrderPlaced is published for every new order, before anything else about it.
type OrderPlaced struct {
	OrderId         shared.OrderId
	OrderNumber     OrderNumber
	CustomerId      *shared.CustomerId
	GrandTotalGross shared.Money
	Currency        shared.Currency
	At              shared.Instant
}

// OrderConfirmed hands the order over to production. It is published once, when the order becomes Confirmed (at
// placement for approved invoices).
type OrderConfirmed struct {
	OrderId     shared.OrderId
	OrderNumber OrderNumber
	Lines       []OrderLine
	At          shared.Instant
}

// OrderStatusChanged is published for every change of the lifecycle status, whoever caused it. Actor and Note are those
// of the audit trail.
type OrderStatusChanged struct {
	OrderId     shared.OrderId
	OrderNumber OrderNumber
	From        OrderStatus
	To          OrderStatus
	Actor       OrderActor
	Note        *string
	At          shared.Instant
}

// OrderPaymentStatusChanged is published for every change of the payment status, even if the order status changed too.
type OrderPaymentStatusChanged struct {
	OrderId     shared.OrderId
	OrderNumber OrderNumber
	Method      PaymentMethod
	From        PaymentStatus
	To          PaymentStatus
	At          shared.Instant
}

func (e OrderPlaced) OccurredAt() shared.Instant               { return e.At }
func (e OrderConfirmed) OccurredAt() shared.Instant            { return e.At }
func (e OrderStatusChanged) OccurredAt() shared.Instant        { return e.At }
func (e OrderPaymentStatusChanged) OccurredAt() shared.Instant { return e.At }
