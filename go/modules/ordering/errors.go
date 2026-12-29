package ordering

import (
	"fmt"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Error is a refusal by the ordering context. Any other error it returns is an infrastructure failure.
type Error interface {
	error
	orderingError()
}

type (
	CartLineNotFound struct {
		LineId OrderLineId `json:"lineId"`
	}
	OrderNotFound struct {
		OrderId shared.OrderId `json:"orderId"`
	}
	// OrderLinkNotFound answers every access key that opens no order, a revoked one included.
	OrderLinkNotFound struct{}
	OrderLineNotFound struct {
		OrderId shared.OrderId `json:"orderId"`
		LineId  OrderLineId    `json:"lineId"`
	}
	OrderNotEditable struct {
		OrderId shared.OrderId `json:"orderId"`
		Status  OrderStatus    `json:"status"`
	}
	EmptyCart        struct{}
	CurrencyMismatch struct {
		Expected shared.Currency `json:"expected"`
		Actual   shared.Currency `json:"actual"`
	}
	ArtworkAlreadyInCart struct {
		ArtworkId shared.ArtworkId `json:"artworkId"`
	}
	InvoiceNotAllowed struct {
		CustomerEmail shared.EmailAddress `json:"customerEmail"`
	}
	DeliveryOptionNotFound struct {
		OptionId DeliveryOptionId `json:"optionId"`
	}
	DeliveryOptionUnavailable struct {
		OptionId DeliveryOptionId `json:"optionId"`
		Reason   string           `json:"reason"`
	}
	InvalidStatusTransition struct {
		OrderId shared.OrderId `json:"orderId"`
		From    OrderStatus    `json:"from"`
		To      OrderStatus    `json:"to"`
	}
	OrderAlreadyCancelled struct {
		OrderId shared.OrderId `json:"orderId"`
	}
	OrderNotOnHold struct {
		OrderId       shared.OrderId `json:"orderId"`
		CurrentStatus OrderStatus    `json:"currentStatus"`
	}
	OrderAlreadyLinked struct {
		OrderId shared.OrderId `json:"orderId"`
	}
	ProductionNoteLocked struct {
		OrderId shared.OrderId `json:"orderId"`
		Status  OrderStatus    `json:"status"`
	}
)

var _ = wire.Register(
	wire.Case[CartLineNotFound, Error]("CartLineNotFound"),
	wire.Case[OrderNotFound, Error]("OrderNotFound"),
	wire.Case[OrderLinkNotFound, Error]("OrderLinkNotFound"),
	wire.Case[OrderLineNotFound, Error]("OrderLineNotFound"),
	wire.Case[OrderNotEditable, Error]("OrderNotEditable"),
	wire.Case[EmptyCart, Error]("EmptyCart"),
	wire.Case[CurrencyMismatch, Error]("CurrencyMismatch"),
	wire.Case[ArtworkAlreadyInCart, Error]("ArtworkAlreadyInCart"),
	wire.Case[InvoiceNotAllowed, Error]("InvoiceNotAllowed"),
	wire.Case[DeliveryOptionNotFound, Error]("DeliveryOptionNotFound"),
	wire.Case[DeliveryOptionUnavailable, Error]("DeliveryOptionUnavailable"),
	wire.Case[InvalidStatusTransition, Error]("InvalidStatusTransition"),
	wire.Case[OrderAlreadyCancelled, Error]("OrderAlreadyCancelled"),
	wire.Case[OrderNotOnHold, Error]("OrderNotOnHold"),
	wire.Case[OrderAlreadyLinked, Error]("OrderAlreadyLinked"),
	wire.Case[ProductionNoteLocked, Error]("ProductionNoteLocked"),
)

func (CartLineNotFound) orderingError()          {}
func (OrderNotFound) orderingError()             {}
func (OrderLinkNotFound) orderingError()         {}
func (OrderLineNotFound) orderingError()         {}
func (OrderNotEditable) orderingError()          {}
func (EmptyCart) orderingError()                 {}
func (CurrencyMismatch) orderingError()          {}
func (ArtworkAlreadyInCart) orderingError()      {}
func (InvoiceNotAllowed) orderingError()         {}
func (DeliveryOptionNotFound) orderingError()    {}
func (DeliveryOptionUnavailable) orderingError() {}
func (InvalidStatusTransition) orderingError()   {}
func (OrderAlreadyCancelled) orderingError()     {}
func (OrderNotOnHold) orderingError()            {}
func (OrderAlreadyLinked) orderingError()        {}
func (ProductionNoteLocked) orderingError()      {}

func (e CartLineNotFound) Error() string {
	return fmt.Sprintf("Line '%s' is not in the cart", e.LineId)
}

func (e OrderNotFound) Error() string { return fmt.Sprintf("Order '%s' not found", e.OrderId) }

func (OrderLinkNotFound) Error() string { return "This order link is not valid" }

func (e OrderLineNotFound) Error() string {
	return fmt.Sprintf("Line '%s' not found in order '%s'", e.LineId, e.OrderId)
}

func (e OrderNotEditable) Error() string {
	return fmt.Sprintf("Order '%s' cannot be edited while in status %s", e.OrderId, shared.ShowCase(e.Status))
}

func (EmptyCart) Error() string { return "Cannot place an order from an empty cart" }

func (e CurrencyMismatch) Error() string {
	return fmt.Sprintf("Currency mismatch: expected %s, got %s", e.Expected, e.Actual)
}

func (e ArtworkAlreadyInCart) Error() string {
	return fmt.Sprintf("Artwork '%s' is already attached to another cart line", e.ArtworkId)
}

func (e InvoiceNotAllowed) Error() string {
	return fmt.Sprintf("Customer '%s' is not approved for InvoiceOnAccount payment", e.CustomerEmail)
}

func (e DeliveryOptionNotFound) Error() string {
	return fmt.Sprintf("Delivery option '%s' not found or inactive", e.OptionId)
}

func (e DeliveryOptionUnavailable) Error() string {
	return fmt.Sprintf("Delivery option '%s' is unavailable: %s", e.OptionId, e.Reason)
}

func (e InvalidStatusTransition) Error() string {
	return fmt.Sprintf("Cannot transition order '%s' from %s to %s", e.OrderId, shared.ShowCase(e.From), shared.ShowCase(e.To))
}

func (e OrderAlreadyCancelled) Error() string {
	return fmt.Sprintf("Order '%s' is already cancelled", e.OrderId)
}

func (e OrderNotOnHold) Error() string {
	return fmt.Sprintf("Order '%s' is not on hold (current status: %s)", e.OrderId, shared.ShowCase(e.CurrentStatus))
}

func (e OrderAlreadyLinked) Error() string {
	return fmt.Sprintf("Order '%s' is already linked to a customer account", e.OrderId)
}

func (e ProductionNoteLocked) Error() string {
	return fmt.Sprintf("Production instructions of order '%s' can no longer be changed (status: %s)",
		e.OrderId, shared.ShowCase(e.Status))
}
