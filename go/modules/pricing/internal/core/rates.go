package core

import (
	"fmt"

	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// componentCharge is one thing billed on a component. The rate decides the unit it is billed by.
type componentCharge struct {
	price
	kind         pricing.ChargeKindCase
	comp         *pricing.Component
	orderQty     shared.Quantity
	sides        int
	param        *int
	linearMeters *shared.Decimal
}

func (c componentCharge) line() (pricing.ChargeLine, pricing.Error) {
	comp := c.comp
	units := shared.Dec(int64(comp.TotalFlatUnits))
	switch r := c.rate.(type) {
	case pricing.PerUnit:
		return c.at(r.Rate, units), nil

	case pricing.PerSheet:
		if comp.SheetsUsed > 0 {
			units = shared.Dec(int64(comp.SheetsUsed))
		}
		return c.at(r.Rate, units), nil

	case pricing.PerSqMeter:
		area := comp.AreaPerUnitSqM.Value().Mul(units)
		if r.MinBillableArea != nil {
			area = area.Max(r.MinBillableArea.Value())
		}
		return c.at(r.Rate, area), nil

	case pricing.TieredArea:
		total := comp.AreaPerUnitSqM.TimesInt(comp.TotalFlatUnits)
		lookup := total
		if r.Basis == pricing.PerItemArea {
			lookup = comp.AreaPerUnitSqM
		}
		tier := areaTier(r.Tiers, lookup)
		if tier == nil {
			return pricing.ChargeLine{}, pricing.NoMatchingAreaTier{MaterialId: comp.MaterialId, AreaSqM: lookup}
		}
		return c.at(tier.RatePerSqM, total.Value()), nil

	case pricing.PerLinearMeter:
		if c.linearMeters == nil {
			return pricing.ChargeLine{}, pricing.MissingLinearLength{Target: c.target, ComponentKey: comp.Key}
		}
		return c.at(r.Rate, c.linearMeters.MulInt(int(c.orderQty))), nil

	case pricing.PerPerimeterMeter:
		return c.at(r.Rate, comp.PerimeterPerUnitM.Mul(units)), nil

	case pricing.ByDiscreteParam:
		if c.param == nil {
			return pricing.ChargeLine{}, pricing.MissingDiscreteParam{Target: c.target, ComponentKey: comp.Key}
		}
		rate, ok := r.Rates[*c.param]
		if !ok {
			return pricing.ChargeLine{}, pricing.MissingDiscreteRate{Target: c.target, ParamValue: *c.param}
		}
		qty := shared.Dec(int64(c.orderQty))
		if r.ScaleByArea {
			qty = comp.AreaPerUnitSqM.Value().Mul(qty)
		}
		return c.at(rate, qty), nil

	case pricing.FlatFee:
		return c.at(r.Amount, shared.One), nil

	default:
		panic(fmt.Sprintf("unknown rate model %T", c.rate))
	}
}

// at bills qty at the rate. The unit price is rounded first, so the total is what the shown unit price gives.
func (c componentCharge) at(rate shared.Money, qty shared.Decimal) pricing.ChargeLine {
	unit := rate.TimesInt(c.sides).Rounded()
	return pricing.ChargeLine{
		Kind:         pricing.ChargeKind{V: c.kind},
		ComponentKey: &c.comp.Key,
		UnitPrice:    unit,
		Quantity:     qty,
		Total:        unit.Times(qty).Rounded(),
	}
}

func areaTier(tiers []pricing.AreaTier, area shared.SquareMeters) *pricing.AreaTier {
	var best *pricing.AreaTier
	for i := range tiers {
		t := &tiers[i]
		if t.MinArea.Cmp(area) <= 0 && (best == nil || t.MinArea.Cmp(best.MinArea) > 0) {
			best = t
		}
	}
	return best
}

// simpleRate is the amount of a rate that needs no measurement of a component; other models count as zero.
func simpleRate(rate pricing.RateModelCase) shared.Money {
	switch r := rate.(type) {
	case pricing.PerUnit:
		return r.Rate
	case pricing.PerSheet:
		return r.Rate
	case pricing.FlatFee:
		return r.Amount
	}
	return shared.Money{}
}

// flatAmount is simpleRate as a billed amount: rounded, except that a model without one stays a bare "0".
func flatAmount(rate pricing.RateModelCase) shared.Money {
	switch rate.(type) {
	case pricing.PerUnit, pricing.PerSheet, pricing.FlatFee:
		return simpleRate(rate).Rounded()
	}
	return shared.Money{}
}

// orderLine bills qty at an order-level rate. Unlike component lines, the total uses the unrounded rate.
func orderLine(rate pricing.RateModelCase, kind pricing.ChargeKindCase, qty shared.Decimal) pricing.ChargeLine {
	line := pricing.ChargeLine{Kind: pricing.ChargeKind{V: kind}, Quantity: qty}
	switch r := rate.(type) {
	case pricing.PerUnit, pricing.PerSheet:
		unit := simpleRate(r)
		line.UnitPrice, line.Total = unit.Rounded(), unit.Times(qty).Rounded()
	case pricing.FlatFee:
		line.UnitPrice = r.Amount.Rounded()
		line.Quantity, line.Total = shared.One, line.UnitPrice
	}
	return line
}

// singleLine is a one-off amount that belongs to no component.
func singleLine(kind pricing.ChargeKindCase, amount shared.Money) pricing.ChargeLine {
	return pricing.ChargeLine{Kind: pricing.ChargeKind{V: kind}, UnitPrice: amount, Quantity: shared.One, Total: amount}
}
