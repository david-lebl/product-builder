package pricing

import (
	"context"

	"mpbuilder/shared"
)

// QuoteIssued is published for every successful quote.
type QuoteIssued struct {
	QuoteId     shared.QuoteId
	PricelistId shared.PricelistId
	Currency    shared.Currency
	NetTotal    shared.Money
	GrossTotal  shared.Money
	At          shared.Instant
}

func (e QuoteIssued) OccurredAt() shared.Instant { return e.At }

type PriceQuoteCmd struct {
	QuoteId         shared.QuoteId
	Subject         Subject
	Currency        shared.Currency
	CustomerId      *shared.CustomerId
	CustomerTier    *shared.CustomerTier
	CustomerSegment *shared.CustomerSegment
	PromoCode       *string
}

type EvaluatePromoCmd struct {
	Code            string
	OrderNetTotal   shared.Money
	CategoryIds     []shared.CategoryId
	Currency        shared.Currency
	CustomerId      *shared.CustomerId
	CustomerSegment *shared.CustomerSegment
}

// DefaultLowMarginThreshold is the margin below which an analysis warns, unless the caller has its own limit.
var DefaultLowMarginThreshold = shared.UncheckedPercentage(shared.Dec(15))

// Capacity reports the current load of the shop floor. It is called for every quote.
type Capacity func(context.Context) (DynamicPricingContext, error)

// ConstantCapacity always reports c.
func ConstantCapacity(c DynamicPricingContext) Capacity {
	return func(context.Context) (DynamicPricingContext, error) { return c, nil }
}

// MasterData is the pricing configuration a store starts with.
type MasterData struct {
	Pricelists []*Pricelist
	Agreements []*CustomerPriceAgreement
	PromoCodes []PromoCode
	CostSheets []*ProductionCostSheet
}

// Service is the public API of the pricing context. Refusals are [Error]s. Returned documents are shared and must not
// be modified; the same goes for documents passed to a Save method afterwards.
type Service interface {
	// Quote prices a subject with the agreement of the customer, else of the customer's tier. A single problem is
	// returned as is, several as ValidationFailed.
	Quote(ctx context.Context, cmd PriceQuoteCmd) (*PriceQuote, error)
	// AnalyzeMargin quotes the subject and compares the price with the production cost.
	AnalyzeMargin(ctx context.Context, cmd PriceQuoteCmd, lowMarginThreshold shared.Percentage) (*MarginAnalysis, error)
	EvaluatePromoCode(ctx context.Context, cmd EvaluatePromoCmd) (*PromoEvaluation, error)
	// RedeemPromoCode counts one use; an unknown code is ignored.
	RedeemPromoCode(ctx context.Context, id shared.DiscountCodeId) error
	SpeedMultipliers(ctx context.Context, currency shared.Currency) ([]SpeedMultiplierSummary, error)

	// ListPricelists sorts by currency code.
	ListPricelists(ctx context.Context) ([]*Pricelist, error)
	// SavePricelist replaces the pricelist of the same currency.
	SavePricelist(ctx context.Context, pricelist *Pricelist) (*Pricelist, error)
	ListAgreements(ctx context.Context) ([]*CustomerPriceAgreement, error)
	// SaveAgreement replaces the agreement with the same target and currency.
	SaveAgreement(ctx context.Context, agreement *CustomerPriceAgreement) (*CustomerPriceAgreement, error)
	DeleteAgreement(ctx context.Context, target AgreementTarget, currency shared.Currency) error
	// ListPromoCodes sorts the newest first, then by code.
	ListPromoCodes(ctx context.Context) ([]PromoCode, error)
	// SavePromoCode replaces any promo with the same id or code. It fills in an unknown CreatedAt.
	SavePromoCode(ctx context.Context, promo PromoCode) (PromoCode, error)
	SetPromoCodeActive(ctx context.Context, id shared.DiscountCodeId, active bool) (PromoCode, error)
	DeletePromoCode(ctx context.Context, id shared.DiscountCodeId) error
	// ListCostSheets sorts by currency code.
	ListCostSheets(ctx context.Context) ([]*ProductionCostSheet, error)
	// SaveCostSheet replaces the cost sheet of the same currency.
	SaveCostSheet(ctx context.Context, sheet *ProductionCostSheet) (*ProductionCostSheet, error)
}
