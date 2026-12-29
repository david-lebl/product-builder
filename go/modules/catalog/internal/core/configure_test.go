package core_test

import (
	"slices"
	"testing"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/catalog/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

func configure(t *testing.T, cmd catalog.ConfigureProductCmd) *catalog.ConfigurationResult {
	t.Helper()
	result, err := memory.New(sampleCatalog(), sampleRuleset()).Configure(t.Context(), cmd)
	if err != nil {
		t.Fatal(err)
	}
	return result
}

func TestCoverWeightDoesNotTriggerTheBodyRule(t *testing.T) {
	result := configure(t, command(booklets, bound(64),
		printed(shared.ComponentCover, art300, digital, catalog.Cmyk4_4,
			catalog.FinishSelection{FinishId: matteLam, RequestedSide: shared.Ptr(catalog.SideFront)}),
		printed(shared.ComponentBody, art115, digital, catalog.Cmyk4_4)))
	if len(result.Warnings) > 0 {
		t.Error(result.Warnings)
	}
	cover, body := result.Product.Components[0], result.Product.Components[1]
	testkit.Equal(t, shared.Dim(296, 210), cover.Geometry.FlatSize)
	// One spread for the cover; (64-4)/4 = 15 for the body.
	if cover.Geometry.UnitsPerProduct != 1 || body.Geometry.UnitsPerProduct != 15 {
		t.Error(cover.Geometry.UnitsPerProduct, body.Geometry.UnitsPerProduct)
	}
	// 0.06216 m² × 300 g + 15 × 0.06216 m² × 115 g = 18.65 g + 107.23 g
	if w := result.Product.Weight; w.WeightPerProduct.String() != "125.88" || w.TotalWeight.String() != "12588.00" {
		t.Error(w.WeightPerProduct, w.TotalWeight)
	}
}

func TestUnscoredHeavyFoldIsOnlyAWarning(t *testing.T) {
	unscored := configure(t, command(brochures, triFold(200), printed(shared.ComponentMain, art300, digital, catalog.Cmyk4_4)))
	geometry := unscored.Product.Components[0].Geometry
	testkit.Equal(t, shared.Dim(297, 210), geometry.FlatSize)
	if _, onSheets := geometry.Imposition.V.(catalog.SheetImposition); !onSheets {
		t.Errorf("%T", geometry.Imposition.V)
	}
	testkit.Equal(t, []catalog.ConfigurationWarning{
		{RuleId: "heavy-fold-recommend-scoring", Reason: text("reason of heavy-fold-recommend-scoring")},
	}, unscored.Warnings)

	scored := configure(t, command(brochures, triFold(200), printed(shared.ComponentMain, art300, digital, catalog.Cmyk4_4,
		catalog.FinishSelection{FinishId: scoring, Params: &catalog.FinishParams{V: catalog.Scoring{CreaseCount: 2}}})))
	if len(scored.Warnings) > 0 {
		t.Error(scored.Warnings)
	}
}

func TestRollUpCombinesPrintAndHardware(t *testing.T) {
	result := configure(t, command(rollUps, flat(850, 2000, 2),
		printed(shared.ComponentMain, rollUpFilm, uvInkjet, catalog.Cmyk4_0),
		catalog.ComponentSelection{Key: shared.ComponentStand, MaterialId: aluStand}))
	banner, stand := result.Product.Components[0], result.Product.Components[1]
	if banner.Print == nil || stand.Print != nil {
		t.Error("only the banner is printed")
	}
	if _, onRoll := banner.Geometry.Imposition.V.(catalog.RollImposition); !onRoll {
		t.Errorf("%T", banner.Geometry.Imposition.V)
	}
	testkit.Equal(t, catalog.ImpositionResult{V: catalog.DiscreteUnit{TotalUnits: 2}}, stand.Geometry.Imposition)
	// 0.85 m × 2 m × 220 g + 2000 g
	if w := result.Product.Weight.WeightPerProduct.String(); w != "2374.00" {
		t.Error(w)
	}
}

func TestConfigurationProblems(t *testing.T) {
	side := func(id shared.FinishId, s catalog.FinishSide) catalog.FinishSelection {
		return catalog.FinishSelection{FinishId: id, RequestedSide: &s}
	}
	params := func(id shared.FinishId, p catalog.FinishParamsCase) catalog.FinishSelection {
		return catalog.FinishSelection{FinishId: id, Params: &catalog.FinishParams{V: p}}
	}
	brochure := func(finishes ...catalog.FinishSelection) catalog.ConfigureProductCmd {
		return command(brochures, triFold(100), printed(shared.ComponentMain, art115, digital, catalog.Cmyk4_4, finishes...))
	}
	sticker := func(method shared.PrintingMethodId, ink catalog.InkConfiguration) catalog.ConfigureProductCmd {
		return command(stickers, flat(100, 100, 50), printed(shared.ComponentMain, clearVinyl, method, ink))
	}
	cover := printed(shared.ComponentCover, art300, digital, catalog.Cmyk4_4)
	body := printed(shared.ComponentBody, art115, digital, catalog.Cmyk4_4)
	insert := printed(shared.ComponentInsert, art115, digital, catalog.Cmyk4_4)

	service := memory.New(sampleCatalog(), sampleRuleset())
	for _, c := range []struct {
		name string
		cmd  catalog.ConfigureProductCmd
		want string
	}{
		{"white under clear vinyl", sticker(uvInkjet, catalog.Cmyk4W_0), ""},
		{"white on a digital press", sticker(digital, catalog.Cmyk4W_0), "Configuration failed with 2 error(s): " +
			"Ink colors (5) on 'main' exceed method 'digital' limit (4); " +
			"Printing method 'digital' does not support special ink White on 'main'"},
		{"double-sided UV", sticker(uvInkjet, catalog.Cmyk4_4),
			"Printing method 'uv-inkjet' does not support double-sided printing on 'main'"},
		{"printed stand", command(rollUps, flat(850, 2000, 2),
			printed(shared.ComponentMain, rollUpFilm, uvInkjet, catalog.Cmyk4_0),
			printed(shared.ComponentStand, aluStand, uvInkjet, catalog.Cmyk4_0)),
			"Non-printable component 'stand' must not carry printing method or ink"},
		{"component override of the category's methods", command(rollUps, flat(850, 2000, 2),
			printed(shared.ComponentMain, rollUpFilm, digital, catalog.Cmyk4_0),
			catalog.ComponentSelection{Key: shared.ComponentStand, MaterialId: aluStand}),
			"Printing method 'digital' is not allowed for 'rollups/main'"},
		{"missing print", command(stickers, flat(100, 100, 50),
			catalog.ComponentSelection{Key: shared.ComponentMain, MaterialId: clearVinyl}),
			"Printable component 'main' requires printing method and ink configuration"},
		{"structure", command(booklets, flat(148, 210, 100), cover, cover, insert), "Configuration failed with 5 error(s): " +
			"Duplicate component 'cover' in configuration; Category 'booklets' requires component 'body'; " +
			"Component 'insert' is not defined for category 'booklets'; Category 'booklets' requires specification: BindingSpec; " +
			"Component 'insert' is not defined for category 'booklets'"},
		{"both saddle stitch rules", command(booklets, bound(66), cover, printed(shared.ComponentBody, art300, digital, catalog.Cmyk4_4)),
			"Configuration failed with 2 error(s): Rule 'saddle-body-max-gsm' violated: reason of saddle-body-max-gsm; " +
				"Rule 'saddle-pages' violated: reason of saddle-pages"},
		{"unknown references", command(brochures, flat(99, 210, 1),
			printed(shared.ComponentMain, "nope", "nope", catalog.Cmyk4_0, catalog.FinishSelection{FinishId: "nope"})),
			"Configuration failed with 4 error(s): Category 'brochures' requires specification: Folded2D dimensions; " +
				"Material 'nope' not found; Printing method 'nope' not found; Finish 'nope' not found"},
		{"references of another category", command(brochures, triFold(1),
			printed(shared.ComponentMain, clearVinyl, uvInkjet, catalog.Cmyk4_0)),
			"Configuration failed with 2 error(s): Material 'clear-vinyl' is not allowed for 'brochures/main'; " +
				"Printing method 'uv-inkjet' is not allowed for 'brochures/main'"},
		{"oversized sheet", command(booklets, func() catalog.ProductSpecs {
			s := bound(8)
			s.Dimensions = catalog.ProductDimensions{V: catalog.Flat2D{Size: shared.Dim(250, 353)}}
			return s
		}(), cover, body), "Configuration failed with 2 error(s): " +
			"Flat size 500×353mm on 'cover' exceeds all stock formats of 'art-300'; " +
			"Flat size 500×353mm on 'body' exceeds all stock formats of 'art-115'"},

		{"two laminations", brochure(catalog.FinishSelection{FinishId: matteLam}, catalog.FinishSelection{FinishId: glossLam}),
			"Rule 'max-one-surface-finish' violated: reason of max-one-surface-finish"},
		{"side and parameters", brochure(side(matteLam, catalog.SideBack), params(roundCorners, catalog.RoundCorners{CornerCount: 3, RadiusMm: 20})),
			"Configuration failed with 3 error(s): " +
				"Invalid finish side for 'matte-lam': Side Back not in allowed set Set(Front, Both); " +
				"Invalid finish parameters for 'round-corners': cornerCount 3 not in Set(2, 4); " +
				"Invalid finish parameters for 'round-corners': radiusMm 20 not in [3, 10]"},
		{"side of a finish without sides", brochure(catalog.FinishSelection{
			FinishId: scoring, RequestedSide: shared.Ptr(catalog.SideFront),
			Params: &catalog.FinishParams{V: catalog.Scoring{CreaseCount: 1}},
		}), "Invalid finish side for 'scoring': Finish does not accept a side (Front)"},
		{"missing parameters", brochure(catalog.FinishSelection{FinishId: roundCorners}),
			"Invalid finish parameters for 'round-corners': Missing required parameters for schema RoundCornersSchema(Set(2, 4),3,10)"},
		{"unexpected parameters", brochure(params(matteLam, catalog.FoilStamping{Color: catalog.FoilGold})),
			"Invalid finish parameters for 'matte-lam': Finish accepts no parameters, got FoilStamping(Gold)"},
		{"wrong parameters", brochure(params(scoring, catalog.LinearLength{LengthMeters: shared.MustDec("1.50")})),
			"Invalid finish parameters for 'scoring': Parameter LinearLength(1.50) does not match schema CreaseCountSchema(1,6)"},
		{"parameter out of range", brochure(params(scoring, catalog.Scoring{CreaseCount: 7})),
			"Invalid finish parameters for 'scoring': Crease count 7 not in [1, 6]"},
	} {
		t.Run(c.name, func(t *testing.T) {
			message := ""
			if _, err := service.Configure(t.Context(), c.cmd); err != nil {
				message = err.Error()
			}
			if message != c.want {
				t.Errorf("\nwant %s\ngot  %s", c.want, message)
			}
		})
	}
}

func TestDisabledEntitiesCannotBeConfigured(t *testing.T) {
	cmd := command(brochures, triFold(100), printed(shared.ComponentMain, art300, digital, catalog.Cmyk4_0,
		catalog.FinishSelection{FinishId: matteLam}))
	for _, c := range []struct {
		disable func(*catalog.ProductCatalog)
		want    catalog.Error
	}{
		{func(c *catalog.ProductCatalog) {
			v := c.Categories[brochures]
			v.Enabled = false
			c.Categories[brochures] = v
		},
			catalog.CategoryDisabled{CategoryId: brochures}},
		{func(c *catalog.ProductCatalog) { v := c.Materials[art300]; v.Enabled = false; c.Materials[art300] = v },
			catalog.MaterialDisabled{MaterialId: art300}},
		{func(c *catalog.ProductCatalog) {
			v := c.Finishes[matteLam]
			v.Enabled = false
			c.Finishes[matteLam] = v
		},
			catalog.FinishDisabled{FinishId: matteLam}},
		{func(c *catalog.ProductCatalog) {
			v := c.PrintingMethods[digital]
			v.Enabled = false
			c.PrintingMethods[digital] = v
		},
			catalog.PrintingMethodDisabled{MethodId: digital}},
	} {
		doc := sampleCatalog()
		c.disable(doc)
		_, err := memory.New(doc, sampleRuleset()).Configure(t.Context(), cmd)
		if err != error(c.want) {
			t.Errorf("want %v, got %v", c.want, err)
		}
	}

	rules := sampleRuleset()
	for i := range rules.Rules {
		rules.Rules[i].Enabled = false
	}
	cmd.Components[0].Finishes = []catalog.FinishSelection{{FinishId: matteLam}, {FinishId: glossLam}}
	if _, err := memory.New(sampleCatalog(), rules).Configure(t.Context(), cmd); err != nil {
		t.Errorf("disabled rules still apply: %v", err)
	}
}

func TestCompatibleFinishes(t *testing.T) {
	offered := func(c *catalog.ProductCatalog, selected ...shared.FinishId) (ids []shared.FinishId) {
		t.Helper()
		finishes, err := memory.New(c, sampleRuleset()).CompatibleFinishes(t.Context(), brochures, shared.ComponentMain, art300,
			shared.Ptr(digital), selected)
		if err != nil {
			t.Fatal(err)
		}
		for _, f := range finishes {
			ids = append(ids, f.Id)
		}
		return ids
	}
	testkit.Equal(t, []shared.FinishId{matteLam, glossLam, scoring, roundCorners}, offered(sampleCatalog()))
	testkit.Equal(t, []shared.FinishId{matteLam, scoring, roundCorners}, offered(sampleCatalog(), matteLam))

	c := sampleCatalog()
	disabled := c.Finishes[matteLam]
	disabled.Enabled = false
	c.Finishes[matteLam] = disabled
	if ids := offered(c); slices.Contains(ids, matteLam) || !slices.Contains(ids, glossLam) {
		t.Error(ids)
	}
}

func TestOptionQueriesNameUnknownReferences(t *testing.T) {
	service := memory.New(sampleCatalog(), sampleRuleset())
	for _, c := range []struct {
		category shared.CategoryId
		key      shared.ComponentKey
		material shared.MaterialId
		method   shared.PrintingMethodId
		want     catalog.Error
	}{
		{"nope", shared.ComponentMain, art300, digital, catalog.CategoryNotFound{CategoryId: "nope"}},
		{brochures, shared.ComponentBody, art300, digital, catalog.UnexpectedComponent{CategoryId: brochures, Key: shared.ComponentBody}},
		{brochures, shared.ComponentMain, "nope", digital, catalog.MaterialNotFound{MaterialId: "nope"}},
		{brochures, shared.ComponentMain, art300, "nope", catalog.PrintingMethodNotFound{MethodId: "nope"}},
	} {
		if _, err := service.CompatibleFinishes(t.Context(), c.category, c.key, c.material, &c.method, nil); err != error(c.want) {
			t.Errorf("want %v, got %v", c.want, err)
		}
		if _, err := service.FinishParameterLimits(t.Context(), c.category, c.key, c.material, &c.method); err != error(c.want) {
			t.Errorf("want %v, got %v", c.want, err)
		}
	}
}

func TestFinishParameterLimitsTakeTheTightestTriggeredCap(t *testing.T) {
	limit := func(n int64) catalog.ComponentPredicate {
		return catalog.ComponentPredicate{V: catalog.FinishParamMax{FinishType: catalog.FinishScoring, MaxValue: shared.Dec(n)}}
	}
	main := func(p catalog.ComponentPredicate) catalog.ConfigPredicate {
		return forComponent(shared.ComponentMain, p.V)
	}
	hasScoring := catalog.ComponentPredicate{V: catalog.HasFinishType{FinishType: catalog.FinishScoring}}
	heavy := catalog.ComponentPredicate{V: catalog.MinGrammage{MinGsm: 250}}
	always := catalog.ConfigPredicate{V: catalog.Always{}}

	ruleset := &catalog.CompatibilityRuleset{Version: "1", Rules: []catalog.CompatibilityRule{
		// Applies although scoring is not selected yet.
		rule("scored", catalog.ScopeGlobal{}, catalog.SeverityError, main(hasScoring), main(limit(5))),
		// "Not heavy, or at most 3": only for heavy paper.
		rule("heavy", catalog.ScopeGlobal{}, catalog.SeverityError, always, main(catalog.ComponentPredicate{V: catalog.ComponentOr{
			Left:  catalog.ComponentPredicate{V: catalog.ComponentNot{Inner: heavy}},
			Right: limit(3),
		}})),
		rule("advice", catalog.ScopeGlobal{}, catalog.SeverityWarning, always, main(limit(1))),
		rule("elsewhere", catalog.ScopeCategory{CategoryId: booklets}, catalog.SeverityError, always, main(limit(1))),
		rule("printed", catalog.ScopeGlobal{}, catalog.SeverityError,
			main(catalog.ComponentPredicate{V: catalog.HasPrintingMethod{MethodId: digital}}), main(limit(2))),
	}}
	service := memory.New(sampleCatalog(), ruleset)
	for _, c := range []struct {
		material shared.MaterialId
		method   *shared.PrintingMethodId
		want     int64
	}{{art300, nil, 3}, {art115, nil, 5}, {art300, shared.Ptr(digital), 2}} {
		limits, err := service.FinishParameterLimits(t.Context(), brochures, shared.ComponentMain, c.material, c.method)
		if err != nil {
			t.Fatal(err)
		}
		testkit.Equal(t, map[catalog.FinishType]shared.Decimal{catalog.FinishScoring: shared.Dec(c.want)}, limits)
	}
}
