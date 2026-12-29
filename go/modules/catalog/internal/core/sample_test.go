package core_test

import (
	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

// A small catalog with one category per kind of product, and its rules.

const (
	booklets, brochures, stickers, rollUps = shared.CategoryId("booklets"), shared.CategoryId("brochures"),
		shared.CategoryId("stickers"), shared.CategoryId("rollups")
	art300, art115, clearVinyl, rollUpFilm, aluStand = shared.MaterialId("art-300"), shared.MaterialId("art-115"),
		shared.MaterialId("clear-vinyl"), shared.MaterialId("rollup-film"), shared.MaterialId("alu-stand-85")
	matteLam, glossLam, scoring, roundCorners = shared.FinishId("matte-lam"), shared.FinishId("gloss-lam"),
		shared.FinishId("scoring"), shared.FinishId("round-corners")
	digital, uvInkjet = shared.PrintingMethodId("digital"), shared.PrintingMethodId("uv-inkjet")
)

var (
	sra3Sheet = catalog.SheetStock{
		FormatId: "sra3", SheetSize: shared.SizeSRA3,
		DefaultBleed:  shared.UncheckedNonNegativeMm(shared.Dec(3)),
		DefaultGutter: shared.UncheckedNonNegativeMm(shared.Dec(2)),
	}
	vinylRoll = catalog.RollStock{FormatId: "roll-1370", RollWidth: shared.Mm(1370), PrintableWidth: shared.Mm(1350)}
)

func text(en string) shared.LocalizedString { return shared.Localized(en, "") }

func material(id shared.MaterialId, weight catalog.MaterialWeightCase, stock ...catalog.MediaFormatCase) catalog.Material {
	m := catalog.Material{
		Id: id, Name: text(string(id)), Family: catalog.FamilyPaper, SurfaceCoating: catalog.CoatingCoatedSilk,
		Weight: catalog.MaterialWeight{V: weight}, Enabled: true,
	}
	for _, s := range stock {
		m.StockFormats = append(m.StockFormats, catalog.MediaFormat{V: s})
	}
	return m
}

func finish(id shared.FinishId, kind catalog.FinishType, side catalog.FinishSidePolicyCase, params catalog.FinishParamSchemaCase) catalog.Finish {
	return catalog.Finish{
		Id: id, Name: text(string(id)), FinishType: kind, SidePolicy: catalog.FinishSidePolicy{V: side},
		ParamSchema: catalog.FinishParamSchema{V: params}, Enabled: true,
	}
}

func component(key shared.ComponentKey, materials []shared.MaterialId, finishes ...shared.FinishId) catalog.ComponentTemplate {
	return catalog.ComponentTemplate{
		Key: key, Label: text(string(key)), Required: true, Printable: true,
		AllowedMaterialIds: materials, AllowedFinishIds: finishes,
	}
}

func sampleCatalog() *catalog.ProductCatalog {
	lamination := catalog.SideSelectable{
		Allowed: []catalog.FinishSide{catalog.SideFront, catalog.SideBoth}, Default: catalog.SideFront,
	}
	papers := []shared.MaterialId{art300, art115}
	banner := component(shared.ComponentMain, []shared.MaterialId{rollUpFilm}, matteLam)
	banner.AllowedPrintingMethodIds = []shared.PrintingMethodId{uvInkjet}
	stand := component(shared.ComponentStand, []shared.MaterialId{aluStand})
	stand.Printable = false

	c := &catalog.ProductCatalog{
		Version: "2026.1",
		Categories: map[shared.CategoryId]catalog.ProductCategory{
			booklets: {
				Components: []catalog.ComponentTemplate{
					component(shared.ComponentCover, papers, matteLam, glossLam),
					component(shared.ComponentBody, papers),
				},
				SpecRequirements:         catalog.SpecRequirements{RequiresBinding: true},
				AllowedPrintingMethodIds: []shared.PrintingMethodId{digital},
			},
			brochures: {
				Components: []catalog.ComponentTemplate{
					component(shared.ComponentMain, papers, matteLam, glossLam, scoring, roundCorners),
				},
				SpecRequirements:         catalog.SpecRequirements{RequiresFoldedDimensions: true},
				AllowedPrintingMethodIds: []shared.PrintingMethodId{digital},
			},
			stickers: {
				Components: []catalog.ComponentTemplate{
					component(shared.ComponentMain, []shared.MaterialId{clearVinyl}, matteLam),
				},
				AllowedPrintingMethodIds: []shared.PrintingMethodId{digital, uvInkjet},
			},
			rollUps: {
				Components:               []catalog.ComponentTemplate{banner, stand},
				AllowedPrintingMethodIds: []shared.PrintingMethodId{digital},
			},
		},
		Materials: map[shared.MaterialId]catalog.Material{
			art300:     material(art300, catalog.Grammage{Weight: 300}, sra3Sheet),
			art115:     material(art115, catalog.Grammage{Weight: 115}, sra3Sheet),
			clearVinyl: material(clearVinyl, catalog.Grammage{Weight: 140}, vinylRoll),
			rollUpFilm: material(rollUpFilm, catalog.Grammage{Weight: 220}, vinylRoll),
			aluStand:   material(aluStand, catalog.UnitWeight{Grams: shared.UncheckedGrams(shared.Dec(2000))}, catalog.DiscreteBlank{}),
		},
		Finishes: map[shared.FinishId]catalog.Finish{
			matteLam: finish(matteLam, catalog.FinishLamination, lamination, catalog.NoParams{}),
			glossLam: finish(glossLam, catalog.FinishLamination, lamination, catalog.NoParams{}),
			scoring: finish(scoring, catalog.FinishScoring, catalog.SideNotApplicable{},
				catalog.CreaseCountSchema{MinCreases: 1, MaxCreases: 6}),
			roundCorners: finish(roundCorners, catalog.FinishRoundCorners, catalog.SideNotApplicable{},
				catalog.RoundCornersSchema{AllowedCornerCounts: []int{2, 4}, MinRadiusMm: 3, MaxRadiusMm: 10}),
		},
		PrintingMethods: map[shared.PrintingMethodId]catalog.PrintingMethod{
			digital: {
				Id: digital, Name: text("Digital Press"), ProcessType: catalog.ProcessDigital,
				MaxColorsPerSide: shared.Ptr(4), SupportsDoubleSided: true, Enabled: true,
			},
			uvInkjet: {
				Id: uvInkjet, Name: text("UV Inkjet"), ProcessType: catalog.ProcessUVCurableInkjet,
				MaxColorsPerSide:     shared.Ptr(5),
				SupportedSpecialInks: []catalog.SpecialInk{catalog.SpecialWhite, catalog.SpecialClearSpotVarnish},
				Enabled:              true,
			},
		},
	}
	for id, category := range c.Categories {
		category.Id, category.Name, category.Enabled = id, text(string(id)), true
		c.Categories[id] = category
	}
	return c
}

func forComponent(key shared.ComponentKey, p catalog.ComponentPredicateCase) catalog.ConfigPredicate {
	return catalog.ConfigPredicate{V: catalog.ForComponent{Key: key, Predicate: catalog.ComponentPredicate{V: p}}}
}

func binding(p catalog.BindingPredicateCase) catalog.ConfigPredicate {
	return catalog.ConfigPredicate{V: catalog.BindingCheck{Predicate: catalog.BindingPredicate{V: p}}}
}

func rule(id catalog.RuleId, scope catalog.RuleScopeCase, severity catalog.RuleSeverity, when, mustHold catalog.ConfigPredicate) catalog.CompatibilityRule {
	return catalog.CompatibilityRule{
		Id: id, Scope: catalog.RuleScope{V: scope}, Severity: severity, When: when, MustHold: mustHold,
		Reason: text("reason of " + string(id)), Enabled: true,
	}
}

func sampleRuleset() *catalog.CompatibilityRuleset {
	saddleStitched := binding(catalog.MethodIn{Methods: []catalog.BindingMethod{catalog.SaddleStitch}})
	inBooklets, inBrochures := catalog.ScopeCategory{CategoryId: booklets}, catalog.ScopeCategory{CategoryId: brochures}
	return &catalog.CompatibilityRuleset{Version: "2026.1", Rules: []catalog.CompatibilityRule{
		rule("saddle-body-max-gsm", inBooklets, catalog.SeverityError, saddleStitched,
			forComponent(shared.ComponentBody, catalog.MaxGrammage{MaxGsm: 170})),
		rule("saddle-pages", inBooklets, catalog.SeverityError, saddleStitched,
			catalog.ConfigPredicate{V: catalog.ConfigAnd{
				Left: binding(catalog.PagesDivisibleBy{Divisor: 4}), Right: binding(catalog.MaxPages{Max: 64}),
			}}),
		rule("heavy-fold-recommend-scoring", inBrochures, catalog.SeverityWarning,
			forComponent(shared.ComponentMain, catalog.MinGrammage{MinGsm: 170}),
			forComponent(shared.ComponentMain, catalog.HasFinishType{FinishType: catalog.FinishScoring})),
		rule("max-one-surface-finish", catalog.ScopeGlobal{}, catalog.SeverityError,
			catalog.ConfigPredicate{V: catalog.Always{}},
			catalog.ConfigPredicate{V: catalog.ForAllComponents{Predicate: catalog.ComponentPredicate{
				V: catalog.FinishCategoryCountAtMost{Category: catalog.FinishCategorySurface, MaxCount: 1},
			}}}),
	}}
}

func printed(key shared.ComponentKey, material shared.MaterialId, method shared.PrintingMethodId, ink catalog.InkConfiguration, finishes ...catalog.FinishSelection) catalog.ComponentSelection {
	return catalog.ComponentSelection{Key: key, MaterialId: material, PrintingMethodId: &method, InkConfiguration: &ink, Finishes: finishes}
}

func command(category shared.CategoryId, specs catalog.ProductSpecs, components ...catalog.ComponentSelection) catalog.ConfigureProductCmd {
	return catalog.ConfigureProductCmd{ConfigurationId: "cfg", CategoryId: category, Components: components, Specs: specs}
}

func flat(width, height int64, quantity shared.Quantity) catalog.ProductSpecs {
	return catalog.NewProductSpecs(catalog.Flat2D{Size: shared.Dim(width, height)}, quantity)
}

func triFold(quantity shared.Quantity) catalog.ProductSpecs {
	return catalog.NewProductSpecs(catalog.Folded2D{FinishedSize: shared.SizeDL, FoldType: catalog.FoldTri}, quantity)
}

func bound(pages int) catalog.ProductSpecs {
	specs := flat(148, 210, 100)
	specs.Binding = &catalog.BindingSpec{Method: catalog.SaddleStitch, TotalPages: pages}
	return specs
}
