package seed_test

import (
	"fmt"
	"testing"

	"mpbuilder/modules/catalog"
	catalogmemory "mpbuilder/modules/catalog/memory"
	"mpbuilder/modules/pricing"
	pricingmemory "mpbuilder/modules/pricing/memory"
	"mpbuilder/seed"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func TestSizes(t *testing.T) {
	c := seed.Catalog()
	testkit.Equal(t, map[string]int{
		"categories": 15, "materials": 50, "finishes": 29, "printing methods": 9, "showcases": 15, "rules": 40,
		"agreements": 20, "promo codes": 21, "cost sheets": 2, "speed policies": 10,
	}, map[string]int{
		"categories": len(c.Categories), "materials": len(c.Materials), "finishes": len(c.Finishes),
		"printing methods": len(c.PrintingMethods), "showcases": len(c.Showcases), "rules": len(seed.Ruleset().Rules),
		"agreements": len(seed.Agreements()), "promo codes": len(seed.PromoCodes()), "cost sheets": len(seed.CostSheets()),
		"speed policies": len(seed.SpeedPolicies()),
	})
}

func TestPricelistsByCzkVariant(t *testing.T) {
	for unitCzk, want := range map[bool][]shared.PricelistId{
		false: {"pl-usd-standard", "pl-czk-sheet"},
		true:  {"pl-usd-standard", "pl-czk-unit"},
	} {
		var got []shared.PricelistId
		for _, p := range seed.Pricelists(unitCzk) {
			got = append(got, p.Id)
		}
		testkit.Equal(t, want, got)
	}
}

func TestEveryCallReturnsItsOwnCopy(t *testing.T) {
	clear(seed.Catalog().Categories)
	if len(seed.Catalog().Categories) == 0 {
		t.Error("a caller changed the seed data")
	}
}

// Everything the prices and policies refer to must be in the catalog.
func TestReferences(t *testing.T) {
	c := seed.Catalog()
	category := func(where string, id shared.CategoryId) {
		if _, ok := c.Categories[id]; !ok {
			t.Errorf("%s: unknown category %s", where, id)
		}
	}
	material := func(where string, id shared.MaterialId) {
		if _, ok := c.Materials[id]; !ok {
			t.Errorf("%s: unknown material %s", where, id)
		}
	}
	finish := func(where string, id shared.FinishId) {
		if _, ok := c.Finishes[id]; !ok {
			t.Errorf("%s: unknown finish %s", where, id)
		}
	}
	for _, p := range append(seed.Pricelists(false), seed.Pricelists(true)...) {
		for _, e := range p.Entries {
			where := fmt.Sprintf("%s %s", p.Id, e.Id)
			switch target := e.Target.V.(type) {
			case pricing.MaterialRate:
				material(where, target.MaterialId)
			case pricing.FinishRate:
				finish(where, target.FinishId)
			}
			if e.Scope.CategoryId != nil {
				category(where, *e.Scope.CategoryId)
			}
			if m := e.Scope.PrintingMethodId; m != nil {
				if _, ok := c.PrintingMethods[*m]; !ok {
					t.Errorf("%s: unknown printing method %s", where, *m)
				}
			}
		}
	}
	for i, a := range seed.Agreements() {
		where := fmt.Sprintf("agreement %d", i)
		for id := range a.CategoryDiscounts {
			category(where, id)
		}
		for id := range a.MaterialDiscounts {
			material(where, id)
		}
		for id := range a.FixedMaterialRates {
			material(where, id)
		}
		for id := range a.FinishDiscounts {
			finish(where, id)
		}
	}
	for _, p := range seed.SpeedPolicies() {
		category("speed policy", p.CategoryId)
		for _, id := range p.BlockedMaterialIds {
			material("speed policy", id)
		}
	}
	for id := range c.Showcases {
		category("showcase", id)
	}
}

func TestEveryPresetHasAPrice(t *testing.T) {
	products := catalogmemory.New(seed.Catalog(), seed.Ruleset())
	for _, unitCzk := range []bool{false, true} {
		prices := pricingmemory.New(shared.NewEventBus(), pricing.ConstantCapacity(pricing.DefaultPricingContext()),
			seed.Pricing(unitCzk))
		quoted := 0
		for id, category := range seed.Catalog().Categories {
			if len(category.Presets) == 0 {
				t.Errorf("%s has no preset", id)
			}
			for _, preset := range category.Presets {
				cmd := catalog.ConfigureProductCmd{ConfigurationId: "cfg", CategoryId: id, Specs: preset.DefaultSpecs}
				for _, c := range preset.Components {
					cmd.Components = append(cmd.Components, catalog.ComponentSelection(c))
				}
				result, err := products.Configure(t.Context(), cmd)
				if err != nil {
					t.Errorf("%s: %v", preset.Id, err)
					continue
				}
				for _, currency := range []shared.Currency{shared.USD, shared.CZK} {
					q, err := prices.Quote(t.Context(), pricing.PriceQuoteCmd{
						QuoteId: "q", Subject: subject(&result.Product), Currency: currency,
					})
					if err != nil {
						t.Errorf("%s in %s: %v", preset.Id, currency, err)
						continue
					}
					quoted++
					if !q.NetTotal.IsPositive() || !q.GrossTotal.Equal(q.NetTotal.Add(q.Tax.TaxAmount)) {
						t.Errorf("%s in %s: net %v, tax %v, gross %v", preset.Id, currency, q.NetTotal, q.Tax.TaxAmount, q.GrossTotal)
					}
					if taxed := q.Tax.TaxAmount.IsPositive(); taxed != (currency == shared.CZK) {
						t.Errorf("%s in %s: tax %v", preset.Id, currency, q.Tax.TaxAmount)
					}
				}
			}
		}
		if quoted < 40 {
			t.Errorf("only %d quotes", quoted)
		}
	}
}

func subject(p *catalog.ConfiguredProduct) pricing.Subject {
	s := pricing.Subject{
		CategoryId: p.CategoryId, Quantity: p.Specs.Quantity, VersionCount: p.Specs.VersionCount, Speed: shared.SpeedStandard,
	}
	if fold, ok := catalog.FoldOf(p.Specs.Dimensions); ok {
		s.FoldKey = shared.Ptr(string(fold))
	}
	if p.Specs.Binding != nil {
		s.BindingKey = shared.Ptr(string(p.Specs.Binding.Method))
	}
	for _, c := range p.Components {
		s.Components = append(s.Components, component(c))
	}
	return s
}

func component(c catalog.ConfiguredComponent) pricing.Component {
	out := pricing.Component{
		Key: c.Key, MaterialId: c.Material.Id,
		UnitsPerProduct: c.Geometry.UnitsPerProduct, TotalFlatUnits: c.Geometry.TotalFlatUnits,
		AreaPerUnitSqM: c.Geometry.AreaPerUnitSqM, PerimeterPerUnitM: c.Geometry.PerimeterPerUnitM,
	}
	switch i := c.Geometry.Imposition.V.(type) {
	case catalog.SheetImposition:
		out.StockFormatId, out.SheetsUsed, out.GuillotineCutsPerSheet = &i.StockFormatId, i.SheetsNeeded, i.GuillotineCutsPerSheet
	case catalog.RollImposition:
		out.StockFormatId = &i.StockFormatId
	}
	if c.Print != nil {
		out.PrintingMethodId = &c.Print.PrintingMethod.Id
		out.PrintingProcessKey = shared.Ptr(string(c.Print.PrintingMethod.ProcessType))
		out.InkKey = &pricing.InkBillingKey{
			FrontNotation: c.Print.Ink.Front.Notation(), BackNotation: c.Print.Ink.Back.Notation(),
		}
	}
	for _, f := range c.Finishes {
		billed := pricing.Finish{FinishId: f.Finish.Id, FinishTypeKey: string(f.Finish.FinishType), SideMultiplier: f.SideMultiplier()}
		if f.Params != nil {
			switch p := f.Params.V.(type) {
			case catalog.Scoring:
				billed.DiscreteParam = &p.CreaseCount
			case catalog.Grommets:
				billed.DiscreteParam = &p.SpacingMm
			case catalog.Perforation:
				billed.DiscreteParam = &p.PitchMm
			case catalog.RoundCorners:
				billed.DiscreteParam = &p.CornerCount
			case catalog.LinearLength:
				billed.LinearMeters = &p.LengthMeters
			}
		}
		out.Finishes = append(out.Finishes, billed)
	}
	return out
}
