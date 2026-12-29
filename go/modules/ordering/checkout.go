package ordering

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type ShopPickupLocation struct {
	Id           DeliveryOptionId        `json:"id"`
	Name         shared.LocalizedString  `json:"name"`
	Address      shared.LocalizedString  `json:"address"`
	OpeningHours *shared.LocalizedString `json:"openingHours,omitzero"`
	IsActive     bool                    `json:"isActive" wire:"default"`
}

func (l *ShopPickupLocation) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ShopPickupLocation
	v := plain{IsActive: true}
	err := json.UnmarshalDecode(dec, &v)
	*l = ShopPickupLocation(v)
	return err
}

// CourierServiceOption is identified by its id within a currency.
type CourierServiceOption struct {
	Id                       DeliveryOptionId       `json:"id"`
	Name                     shared.LocalizedString `json:"name"`
	EstimatedDelivery        shared.LocalizedString `json:"estimatedDelivery"`
	FeeNet                   shared.Money           `json:"feeNet"`
	Currency                 shared.Currency        `json:"currency"`
	TaxRate                  shared.TaxRate         `json:"taxRate"`
	FreeShippingThresholdNet *shared.Money          `json:"freeShippingThresholdNet,omitzero"`
	MaxWeightGrams           *shared.Decimal        `json:"maxWeightGrams,omitzero"`
	IsActive                 bool                   `json:"isActive" wire:"default"`
}

func (o *CourierServiceOption) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain CourierServiceOption
	v := plain{IsActive: true}
	err := json.UnmarshalDecode(dec, &v)
	*o = CourierServiceOption(v)
	return err
}

type BankAccountConfig struct {
	Iban          shared.NonEmptyString  `json:"iban"`
	Bic           *shared.NonEmptyString `json:"bic,omitzero"`
	AccountHolder shared.NonEmptyString  `json:"accountHolder"`
}

// DeliveryOptionChoice is what the shopper picked. The fee is not part of it: the server resolves it.
type DeliveryOptionChoice = wire.Sum[DeliveryOptionChoiceCase]

type DeliveryOptionChoiceCase interface{ deliveryOptionChoice() }

type (
	ChosenPickup struct {
		LocationId DeliveryOptionId `json:"locationId"`
	}
	ChosenCourier struct {
		ServiceId       DeliveryOptionId `json:"serviceId"`
		ShippingAddress shared.Address   `json:"shippingAddress"`
	}
)

func (ChosenPickup) deliveryOptionChoice()  {}
func (ChosenCourier) deliveryOptionChoice() {}

var _ = wire.Register(
	wire.Case[ChosenPickup, DeliveryOptionChoiceCase]("ShopPickup"),
	wire.Case[ChosenCourier, DeliveryOptionChoiceCase]("Courier"),
)

// DeliveryOptionQuote is a delivery option priced for one cart.
type DeliveryOptionQuote struct {
	Id                  DeliveryOptionId       `json:"id"`
	IsPickup            bool                   `json:"isPickup"`
	Name                shared.LocalizedString `json:"name"`
	Description         shared.LocalizedString `json:"description"`
	FeeNet              shared.Money           `json:"feeNet"`
	TaxRate             shared.TaxRate         `json:"taxRate"`
	FeeGross            shared.Money           `json:"feeGross"`
	Currency            shared.Currency        `json:"currency"`
	FreeShippingApplied bool                   `json:"freeShippingApplied"`
	Available           bool                   `json:"available"`
	UnavailableReason   *string                `json:"unavailableReason,omitzero"`
}

type PaymentMethod string

const (
	PayByBankTransferQR   PaymentMethod = "BankTransferQR"
	PayByCard             PaymentMethod = "Card"
	PayByInvoiceOnAccount PaymentMethod = "InvoiceOnAccount"
)

var PaymentMethods = []PaymentMethod{PayByBankTransferQR, PayByCard, PayByInvoiceOnAccount}

func (x *PaymentMethod) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "PaymentMethod", b, PaymentMethods)
}

type PaymentOption struct {
	Method            PaymentMethod `json:"method"`
	Available         bool          `json:"available"`
	UnavailableReason *string       `json:"unavailableReason,omitzero"`
}

// PaymentInstructions tell the customer how to pay a placed order.
type PaymentInstructions = wire.Sum[PaymentInstructionsCase]

type PaymentInstructionsCase interface{ paymentInstructions() }

type (
	BankTransferQR struct {
		Iban           shared.NonEmptyString  `json:"iban"`
		Bic            *shared.NonEmptyString `json:"bic,omitzero"`
		AccountHolder  shared.NonEmptyString  `json:"accountHolder"`
		VariableSymbol shared.NonEmptyString  `json:"variableSymbol"`
		Amount         shared.Money           `json:"amount"`
		Currency       shared.Currency        `json:"currency"`
		QrPayload      string                 `json:"qrPayload"`
	}
	CardPending struct {
		CheckoutUrl *string `json:"checkoutUrl,omitzero"`
		Message     string  `json:"message"`
	}
	InvoiceScheduled struct {
		DueDays          int                   `json:"dueDays"`
		InvoiceReference shared.NonEmptyString `json:"invoiceReference"`
	}
)

func (BankTransferQR) paymentInstructions()   {}
func (CardPending) paymentInstructions()      {}
func (InvoiceScheduled) paymentInstructions() {}

var _ = wire.Register(
	wire.Case[BankTransferQR, PaymentInstructionsCase]("BankTransferQR"),
	wire.Case[CardPending, PaymentInstructionsCase]("CardPending"),
	wire.Case[InvoiceScheduled, PaymentInstructionsCase]("InvoiceScheduled"),
)
