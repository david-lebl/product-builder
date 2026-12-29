package core

import (
	"fmt"
	"slices"
	"strings"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// promoContext is who redeems a promo code, and when.
type promoContext struct {
	now      shared.Instant
	customer *shared.CustomerId
	segment  *shared.CustomerSegment
}

// evaluatePromo checks a promo code against the net total of a product or a cart. A code restricted to categories needs
// one of them among categories.
func evaluatePromo(promo *pricing.PromoCode, categories []shared.CategoryId, net shared.Money, currency shared.Currency, pc promoContext) (*pricing.PromoEvaluation, error) {
	if errs := promoProblems(promo, categories, net, pc); len(errs) > 0 {
		return nil, combine(errs)
	}
	result := &pricing.PromoEvaluation{CodeId: promo.Id, Code: promo.Code, Benefit: promo.Benefit}
	switch b := promo.Benefit.V.(type) {
	case pricing.PercentageOff:
		result.DiscountNet = b.Percent.Of(net).AtMost(net).Rounded()
	case pricing.FixedAmountOff:
		if b.Amount.Currency != currency {
			return nil, pricing.CurrencyMismatch{Expected: currency, Actual: b.Amount.Currency}
		}
		result.DiscountNet = b.Amount.Amount.AtMost(net).Rounded()
	case pricing.FreeDelivery:
		result.FreeDelivery = true
	default:
		panic(fmt.Sprintf("unknown promo benefit %T", b))
	}
	return result, nil
}

func promoProblems(promo *pricing.PromoCode, categories []shared.CategoryId, net shared.Money, pc promoContext) (errs []pricing.Error) {
	c := &promo.Constraints
	code := string(promo.Code)
	notEligible := func(reason string) {
		errs = append(errs, pricing.PromoCodeNotEligible{Code: code, Reason: reason})
	}

	if !promo.IsActive {
		errs = append(errs, pricing.PromoCodeInactive{Code: code})
	}
	if c.ValidFrom != nil && pc.now.Before(*c.ValidFrom) || c.ValidUntil != nil && pc.now.After(*c.ValidUntil) {
		errs = append(errs, pricing.PromoCodeExpired{Code: code})
	}
	if c.MaxUses != nil && c.CurrentUses >= *c.MaxUses {
		errs = append(errs, pricing.PromoCodeUsageLimitReached{Code: code})
	}
	if c.MinimumOrderNet != nil && net.Less(*c.MinimumOrderNet) {
		notEligible("Order net total below minimum")
	}
	allowed := func(id shared.CategoryId) bool { return slices.Contains(c.AllowedCategories, id) }
	if len(c.AllowedCategories) > 0 && !slices.ContainsFunc(categories, allowed) {
		notEligible(fmt.Sprintf("Categories '%s' not eligible", categoryNames(categories)))
	}
	if len(c.AllowedSegments) > 0 && (pc.segment == nil || !slices.Contains(c.AllowedSegments, *pc.segment)) {
		notEligible("Customer segment not eligible")
	}
	if len(c.AllowedCustomerIds) > 0 && (pc.customer == nil || !slices.Contains(c.AllowedCustomerIds, *pc.customer)) {
		notEligible("Customer not eligible")
	}
	return errs
}

// categoryNames lists each category once, in the iteration order of a Scala set.
func categoryNames(categories []shared.CategoryId) string {
	var names []string
	for _, id := range categories {
		if !slices.Contains(names, string(id)) {
			names = append(names, string(id))
		}
	}
	if len(names) > 4 {
		names = shared.HashOrder(names)
	}
	return strings.Join(names, ", ")
}

// promoDiscount returns the discount line, or nil when the promo takes nothing off the price.
func promoDiscount(promo *pricing.PromoCode, category shared.CategoryId, net shared.Money, currency shared.Currency, pc promoContext) (*pricing.ChargeLine, shared.Money, error) {
	e, err := evaluatePromo(promo, []shared.CategoryId{category}, net, currency, pc)
	if err != nil {
		return nil, shared.Money{}, err
	}
	if !e.DiscountNet.IsPositive() {
		return nil, net, nil
	}
	line := singleLine(pricing.PromoDiscount{CodeId: e.CodeId, Code: string(e.Code)}, e.DiscountNet.Neg())
	return &line, net.Sub(e.DiscountNet).Rounded(), nil
}
