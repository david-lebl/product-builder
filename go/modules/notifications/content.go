package notifications

import (
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// OrderPage is where the customer follows an order: under their account, or on the page of a guest order.
type OrderPage = wire.Sum[OrderPageCase]

type OrderPageCase interface{ orderPage() }

type AccountPage struct{}

// GuestPage is opened by the secret key of its link.
type GuestPage struct {
	AccessKey string `json:"accessKey"`
}

func (AccountPage) orderPage() {}
func (GuestPage) orderPage()   {}

type OrderRef struct {
	Number string    `json:"number"`
	Page   OrderPage `json:"page"`
}

type OrderLineSummary struct {
	Description string `json:"description"`
	Quantity    int    `json:"quantity"`
	Copies      int    `json:"copies"`
}

type PickupPlace struct {
	Name         string  `json:"name"`
	Address      string  `json:"address"`
	OpeningHours *string `json:"openingHours,omitzero"`
}

type DeliveryInfo = wire.Sum[DeliveryInfoCase]

type DeliveryInfoCase interface{ deliveryInfo() }

type Pickup struct {
	Place PickupPlace `json:"place"`
}

type Courier struct {
	Service string `json:"service"`
	Address string `json:"address"`
}

func (Pickup) deliveryInfo()  {}
func (Courier) deliveryInfo() {}

type PaymentInfo = wire.Sum[PaymentInfoCase]

type PaymentInfoCase interface{ paymentInfo() }

// BankTransfer is what the customer needs to pay an unpaid order.
type BankTransfer struct {
	Iban           string  `json:"iban"`
	Bic            *string `json:"bic,omitzero"`
	AccountHolder  string  `json:"accountHolder"`
	VariableSymbol string  `json:"variableSymbol"`
}

type Card struct{}

type OnAccount struct {
	DueDays *int `json:"dueDays,omitzero"`
}

func (BankTransfer) paymentInfo() {}
func (Card) paymentInfo()         {}
func (OnAccount) paymentInfo()    {}

// Content is what a notification is about: the facts a renderer needs, in the language of the customer already. The
// contexts that cause notifications stay unknown to this one. Its case names are the [Kind]s.
type Content = wire.Sum[ContentCase]

type ContentCase interface{ notificationContent() }

type (
	OrderReceived struct {
		Order      OrderRef           `json:"order"`
		Lines      []OrderLineSummary `json:"lines"`
		TotalGross shared.Money       `json:"totalGross"`
		Currency   shared.Currency    `json:"currency"`
		Delivery   DeliveryInfo       `json:"delivery"`
		Payment    PaymentInfo        `json:"payment"`
	}
	PaymentReceived struct {
		Order    OrderRef        `json:"order"`
		Amount   shared.Money    `json:"amount"`
		Currency shared.Currency `json:"currency"`
	}
	OrderAccepted struct {
		Order OrderRef `json:"order"`
	}
	OrderOnHold struct {
		Order  OrderRef `json:"order"`
		Reason string   `json:"reason"`
	}
	OrderResumed struct {
		Order OrderRef `json:"order"`
	}
	ReadyForPickup struct {
		Order OrderRef     `json:"order"`
		Place *PickupPlace `json:"place,omitzero"`
	}
	OrderDispatched struct {
		Order   OrderRef `json:"order"`
		Service *string  `json:"service,omitzero"`
	}
	OrderCancelled struct {
		Order  OrderRef `json:"order"`
		Reason string   `json:"reason"`
	}
	ArtworkChangesRequested struct {
		Order OrderRef `json:"order"`
		Item  string   `json:"item"`
		Notes string   `json:"notes"`
	}
	ArtworkRejected struct {
		Order  OrderRef `json:"order"`
		Item   string   `json:"item"`
		Reason string   `json:"reason"`
	}
	// LoginOtp is a one-time sign-in code. Render and send it directly; it must not be stored in the outbox.
	LoginOtp struct {
		Code             string `json:"code"`
		ExpiresInMinutes int    `json:"expiresInMinutes"`
	}
)

func (OrderReceived) notificationContent()           {}
func (PaymentReceived) notificationContent()         {}
func (OrderAccepted) notificationContent()           {}
func (OrderOnHold) notificationContent()             {}
func (OrderResumed) notificationContent()            {}
func (ReadyForPickup) notificationContent()          {}
func (OrderDispatched) notificationContent()         {}
func (OrderCancelled) notificationContent()          {}
func (ArtworkChangesRequested) notificationContent() {}
func (ArtworkRejected) notificationContent()         {}
func (LoginOtp) notificationContent()                {}

var (
	_ = wire.Register(
		wire.Case[AccountPage, OrderPageCase]("Account"),
		wire.Case[GuestPage, OrderPageCase]("Guest"),
	)
	_ = wire.Register(
		wire.Case[Pickup, DeliveryInfoCase]("Pickup"),
		wire.Case[Courier, DeliveryInfoCase]("Courier"),
	)
	_ = wire.Register(
		wire.Case[BankTransfer, PaymentInfoCase]("BankTransfer"),
		wire.Case[Card, PaymentInfoCase]("Card"),
		wire.Case[OnAccount, PaymentInfoCase]("OnAccount"),
	)
	_ = wire.Register(
		wire.Case[OrderReceived, ContentCase]("OrderReceived"),
		wire.Case[PaymentReceived, ContentCase]("PaymentReceived"),
		wire.Case[OrderAccepted, ContentCase]("OrderAccepted"),
		wire.Case[OrderOnHold, ContentCase]("OrderOnHold"),
		wire.Case[OrderResumed, ContentCase]("OrderResumed"),
		wire.Case[ReadyForPickup, ContentCase]("ReadyForPickup"),
		wire.Case[OrderDispatched, ContentCase]("OrderDispatched"),
		wire.Case[OrderCancelled, ContentCase]("OrderCancelled"),
		wire.Case[ArtworkChangesRequested, ContentCase]("ArtworkChangesRequested"),
		wire.Case[ArtworkRejected, ContentCase]("ArtworkRejected"),
		wire.Case[LoginOtp, ContentCase]("LoginOtp"),
	)
)

type Kind string

const (
	KindOrderReceived           Kind = "OrderReceived"
	KindPaymentReceived         Kind = "PaymentReceived"
	KindOrderAccepted           Kind = "OrderAccepted"
	KindOrderOnHold             Kind = "OrderOnHold"
	KindOrderResumed            Kind = "OrderResumed"
	KindReadyForPickup          Kind = "ReadyForPickup"
	KindOrderDispatched         Kind = "OrderDispatched"
	KindOrderCancelled          Kind = "OrderCancelled"
	KindArtworkChangesRequested Kind = "ArtworkChangesRequested"
	KindArtworkRejected         Kind = "ArtworkRejected"
	KindLoginOtp                Kind = "LoginOtp"
)

var Kinds = []Kind{
	KindOrderReceived, KindPaymentReceived, KindOrderAccepted, KindOrderOnHold, KindOrderResumed, KindReadyForPickup,
	KindOrderDispatched, KindOrderCancelled, KindArtworkChangesRequested, KindArtworkRejected, KindLoginOtp,
}

func (x *Kind) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "NotificationKind", b, Kinds)
}

func KindOf(c Content) Kind { return Kind(c.CaseName()) }
