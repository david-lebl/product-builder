package storefront

import (
	"fmt"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/pricing"
	"mpbuilder/shared"
)

// localizedCharges lists every charge of a quote with its text, in the order in which they add up.
func localizedCharges(q *pricing.PriceQuote, c *catalog.ProductCatalog, lang shared.Language) []LocalizedChargeLine {
	labels := labeller{c, lang}
	out := make([]LocalizedChargeLine, 0, 8)
	add := func(lines ...pricing.ChargeLine) {
		for i := range lines {
			l := &lines[i]
			out = append(out, LocalizedChargeLine{labels.of(l.Kind), l.ComponentKey, l.UnitPrice, l.Quantity, l.Total})
		}
	}
	addOptional := func(l *pricing.ChargeLine) {
		if l != nil {
			add(*l)
		}
	}
	for i := range q.ComponentQuotes {
		cq := &q.ComponentQuotes[i]
		add(cq.MaterialLine)
		addOptional(cq.CuttingLine)
		addOptional(cq.InkLine)
		add(cq.FinishLines...)
	}
	add(q.OrderCharges...)
	addOptional(q.SpeedAdjustment)
	add(q.SetupFees...)
	addOptional(q.MinimumAdjustment)
	addOptional(q.PromoDiscount)
	return out
}

// labeller names charges. An entry that is no longer in the catalog is named by its id.
type labeller struct {
	catalog *catalog.ProductCatalog
	lang    shared.Language
}

func (l labeller) text(en, cs string, args ...any) string {
	if l.lang == shared.Cs {
		return fmt.Sprintf(cs, args...)
	}
	return fmt.Sprintf(en, args...)
}

func (l labeller) method(id shared.PrintingMethodId) string {
	if m, ok := l.catalog.PrintingMethods[id]; ok {
		return m.Name.In(l.lang)
	}
	return string(id)
}

func (l labeller) finish(id shared.FinishId, fallback string) string {
	if f, ok := l.catalog.Finishes[id]; ok {
		return f.Name.In(l.lang)
	}
	return fallback
}

func (l labeller) of(kind pricing.ChargeKind) string {
	switch k := kind.V.(type) {
	case pricing.MaterialCharge:
		if m, ok := l.catalog.Materials[k.MaterialId]; ok {
			return m.Name.In(l.lang)
		}
		return string(k.MaterialId)
	case pricing.CuttingCharge:
		return l.text("Guillotine cutting (%d cuts/sheet)", "Řezání (%d řezů/arch)", k.CutsPerSheet)
	case pricing.InkCharge:
		return l.text("%s ink (%s)", "Tisk %s (%s)", l.method(k.PrintingMethodId), k.InkKey.Notation())
	case pricing.FinishCharge:
		return l.finish(k.FinishId, k.FinishTypeKey)
	case pricing.PrintingMethodCharge:
		return l.method(k.PrintingMethodId)
	case pricing.PrintingProcessCharge:
		return l.text("Printing process (%s)", "Tiskový proces (%s)", k.ProcessKey)
	case pricing.CategoryCharge:
		if c, ok := l.catalog.Categories[k.CategoryId]; ok {
			return c.Name.In(l.lang)
		}
		return string(k.CategoryId)
	case pricing.FoldCharge:
		return l.text("Folding (%s)", "Skládání (%s)", k.FoldKey)
	case pricing.BindingCharge:
		return l.text("Binding (%s)", "Vazba (%s)", k.BindingKey)
	case pricing.VersionChangeCharge:
		return l.text("Artwork version change (+%d)", "Změna grafické verze (+%d)", k.ExtraVersions)
	case pricing.SpeedAdjustment:
		return l.text("Production speed (%s, %s%%)", "Rychlost výroby (%s, %s%%)", k.Speed, surcharge(k.EffectiveMultiplier))
	case pricing.SetupFee:
		return l.text("Setup fee — %s", "Příprava výroby — %s", l.target(k.Target))
	case pricing.MinimumOrderAdjustment:
		return l.text("Minimum order adjustment (%s)", "Dorovnání minimální objednávky (%s)", k.FloorNet)
	case pricing.PromoDiscount:
		return l.text("Promo code %s", "Slevový kód %s", k.Code)
	default:
		panic(fmt.Sprintf("unknown charge %T", k))
	}
}

// surcharge is the percentage a multiplier adds, always with its sign: "+35", "-10".
func surcharge(multiplier shared.Decimal) string {
	percent := multiplier.Sub(shared.One).Mul(shared.Hundred).Round(0)
	if percent.Sign() < 0 {
		return percent.String()
	}
	return "+" + percent.String()
}

func (l labeller) target(target pricing.Target) string {
	switch t := target.V.(type) {
	case pricing.FinishRate:
		return l.finish(t.FinishId, string(t.FinishId))
	case pricing.FinishTypeRate:
		return t.FinishTypeKey
	case pricing.PrintingMethodRate:
		return l.method(t.PrintingMethodId)
	case pricing.FoldRate:
		return t.FoldKey
	case pricing.BindingRate:
		return t.BindingKey
	}
	return target.V.String()
}
