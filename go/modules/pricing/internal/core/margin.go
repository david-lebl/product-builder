package core

import (
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

func analyzeMargin(s *pricing.Subject, q *pricing.PriceQuote, costs *pricing.ProductionCostSheet, threshold shared.Percentage) (*pricing.MarginAnalysis, error) {
	if costs.Currency != q.Currency {
		return nil, pricing.CurrencyMismatch{Expected: q.Currency, Actual: costs.Currency}
	}
	cost := directCost(s, costs).Times(costs.OverheadFactor).Rounded()
	margin := q.NetTotal.Sub(cost).Rounded()
	percent := shared.Hundred
	if cost.IsPositive() {
		percent = margin.Value().Div(cost.Value()).Mul(shared.Hundred).Round(2)
	}
	a := &pricing.MarginAnalysis{
		ProductionCostNet: cost,
		SellingPriceNet:   q.NetTotal,
		MarginNet:         margin,
		MarginPercent:     percent,
		IsBelowCost:       q.NetTotal.Less(cost),
	}
	switch {
	case a.IsBelowCost:
		a.Warnings = []pricing.MarginWarning{{V: pricing.BelowProductionCost{Shortfall: margin.Neg()}}}
	case percent.Less(threshold.Value()):
		a.Warnings = []pricing.MarginWarning{{V: pricing.LowMargin{
			ActualPercent:    shared.UncheckedPercentage(percent.Max(shared.Zero).Min(shared.Hundred)),
			ThresholdPercent: threshold,
		}}}
	}
	return a, nil
}

// directCost sums the material and finish costs. What the cost sheet does not cover, or cannot evaluate, counts as free.
func directCost(s *pricing.Subject, costs *pricing.ProductionCostSheet) shared.Money {
	var total shared.Money
	add := func(c componentCharge) {
		if line, err := c.line(); err == nil {
			total = total.Add(line.Total)
		}
	}
	for i := range s.Components {
		comp := &s.Components[i]
		if rate, ok := materialCost(costs, comp.MaterialId); ok {
			target := pricing.Target{V: pricing.MaterialRate{MaterialId: comp.MaterialId}}
			add(componentCharge{price: price{target, rate}, comp: comp, orderQty: s.Quantity, sides: 1})
		}
		for j := range comp.Finishes {
			f := &comp.Finishes[j]
			if rate, ok := finishCost(costs, f.FinishId); ok {
				// The cost doubles with the sides even when the price does not.
				target := pricing.Target{V: pricing.FinishRate{FinishId: f.FinishId, MultiplyBySides: true}}
				add(finishCharge(price{target, rate}, comp, f, s.Quantity))
			}
		}
	}
	return total
}

func materialCost(costs *pricing.ProductionCostSheet, id shared.MaterialId) (pricing.RateModelCase, bool) {
	for _, e := range costs.Entries {
		if t, ok := e.Target.V.(pricing.MaterialRate); ok && t.MaterialId == id {
			return e.Rate.V, true
		}
	}
	return nil, false
}

func finishCost(costs *pricing.ProductionCostSheet, id shared.FinishId) (pricing.RateModelCase, bool) {
	for _, e := range costs.Entries {
		if t, ok := e.Target.V.(pricing.FinishRate); ok && t.FinishId == id {
			return e.Rate.V, true
		}
	}
	return nil, false
}
