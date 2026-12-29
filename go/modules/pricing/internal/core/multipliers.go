package core

import (
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// volumeMultiplier uses the matching curve with the most specific scope, then with the preferred basis. A curve whose
// tiers do not cover the volume gives no discount; a less specific curve is not tried.
func (o offer) volumeMultiplier(s *pricing.Subject, method *shared.PrintingMethodId) shared.Decimal {
	sheets := 0
	var area shared.Decimal
	for i := range s.Components {
		c := &s.Components[i]
		sheets += c.SheetsUsed
		area = area.Add(c.AreaPerUnitSqM.Value().MulInt(c.TotalFlatUnits))
	}

	curves := o.volumeCurves()
	var best *pricing.VolumeCurve
	bestRank := -1
	for i := range curves {
		c := &curves[i]
		if !c.Scope.Matches(o.category, method) ||
			c.Basis == pricing.BasisTotalPressSheets && sheets <= 0 ||
			c.Basis == pricing.BasisTotalAreaSqM && area.Sign() <= 0 {
			continue
		}
		if rank := 3*c.Scope.Specificity() + basisPreference(c.Basis); rank > bestRank {
			best, bestRank = c, rank
		}
	}
	if best == nil {
		return shared.One
	}

	volume := shared.Dec(int64(s.Quantity))
	switch best.Basis {
	case pricing.BasisTotalPressSheets:
		volume = shared.Dec(int64(sheets))
	case pricing.BasisTotalAreaSqM:
		volume = area
	}
	var tier *pricing.VolumeTier
	for i := range best.Tiers {
		t := &best.Tiers[i]
		if t.Matches(volume) && (tier == nil || t.MinThreshold.Greater(tier.MinThreshold)) {
			tier = t
		}
	}
	if tier == nil {
		return shared.One
	}
	return tier.Multiplier
}

func basisPreference(b pricing.VolumeBasis) int {
	switch b {
	case pricing.BasisTotalPressSheets:
		return 2
	case pricing.BasisTotalAreaSqM:
		return 1
	}
	return 0
}

func speedMultiplier(speed shared.ManufacturingSpeed, p *pricing.Pricelist, load pricing.DynamicPricingContext) pricing.SpeedMultiplierSummary {
	policy, ok := p.SpeedPolicies[speed]
	if !ok {
		return pricing.SpeedMultiplierSummary{Speed: speed, BaseMultiplier: shared.One, EffectiveMultiplier: shared.One}
	}
	effective := policy.BaseMultiplier
	if policy.SubjectToSurge {
		for _, q := range policy.QueueThresholds {
			if q.MinUtilisation.LessOrEqual(load.GlobalUtilisation) {
				effective = effective.Add(q.AdditionalMultiplier)
			}
		}
		for _, b := range load.BusyPeriods {
			effective = effective.Add(b.AdditionalMultiplier)
		}
		effective = effective.Min(load.ExpressMultiplierCap)
	}
	return pricing.SpeedMultiplierSummary{
		Speed:               speed,
		BaseMultiplier:      policy.BaseMultiplier,
		EffectiveMultiplier: effective,
		SurchargePercent:    effective.Sub(shared.One).Mul(shared.Hundred).Round(0),
	}
}

// speedAdjustment returns the line for the speed tier, or nil when the tier does not change the price.
func speedAdjustment(speed shared.ManufacturingSpeed, p *pricing.Pricelist, load pricing.DynamicPricingContext, net shared.Money) (*pricing.ChargeLine, shared.Money) {
	multiplier := speedMultiplier(speed, p, load).EffectiveMultiplier
	if multiplier.Equal(shared.One) {
		return nil, net
	}
	adjusted := net.Times(multiplier).Rounded()
	line := singleLine(pricing.SpeedAdjustment{Speed: speed, EffectiveMultiplier: multiplier}, adjusted.Sub(net).Rounded())
	return &line, adjusted
}
