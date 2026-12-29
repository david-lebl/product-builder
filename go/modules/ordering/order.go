package ordering

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// OrderCustomerSnapshot is the customer as they were at checkout.
type OrderCustomerSnapshot struct {
	CustomerId   *shared.CustomerId     `json:"customerId,omitzero"` // nil for a guest
	Segment      shared.CustomerSegment `json:"segment"`
	FullName     shared.NonEmptyString  `json:"fullName"`
	Email        shared.EmailAddress    `json:"email"`
	Phone        *shared.NonEmptyString `json:"phone,omitzero"`
	CompanyName  *shared.NonEmptyString `json:"companyName,omitzero"`
	CompanyRegNo *shared.NonEmptyString `json:"companyRegNo,omitzero"`
	VatId        *shared.NonEmptyString `json:"vatId,omitzero"`
	Language     shared.Language        `json:"language" wire:"default"` // of the e-mails about the order; Czech by default
}

func (c *OrderCustomerSnapshot) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain OrderCustomerSnapshot
	v := plain{Language: shared.Cs}
	err := json.UnmarshalDecode(dec, &v)
	*c = OrderCustomerSnapshot(v)
	return err
}

// DeliverySelection is the resolved delivery of an order, with its fee.
type DeliverySelection = wire.Sum[DeliverySelectionCase]

type DeliverySelectionCase interface{ deliverySelection() }

type (
	ShopPickup struct {
		LocationId shared.NonEmptyString `json:"locationId"`
	}
	Courier struct {
		ServiceId       shared.NonEmptyString `json:"serviceId"`
		ShippingAddress shared.Address        `json:"shippingAddress"`
		ShippingFeeNet  shared.Money          `json:"shippingFeeNet"`
		ShippingTaxRate shared.TaxRate        `json:"shippingTaxRate"`
	}
)

func (ShopPickup) deliverySelection() {}
func (Courier) deliverySelection()    {}

var _ = wire.Register(
	wire.Case[ShopPickup, DeliverySelectionCase]("ShopPickup"),
	wire.Case[Courier, DeliverySelectionCase]("Courier"),
)

type PaymentRecord struct {
	Method            PaymentMethod   `json:"method"`
	Status            PaymentStatus   `json:"status"`
	ExternalReference *string         `json:"externalReference,omitzero"`
	ConfirmedAt       *shared.Instant `json:"confirmedAt,omitzero"`
}

// OrderStatusEvent is an entry of the audit trail. From equals To for changes that keep the status.
type OrderStatusEvent struct {
	From       *OrderStatus   `json:"from,omitzero"` // nil for the placement
	To         OrderStatus    `json:"to"`
	Actor      OrderActor     `json:"actor"`
	Note       *string        `json:"note,omitzero"`
	OccurredAt shared.Instant `json:"occurredAt"`
}

type OrderInternalNote struct {
	AuthorId   shared.EmployeeId      `json:"authorId"`
	AuthorName *shared.NonEmptyString `json:"authorName,omitzero"`
	Text       shared.NonEmptyString  `json:"text"`
	CreatedAt  shared.Instant         `json:"createdAt"`
}

type OrderLine struct {
	LineId         OrderLineId                              `json:"lineId"`
	Product        ProductSnapshot                          `json:"product"`
	RunQuantity    shared.Quantity                          `json:"runQuantity"`
	VersionCount   shared.VersionCount                      `json:"versionCount"`
	Speed          shared.ManufacturingSpeed                `json:"speed"`
	Price          LinePriceSnapshot                        `json:"price"`
	ArtworkIds     map[shared.ComponentKey]shared.ArtworkId `json:"artworkIds"`
	Copies         shared.Quantity                          `json:"copies" wire:"default"`
	WeightGrams    *shared.Decimal                          `json:"weightGrams,omitzero"`    // of one copy
	SpecNote       *string                                  `json:"specNote,omitzero"`       // by staff, not shown to the customer
	ProductionNote *string                                  `json:"productionNote,omitzero"` // by the customer
}

func (l *OrderLine) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain OrderLine
	v := plain{Copies: 1}
	err := json.UnmarshalDecode(dec, &v)
	*l = OrderLine(v)
	return err
}

