package core

import (
	"fmt"
	"slices"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// agreedRate is the entry's rate under the customer's agreement.
func (o offer) agreedRate(e *pricing.PriceEntry) pricing.RateModelCase {
	if o.agreement == nil || e.Phase == pricing.PhaseSetup {
		return e.Rate.V
	}
	if t, ok := e.Target.V.(pricing.MaterialRate); ok {
		if fixed, ok := o.agreement.FixedMaterialRates[t.MaterialId]; ok {
			return fixed.V
		}
	}
	if discount, ok := o.discount(e.Target.V); ok {
		return discounted(e.Rate.V, discount)
	}
	return e.Rate.V
}

// discount is the most specific discount of the agreement; discounts do not add up.
func (o offer) discount(target pricing.TargetCase) (shared.Percentage, bool) {
	a := o.agreement
	switch t := target.(type) {
	case pricing.MaterialRate:
		if p, ok := a.MaterialDiscounts[t.MaterialId]; ok {
			return p, true
		}
	case pricing.FinishRate:
		if p, ok := a.FinishDiscounts[t.FinishId]; ok {
			return p, true
		}
	}
	if p, ok := a.CategoryDiscounts[o.category]; ok {
		return p, true
	}
	if a.GlobalDiscount != nil {
		return *a.GlobalDiscount, true
	}
	return shared.Percentage{}, false
}

// discounted applies the discount to every amount in the rate.
func discounted(rate pricing.RateModelCase, discount shared.Percentage) pricing.RateModelCase {
	switch r := rate.(type) {
	case pricing.PerUnit:
		return pricing.PerUnit{Rate: discount.ApplyDiscount(r.Rate)}
	case pricing.PerSheet:
		return pricing.PerSheet{Rate: discount.ApplyDiscount(r.Rate)}
	case pricing.PerSqMeter:
		return pricing.PerSqMeter{Rate: discount.ApplyDiscount(r.Rate), MinBillableArea: r.MinBillableArea}
	case pricing.TieredArea:
		tiers := slices.Clone(r.Tiers)
		for i := range tiers {
			tiers[i].RatePerSqM = discount.ApplyDiscount(tiers[i].RatePerSqM)
		}
		return pricing.TieredArea{Tiers: tiers, Basis: r.Basis}
	case pricing.PerLinearMeter:
		return pricing.PerLinearMeter{Rate: discount.ApplyDiscount(r.Rate)}
	case pricing.PerPerimeterMeter:
		return pricing.PerPerimeterMeter{Rate: discount.ApplyDiscount(r.Rate)}
	case pricing.ByDiscreteParam:
		rates := make(map[int]shared.Money, len(r.Rates))
		for param, rate := range r.Rates {
			rates[param] = discount.ApplyDiscount(rate)
		}
		return pricing.ByDiscreteParam{Rates: rates, ScaleByArea: r.ScaleByArea}
	case pricing.FlatFee:
		return pricing.FlatFee{Amount: discount.ApplyDiscount(r.Amount)}
	default:
		panic(fmt.Sprintf("unknown rate model %T", rate))
	}
}
