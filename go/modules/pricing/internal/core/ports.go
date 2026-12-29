// Package core implements the pricing service over its repository ports.
package core

import (
	"context"
	"strings"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Repositories return shared values, which must not be modified. A lookup returns nil when nothing matches.
type Repositories struct {
	Pricelists DocumentRepository[pricing.Pricelist]
	Agreements AgreementRepository
	PromoCodes PromoCodeRepository
	CostSheets DocumentRepository[pricing.ProductionCostSheet]
}

// DocumentRepository holds one document per currency.
type DocumentRepository[D any] interface {
	FindActive(ctx context.Context, currency shared.Currency) (*D, error)
	ListAll(ctx context.Context) ([]*D, error)
	Save(ctx context.Context, doc *D) error
}

// AgreementRepository holds one agreement per target and currency.
type AgreementRepository interface {
	Find(ctx context.Context, target pricing.AgreementTarget, currency shared.Currency) (*pricing.CustomerPriceAgreement, error)
	ListAll(ctx context.Context) ([]*pricing.CustomerPriceAgreement, error)
	Save(ctx context.Context, agreement *pricing.CustomerPriceAgreement) error
	Delete(ctx context.Context, target pricing.AgreementTarget, currency shared.Currency) error
}

type PromoCodeRepository interface {
	// FindByCode compares normalized codes (see [NormalizeCode]).
	FindByCode(ctx context.Context, code string) (*pricing.PromoCode, error)
	FindById(ctx context.Context, id shared.DiscountCodeId) (*pricing.PromoCode, error)
	ListAll(ctx context.Context) ([]pricing.PromoCode, error)
	// Save replaces any promo with the same id or the same code.
	Save(ctx context.Context, promo pricing.PromoCode) error
	Delete(ctx context.Context, id shared.DiscountCodeId) error
	// IncrementUsage is atomic.
	IncrementUsage(ctx context.Context, id shared.DiscountCodeId) error
}

// NormalizeCode is the form promo codes are compared in.
func NormalizeCode(raw string) string { return strings.ToUpper(wire.Trim(raw)) }
