package db

import (
	"context"
	"fmt"
	"slices"

	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/pricing"
	"mpbuilder/modules/pricing/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

type promoRow struct {
	Id                 shared.DiscountCodeId
	Code               shared.NonEmptyString
	IsActive           bool
	BenefitKind        string
	BenefitPercent     *shared.Percentage
	BenefitAmount      *shared.Money
	BenefitCurrency    *shared.Currency
	ValidFrom          *shared.Instant
	ValidUntil         *shared.Instant
	MaxUses            *int
	CurrentUses        int
	MinimumOrderNet    *shared.Money
	AllowedCategories  []shared.CategoryId
	AllowedSegments    []shared.CustomerSegment
	AllowedCustomerIds []shared.CustomerId
	CreatedAt          shared.Instant
}

const selectPromos = `
	SELECT id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency, valid_from,
	       valid_until, max_uses, current_uses, minimum_order_net, allowed_categories, allowed_segments,
	       allowed_customer_ids, created_at
	FROM pricing.promo_codes`

func (r promoRow) toDomain() pricing.PromoCode {
	// A check constraint guarantees the columns of the benefit's kind.
	var benefit pricing.PromoBenefitCase = pricing.FreeDelivery{}
	switch r.BenefitKind {
	case "PercentageOff":
		benefit = pricing.PercentageOff{Percent: *r.BenefitPercent}
	case "FixedAmountOff":
		benefit = pricing.FixedAmountOff{Amount: shared.NewPrice(*r.BenefitAmount, *r.BenefitCurrency)}
	}
	return pricing.PromoCode{
		Id:      r.Id,
		Code:    r.Code,
		Benefit: pricing.PromoBenefit{V: benefit},
		Constraints: pricing.PromoConstraints{
			ValidFrom:          r.ValidFrom,
			ValidUntil:         r.ValidUntil,
			MaxUses:            r.MaxUses,
			CurrentUses:        r.CurrentUses,
			MinimumOrderNet:    r.MinimumOrderNet,
			AllowedCategories:  r.AllowedCategories,
			AllowedSegments:    r.AllowedSegments,
			AllowedCustomerIds: r.AllowedCustomerIds,
		},
		IsActive:  r.IsActive,
		CreatedAt: r.CreatedAt,
	}
}

type promoCodes struct{ db *db.Database }

func (r promoCodes) find(ctx context.Context, condition string, arg any) (*pricing.PromoCode, error) {
	row, err := db.Row[promoRow](ctx, r.db, selectPromos+" WHERE "+condition, arg)
	if row == nil || err != nil {
		return nil, err
	}
	return shared.Ptr(row.toDomain()), nil
}

func (r promoCodes) FindByCode(ctx context.Context, code string) (*pricing.PromoCode, error) {
	return r.find(ctx, "upper(btrim(code)) = $1", core.NormalizeCode(code))
}

func (r promoCodes) FindById(ctx context.Context, id shared.DiscountCodeId) (*pricing.PromoCode, error) {
	return r.find(ctx, "id = $1", id)
}

func (r promoCodes) ListAll(ctx context.Context) ([]pricing.PromoCode, error) {
	rows, err := db.Rows[promoRow](ctx, r.db, selectPromos+" ORDER BY upper(btrim(code))")
	if err != nil {
		return nil, err
	}
	promos := make([]pricing.PromoCode, len(rows))
	for i, row := range rows {
		promos[i] = row.toDomain()
	}
	return promos, nil
}

func (r promoCodes) Save(ctx context.Context, p pricing.PromoCode) error {
	var percent *shared.Percentage
	var amount *shared.Money
	var currency *shared.Currency
	switch b := p.Benefit.V.(type) {
	case pricing.PercentageOff:
		percent = &b.Percent
	case pricing.FixedAmountOff:
		amount, currency = &b.Amount.Amount, &b.Amount.Currency
	case pricing.FreeDelivery:
	default:
		panic(fmt.Sprintf("unknown promo benefit %T", b))
	}
	c := p.Constraints
	return r.db.Tx(ctx, func(tx pgx.Tx) error {
		_, err := tx.Exec(ctx, "DELETE FROM pricing.promo_codes WHERE id = $1 OR upper(btrim(code)) = $2",
			p.Id, core.NormalizeCode(string(p.Code)))
		if err != nil {
			return err
		}
		_, err = tx.Exec(ctx, `
			INSERT INTO pricing.promo_codes
			  (id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency, valid_from,
			   valid_until, max_uses, current_uses, minimum_order_net, allowed_categories, allowed_segments,
			   allowed_customer_ids, created_at)
			VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16)`,
			p.Id, p.Code, p.IsActive, p.Benefit.CaseName(), percent, amount, currency, c.ValidFrom,
			c.ValidUntil, c.MaxUses, c.CurrentUses, c.MinimumOrderNet, sorted(c.AllowedCategories),
			sorted(c.AllowedSegments), sorted(c.AllowedCustomerIds), p.CreatedAt)
		return err
	})
}

func (r promoCodes) Delete(ctx context.Context, id shared.DiscountCodeId) error {
	_, err := r.db.Exec(ctx, "DELETE FROM pricing.promo_codes WHERE id = $1", id)
	return err
}

func (r promoCodes) IncrementUsage(ctx context.Context, id shared.DiscountCodeId) error {
	_, err := r.db.Exec(ctx, `
		UPDATE pricing.promo_codes SET current_uses = current_uses + 1, updated_at = now() WHERE id = $1`, id)
	return err
}

// sorted never returns nil, which would be stored as NULL.
func sorted[T ~string](values []T) []string {
	out := make([]string, len(values))
	for i, v := range values {
		out[i] = string(v)
	}
	slices.Sort(out)
	return out
}
