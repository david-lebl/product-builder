package storefront

import (
	"mpbuilder/modules/artwork"
	"mpbuilder/modules/catalog"
	"mpbuilder/modules/customers"
	"mpbuilder/modules/design"
	"mpbuilder/modules/identity"
	"mpbuilder/modules/ordering"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

type ExchangeRateQuote struct {
	From shared.Currency `json:"from"`
	To   shared.Currency `json:"to"`
	Rate shared.Decimal  `json:"rate"`
}

// SpeedTierOption is a turnaround speed the customer can pick, or the reason why not.
type SpeedTierOption struct {
	Speed               shared.ManufacturingSpeed `json:"speed"`
	Available           bool                      `json:"available"`
	UnavailableReason   *string                   `json:"unavailableReason,omitzero"`
	BaseMultiplier      shared.Decimal            `json:"baseMultiplier"`
	EffectiveMultiplier shared.Decimal            `json:"effectiveMultiplier"`
	SurchargePercent    shared.Decimal            `json:"surchargePercent"`
}

// DualPriceQuote compares a signed-in customer's price with the walk-in price. The savings are nil when there are none.
type DualPriceQuote struct {
	EffectiveQuote  *pricing.PriceQuote `json:"effectiveQuote"`
	WalkInBaseQuote *pricing.PriceQuote `json:"walkInBaseQuote,omitzero"` // nil for guests
	SavingsNet      *shared.Money       `json:"savingsNet,omitzero"`
	SavingsPercent  *shared.Decimal     `json:"savingsPercent,omitzero"`
}

// LocalizedChargeLine is a charge of a quote with its text.
type LocalizedChargeLine struct {
	Label        string               `json:"label"`
	ComponentKey *shared.ComponentKey `json:"componentKey,omitzero"`
	UnitPrice    shared.Money         `json:"unitPrice"`
	Quantity     shared.Decimal       `json:"quantity"`
	Total        shared.Money         `json:"total"`
}

type ProductBuilderQuoteResult struct {
	Configuration      *catalog.ConfigurationResult `json:"configuration"`
	Pricing            DualPriceQuote               `json:"pricing"`
	SpeedOptions       []SpeedTierOption            `json:"speedOptions"`
	LocalizedBreakdown []LocalizedChargeLine        `json:"localizedBreakdown"`
}

type PriceMatrixCell struct {
	Speed             shared.ManufacturingSpeed `json:"speed"`
	Available         bool                      `json:"available"`
	UnavailableReason *string                   `json:"unavailableReason,omitzero"`
	NetTotal          shared.Money              `json:"netTotal"`
	GrossTotal        shared.Money              `json:"grossTotal"`
	UnitNet           shared.Money              `json:"unitNet"`
	UnitGross         shared.Money              `json:"unitGross"`
}

type PriceMatrixRow struct {
	Quantity         shared.Quantity   `json:"quantity"`
	Cells            []PriceMatrixCell `json:"cells"` // one per speed of the matrix
	VolumeMultiplier shared.Decimal    `json:"volumeMultiplier"`
	// SavingsVsSmallestPercent compares the net price of one piece with the first row, at standard speed.
	SavingsVsSmallestPercent *shared.Decimal `json:"savingsVsSmallestPercent,omitzero"`
}

// PriceMatrix compares the prices of one configuration over quantities and speeds.
type PriceMatrix struct {
	Currency shared.Currency             `json:"currency"`
	Speeds   []shared.ManufacturingSpeed `json:"speeds"`
	Rows     []PriceMatrixRow            `json:"rows"`
}

// ShopperSession is a storefront session with the account of the signed-in customer (nil for a guest).
type ShopperSession struct {
	Session  identity.AuthSession `json:"session"`
	Customer *customers.View      `json:"customer,omitzero"`
}

func (s ShopperSession) Token() identity.SessionToken { return s.Session.Token }

// SignedIn answers a sign-in. DroppedCartLines are lines of the guest's cart that could not join the customer's cart,
// which is in another currency.
type SignedIn struct {
	Session          ShopperSession      `json:"session"`
	DroppedCartLines []ordering.CartLine `json:"droppedCartLines"`
}

// CartResponse is {} while the shopper has no cart.
type CartResponse struct {
	Cart *ordering.CartView `json:"cart,omitzero"`
}

// CartLineConfiguration reopens a cart line in the configurator. Cmd reproduces its frozen product.
type CartLineConfiguration struct {
	LineId         ordering.OrderLineId                            `json:"lineId"`
	Cmd            catalog.ConfigureProductCmd                     `json:"cmd"`
	Speed          shared.ManufacturingSpeed                       `json:"speed"`
	Copies         shared.Quantity                                 `json:"copies"`
	Artworks       map[shared.ComponentKey]*artwork.SubmissionView `json:"artworks"`
	ProductionNote *string                                         `json:"productionNote,omitzero"`
}

type CheckoutPrefill struct {
	Customer          *customers.View  `json:"customer,omitzero"`
	BillingAddress    *shared.Address  `json:"billingAddress,omitzero"`
	ShippingAddresses []shared.Address `json:"shippingAddresses"` // the default one first
	InvoiceApproved   bool             `json:"invoiceApproved"`
	InvoiceDueDays    *int             `json:"invoiceDueDays,omitzero"`
}

type CheckoutOptionsView struct {
	Prefill         CheckoutPrefill                `json:"prefill"`
	DeliveryOptions []ordering.DeliveryOptionQuote `json:"deliveryOptions"`
	PaymentOptions  []ordering.PaymentOption       `json:"paymentOptions"`
}

type CheckoutPreview struct {
	Lines            []ordering.CartLine            `json:"lines"`
	Currency         shared.Currency                `json:"currency"`
	ItemsNetTotal    shared.Money                   `json:"itemsNetTotal"`
	PromoDiscountNet shared.Money                   `json:"promoDiscountNet"`
	AppliedPromo     *ordering.AppliedPromoSnapshot `json:"appliedPromo,omitzero"`
	Delivery         *ordering.DeliverySelection    `json:"delivery,omitzero"`
	ShippingNet      shared.Money                   `json:"shippingNet"`
	TaxTotal         shared.Money                   `json:"taxTotal"`
	GrandTotalGross  shared.Money                   `json:"grandTotalGross"`
	TotalWeightGrams *shared.Decimal                `json:"totalWeightGrams,omitzero"` // nil when a line's weight is unknown
}

type CheckoutConfirmation struct {
	Order               *ordering.OrderView          `json:"order"`
	PaymentInstructions ordering.PaymentInstructions `json:"paymentInstructions"`
}

type CheckDesignAssetsResponse struct {
	Assets []design.AssetRecord `json:"assets"`
}
