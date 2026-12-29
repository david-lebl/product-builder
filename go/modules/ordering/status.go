package ordering

import (
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// OrderStatus is a stage of the order lifecycle. Values can be compared with ==.
type OrderStatus = wire.Sum[OrderStatusCase]

type OrderStatusCase interface{ orderStatus() }

type (
	Placed           struct{}
	AwaitingPayment  struct{}
	Confirmed        struct{}
	Accepted         struct{}
	InProduction     struct{}
	ReadyForDispatch struct{}
	Dispatched       struct{}
	Completed        struct{}
	OnHold           struct {
		Reason shared.NonEmptyString `json:"reason"`
	}
	Cancelled struct {
		Reason shared.NonEmptyString `json:"reason"`
	}
)

func (Placed) orderStatus()           {}
func (AwaitingPayment) orderStatus()  {}
func (Confirmed) orderStatus()        {}
func (Accepted) orderStatus()         {}
func (InProduction) orderStatus()     {}
func (ReadyForDispatch) orderStatus() {}
func (Dispatched) orderStatus()       {}
func (Completed) orderStatus()        {}
func (OnHold) orderStatus()           {}
func (Cancelled) orderStatus()        {}

var _ = wire.Register(
	wire.Case[Placed, OrderStatusCase]("Placed"),
	wire.Case[AwaitingPayment, OrderStatusCase]("AwaitingPayment"),
	wire.Case[Confirmed, OrderStatusCase]("Confirmed"),
	wire.Case[Accepted, OrderStatusCase]("Accepted"),
	wire.Case[InProduction, OrderStatusCase]("InProduction"),
	wire.Case[ReadyForDispatch, OrderStatusCase]("ReadyForDispatch"),
	wire.Case[Dispatched, OrderStatusCase]("Dispatched"),
	wire.Case[Completed, OrderStatusCase]("Completed"),
	wire.Case[OnHold, OrderStatusCase]("OnHold"),
	wire.Case[Cancelled, OrderStatusCase]("Cancelled"),
)

// StatusOf wraps a status case.
func StatusOf(s OrderStatusCase) OrderStatus { return OrderStatus{V: s} }

// OrderStatusKind is an [OrderStatus] without its reason.
type OrderStatusKind string

const (
	KindPlaced           OrderStatusKind = "Placed"
	KindAwaitingPayment  OrderStatusKind = "AwaitingPayment"
	KindConfirmed        OrderStatusKind = "Confirmed"
	KindAccepted         OrderStatusKind = "Accepted"
	KindInProduction     OrderStatusKind = "InProduction"
	KindReadyForDispatch OrderStatusKind = "ReadyForDispatch"
	KindDispatched       OrderStatusKind = "Dispatched"
	KindCompleted        OrderStatusKind = "Completed"
	KindOnHold           OrderStatusKind = "OnHold"
	KindCancelled        OrderStatusKind = "Cancelled"
)

var OrderStatusKinds = []OrderStatusKind{
	KindPlaced, KindAwaitingPayment, KindConfirmed, KindAccepted, KindInProduction, KindReadyForDispatch, KindDispatched,
	KindCompleted, KindOnHold, KindCancelled,
}

func (x *OrderStatusKind) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "OrderStatusKind", b, OrderStatusKinds)
}

// KindOf relies on a status and its kind sharing their name.
func KindOf(s OrderStatus) OrderStatusKind { return OrderStatusKind(s.CaseName()) }

func (x OrderStatusKind) IsTerminal() bool { return x == KindCompleted || x == KindCancelled }

// AllowsCustomerArtworkUpload is true until the order is accepted: so long customers may upload or replace artwork and
// change their production instructions.
func (x OrderStatusKind) AllowsCustomerArtworkUpload() bool {
	return x == KindPlaced || x == KindAwaitingPayment || x == KindConfirmed
}

type PaymentStatus string

const (
	PaymentPending    PaymentStatus = "Pending"
	PaymentAuthorized PaymentStatus = "Authorized"
	PaymentConfirmed  PaymentStatus = "Confirmed"
	PaymentFailed     PaymentStatus = "Failed"
	PaymentRefunded   PaymentStatus = "Refunded"
)

var PaymentStatuses = []PaymentStatus{
	PaymentPending, PaymentAuthorized, PaymentConfirmed, PaymentFailed, PaymentRefunded,
}

func (x *PaymentStatus) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PaymentStatus", b, PaymentStatuses)
}

type OrderPriority string

const (
	PriorityUrgent   OrderPriority = "Urgent"
	PriorityStandard OrderPriority = "Standard"
	PriorityEconomy  OrderPriority = "Economy"
)

var OrderPriorities = []OrderPriority{PriorityUrgent, PriorityStandard, PriorityEconomy}

func (x *OrderPriority) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "OrderPriority", b, OrderPriorities)
}

// OrderActor is who caused a change of an order.
type OrderActor = wire.Sum[OrderActorCase]

type OrderActorCase interface{ orderActor() }

type (
	SystemActor   struct{}
	CustomerActor struct {
		CustomerId *shared.CustomerId    `json:"customerId,omitzero"` // nil for a guest
		Name       shared.NonEmptyString `json:"name"`
	}
	EmployeeActor struct {
		EmployeeId shared.EmployeeId      `json:"employeeId"`
		Name       *shared.NonEmptyString `json:"name,omitzero"`
	}
)

func (SystemActor) orderActor()   {}
func (CustomerActor) orderActor() {}
func (EmployeeActor) orderActor() {}

var _ = wire.Register(
	wire.Case[SystemActor, OrderActorCase]("System"),
	wire.Case[CustomerActor, OrderActorCase]("Customer"),
	wire.Case[EmployeeActor, OrderActorCase]("Employee"),
)