func (l *OrderLine) LineNetTotal() shared.Money {
	return l.Price.NetAmount.TimesInt(int(l.Copies)).Rounded()
}

type OrderTotals struct {
	LinesNetTotal    shared.Money    `json:"linesNetTotal"` // before the promo discount
	ShippingNet      shared.Money    `json:"shippingNet"`
	TaxTotal         shared.Money    `json:"taxTotal"`
	GrandTotalGross  shared.Money    `json:"grandTotalGross"`
	Currency         shared.Currency `json:"currency"`
	PromoDiscountNet shared.Money    `json:"promoDiscountNet" wire:"default"`
}

type OrderView struct {
	Id             shared.OrderId           `json:"id"`
	OrderNumber    OrderNumber              `json:"orderNumber"`
	Customer       OrderCustomerSnapshot    `json:"customer"`
	BillingAddress shared.Address           `json:"billingAddress"`
	Delivery       DeliverySelection        `json:"delivery"`
	Payment        PaymentRecord            `json:"payment"`
	Status         OrderStatus              `json:"status"`
	Lines          wire.NonEmpty[OrderLine] `json:"lines"`
	Totals         OrderTotals              `json:"totals"`
	CustomerNote   *string                  `json:"customerNote,omitzero"`
	PlacedAt       shared.Instant           `json:"placedAt"`
	AppliedPromo   *AppliedPromoSnapshot    `json:"appliedPromo,omitzero"`
	StatusHistory  []OrderStatusEvent       `json:"statusHistory"`
	InternalNotes  []OrderInternalNote      `json:"internalNotes"`
	AccessKey      *OrderAccessKey          `json:"accessKey,omitzero"` // only guest orders have one
}

// OrderRecord is the complete state of an order as it is stored. Outside this context it only serves as seed data.
type OrderRecord struct {
	OrderView
	PreviousStatusBeforeHold *OrderStatus `json:"previousStatusBeforeHold,omitzero"`
}

// OrderFilter selects orders; an empty field restricts nothing.
type OrderFilter struct {
	Statuses      []OrderStatusKind  `json:"statuses"`
	PaymentStatus *PaymentStatus     `json:"paymentStatus,omitzero"`
	CustomerId    *shared.CustomerId `json:"customerId,omitzero"`
	// Query is searched for, ignoring case, in the order number and the customer's name, e-mail, company and company number.
	Query *string `json:"query,omitzero"`
}

type PlaceOrderCmd struct {
	OrderId         shared.OrderId           `json:"orderId"`
	OrderNumber     OrderNumber              `json:"orderNumber"`
	Customer        OrderCustomerSnapshot    `json:"customer"`
	BillingAddress  shared.Address           `json:"billingAddress"`
	Delivery        DeliverySelection        `json:"delivery"`
	PaymentMethod   PaymentMethod            `json:"paymentMethod"`
	InvoiceApproved bool                     `json:"invoiceApproved"`
	Lines           wire.NonEmpty[OrderLine] `json:"lines"`
	CustomerNote    *string                  `json:"customerNote,omitzero"`
	AppliedPromo    *AppliedPromoSnapshot    `json:"appliedPromo,omitzero"`
}

// EditOrderLineCmd changes a line; nil fields keep their value.
type EditOrderLineCmd struct {
	OrderId     shared.OrderId             `json:"orderId"`
	LineId      OrderLineId                `json:"lineId"`
	RunQuantity *shared.Quantity           `json:"runQuantity,omitzero"`
	Copies      *shared.Quantity           `json:"copies,omitzero"`
	Speed       *shared.ManufacturingSpeed `json:"speed,omitzero"`
	SpecNote    *NoteEdit                  `json:"specNote,omitzero"`
}

// NoteEdit replaces or removes a note. JSON: {"Some":{"value":"…"}} or {"None":{}}.
type NoteEdit = wire.Sum[NoteEditCase]

type NoteEditCase interface{ noteEdit() }

type (
	SetNote struct {
		Value string `json:"value"`
	}
	ClearNote struct{}
)

func (SetNote) noteEdit()   {}
func (ClearNote) noteEdit() {}

var _ = wire.Register(
	wire.Case[SetNote, NoteEditCase]("Some"),
	wire.Case[ClearNote, NoteEditCase]("None"),
)
