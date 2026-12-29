package core

import (
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// component bills one part of the product. All its problems are reported, not just the first.
func (o offer) component(comp *pricing.Component, orderQty shared.Quantity) (pricing.ComponentQuote, []pricing.Error) {
	q := pricing.ComponentQuote{Key: comp.Key, SheetsUsed: comp.SheetsUsed}
	var errs []pricing.Error

	if p, ok := o.materialPrice(comp); ok {
		var err pricing.Error
		kind := pricing.MaterialCharge{MaterialId: comp.MaterialId, StockFormatId: comp.StockFormatId}
		q.MaterialLine, err = componentCharge{price: p, kind: kind, comp: comp, orderQty: orderQty, sides: 1}.line()
		if err != nil {
			errs = append(errs, err)
		}
	} else {
		errs = append(errs, pricing.MissingMaterialRate{MaterialId: comp.MaterialId, ComponentKey: comp.Key})
	}

	q.CuttingLine = o.cuttingLine(comp)

	if comp.PrintingMethodId != nil && comp.InkKey != nil {
		method, ink := *comp.PrintingMethodId, *comp.InkKey
		p, ok := o.find(pricing.PhaseVariable, &method, pricing.InkRate{PrintingMethodId: method, InkKey: ink})
		if ok {
			kind := pricing.InkCharge{PrintingMethodId: method, InkKey: ink}
			line, err := componentCharge{price: p, kind: kind, comp: comp, orderQty: orderQty, sides: 1}.line()
			if err != nil {
				errs = append(errs, err)
			}
			q.InkLine = &line
		}
	}

	for i := range comp.Finishes {
		f := &comp.Finishes[i]
		p, ok := o.finishPrice(comp, f)
		if !ok {
			continue // finishes without a price are free
		}
		line, err := finishCharge(p, comp, f, orderQty).line()
		if err != nil {
			errs = append(errs, err)
		}
		q.FinishLines = append(q.FinishLines, line)
	}
	return q, errs
}

// materialPrice prefers the rate for the stock format to the one for the material in any format.
func (o offer) materialPrice(comp *pricing.Component) (price, bool) {
	if comp.StockFormatId != nil {
		exact := pricing.MaterialRate{MaterialId: comp.MaterialId, StockFormatId: comp.StockFormatId}
		if p, ok := o.find(pricing.PhaseVariable, comp.PrintingMethodId, exact); ok {
			return p, true
		}
	}
	return o.find(pricing.PhaseVariable, comp.PrintingMethodId, pricing.MaterialRate{MaterialId: comp.MaterialId})
}

func (o offer) cuttingLine(comp *pricing.Component) *pricing.ChargeLine {
	if comp.SheetsUsed <= 0 || comp.GuillotineCutsPerSheet <= 0 {
		return nil
	}
	p, ok := o.find(pricing.PhaseVariable, comp.PrintingMethodId, pricing.GuillotineCutting{})
	if !ok {
		return nil
	}
	perSheet := simpleRate(p.rate).TimesInt(comp.GuillotineCutsPerSheet).Rounded()
	return &pricing.ChargeLine{
		Kind:         pricing.ChargeKind{V: pricing.CuttingCharge{CutsPerSheet: comp.GuillotineCutsPerSheet}},
		ComponentKey: &comp.Key,
		UnitPrice:    perSheet,
		Quantity:     shared.Dec(int64(comp.SheetsUsed)),
		Total:        perSheet.TimesInt(comp.SheetsUsed).Rounded(),
	}
}

// finishPrice prefers the rate of the finish itself to that of its type.
func (o offer) finishPrice(comp *pricing.Component, f *pricing.Finish) (price, bool) {
	return o.find(pricing.PhaseVariable, comp.PrintingMethodId,
		pricing.FinishRate{FinishId: f.FinishId, MultiplyBySides: true},
		pricing.FinishRate{FinishId: f.FinishId},
		pricing.FinishTypeRate{FinishTypeKey: f.FinishTypeKey, MultiplyBySides: true},
		pricing.FinishTypeRate{FinishTypeKey: f.FinishTypeKey},
	)
}

func finishCharge(p price, comp *pricing.Component, f *pricing.Finish, orderQty shared.Quantity) componentCharge {
	sides := 1
	switch t := p.target.V.(type) {
	case pricing.FinishRate:
		if t.MultiplyBySides {
			sides = f.SideMultiplier
		}
	case pricing.FinishTypeRate:
		if t.MultiplyBySides {
			sides = f.SideMultiplier
		}
	}
	return componentCharge{
		price:        p,
		kind:         pricing.FinishCharge{FinishId: f.FinishId, FinishTypeKey: f.FinishTypeKey},
		comp:         comp,
		orderQty:     orderQty,
		sides:        sides,
		param:        f.DiscreteParam,
		linearMeters: f.LinearMeters,
	}
}
