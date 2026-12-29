package catalog_test

import (
	"encoding/json/v2"
	"errors"
	"io"
	"slices"
	"testing"

	. "mpbuilder/modules/catalog"
	"mpbuilder/modules/catalog/memory"
	"mpbuilder/shared"
	"mpbuilder/testkit"
)

// These tests run the service over the catalog and rules every server is seeded with.

func seeded(t testing.TB) Service { return memory.New(seedCatalog(t), seedRuleset(t)) }

func presetCmd(category shared.CategoryId, preset CategoryPreset) ConfigureProductCmd {
	cmd := ConfigureProductCmd{ConfigurationId: "cfg-preset", CategoryId: category, Specs: preset.DefaultSpecs}
	for _, c := range preset.Components {
		cmd.Components = append(cmd.Components, ComponentSelection(c))
	}
	return cmd
}

func TestEveryPresetConfigures(t *testing.T) {
	service := seeded(t)
	c, err := service.GetCatalog(t.Context())
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, []int{50, 9, 29, 15, 15},
		[]int{len(c.Materials), len(c.PrintingMethods), len(c.Finishes), len(c.Categories), len(c.Showcases)})
	presets := 0
	for id, category := range c.Categories {
		for _, preset := range category.Presets {
			presets++
			result, err := service.Configure(t.Context(), presetCmd(id, preset))
			if err != nil {
				t.Errorf("%s: %v", preset.Id, err)
				continue
			}
			if w := result.Product.Weight; w == nil || w.TotalWeight.Value().Sign() <= 0 {
				t.Errorf("%s: weight %v", preset.Id, w)
			}
		}
	}
	if presets < 20 {
		t.Errorf("only %d presets", presets)
	}
}

func printed(key shared.ComponentKey, material shared.MaterialId, method shared.PrintingMethodId, ink InkConfiguration, finishes ...FinishSelection) ComponentSelection {
	return ComponentSelection{Key: key, MaterialId: material, PrintingMethodId: &method, InkConfiguration: &ink, Finishes: finishes}
}

func finish(id shared.FinishId) FinishSelection { return FinishSelection{FinishId: id} }

func finishWith(id shared.FinishId, params FinishParamsCase) FinishSelection {
	return FinishSelection{FinishId: id, Params: &FinishParams{V: params}}
}

func flat(width, height int64, quantity shared.Quantity) ProductSpecs {
	return NewProductSpecs(Flat2D{Size: shared.Dim(width, height)}, quantity)
}

func area(width, height int64, quantity shared.Quantity) ProductSpecs {
	return NewProductSpecs(PrintArea{Area: shared.Dim(width, height)}, quantity)
}

func violates(err error, rule RuleId) bool {
	if all, ok := errors.AsType[ConfigurationValidationFailed](err); ok {
		for _, e := range all.Errors {
			if violates(e.V, rule) {
				return true
			}
		}
	}
	violation, ok := errors.AsType[RuleViolation](err)
	return ok && violation.RuleId == rule
}

func TestSeededRules(t *testing.T) {
	flyer := flat(148, 210, 250)
	flyer.Orientation = shared.Ptr(OrientationPortrait)
	card, banner, rollUp, sticker := flat(85, 55, 100), flat(2000, 1000, 2), flat(850, 2000, 1), flat(100, 100, 100)
	badge := NewProductSpecs(Circular{Diameter: shared.Mm(58)}, 50)
	brochure := NewProductSpecs(Folded2D{FinishedSize: shared.SizeDL, FoldType: FoldTri}, 200)
	booklet := flat(210, 297, 100)
	booklet.Binding = &BindingSpec{Method: SaddleStitch, TotalPages: 80}

	main := func(material shared.MaterialId, method shared.PrintingMethodId, ink InkConfiguration, finishes ...FinishSelection) []ComponentSelection {
		return []ComponentSelection{printed(shared.ComponentMain, material, method, ink, finishes...)}
	}
	bound := func(body shared.MaterialId) []ComponentSelection {
		return []ComponentSelection{
			printed(shared.ComponentCover, "mat-coated-300gsm", "pm-digital", Cmyk4_4),
			printed(shared.ComponentBody, body, "pm-digital", Cmyk4_4),
		}
	}
	const valid, anyError = RuleId(""), RuleId("*")

	service := seeded(t)
	for _, c := range []struct {
		name       string
		category   shared.CategoryId
		specs      ProductSpecs
		components []ComponentSelection
		violated   RuleId
	}{
		{"UV coating on textured kraft", "cat-business-cards", card,
			main("mat-kraft", "pm-digital", Cmyk4_0, finish("fin-uv-coating")), "rule-textured-no-uv"},
		{"lamination on light paper", "cat-flyers", flyer,
			main("mat-coated-glossy-130gsm", "pm-digital", Cmyk4_0, finish("fin-matte-lamination")), "rule-lamination-min-weight"},
		{"lamination on heavy paper", "cat-flyers", flyer,
			main("mat-coated-matte-250gsm", "pm-digital", Cmyk4_0, finish("fin-matte-lamination")), valid},
		{"two laminations", "cat-business-cards", card,
			main("mat-coated-300gsm", "pm-digital", Cmyk4_0, finish("fin-matte-lamination"), finish("fin-gloss-lamination")),
			"rule-matte-gloss-lam-exclusive"},
		{"spot varnish alone", "cat-business-cards", card,
			main("mat-coated-300gsm", "pm-digital", Cmyk4_0, finish("fin-varnish")), "rule-spot-varnish-requires-lamination"},
		{"spot varnish over lamination", "cat-business-cards", card,
			main("mat-coated-300gsm", "pm-digital", Cmyk4_0, finish("fin-matte-lamination"), finish("fin-varnish")), valid},
		{"aqueous coating on a digital press", "cat-flyers", flyer,
			main("mat-coated-glossy-130gsm", "pm-digital", Cmyk4_0, finish("fin-aqueous-coating")), "rule-aqueous-requires-offset"},
		{"aqueous coating on offset", "cat-flyers", flyer,
			main("mat-coated-glossy-130gsm", "pm-offset", Cmyk4_0, finish("fin-aqueous-coating")), valid},
		{"foil on kraft", "cat-business-cards", card,
			main("mat-kraft", "pm-digital", Cmyk4_0, finishWith("fin-foil-stamping", FoilStamping{FoilGold})), "rule-foil-requires-smooth"},

		{"two creases", "cat-brochures", brochure,
			main("mat-coated-matte-200gsm", "pm-digital", Cmyk4_4, finishWith("fin-scoring", Scoring{2})), valid},
		{"too many creases", "cat-brochures", brochure,
			main("mat-coated-matte-200gsm", "pm-digital", Cmyk4_4, finishWith("fin-scoring", Scoring{6})), "rule-brochures-max-creases"},
		{"light body in a heavy cover", "cat-booklets", booklet, bound("mat-coated-glossy-130gsm"), valid},
		{"heavy saddle-stitched body", "cat-booklets", booklet, bound("mat-coated-glossy-170gsm"), "rule-booklets-saddle-heavy-body-170"},

		{"rope without grommets", "cat-banners", banner,
			main("mat-pvc-510g", "pm-solvent-inkjet", Cmyk4_0, finishWith("fin-gum-rope", LinearLength{shared.Dec(4)})),
			"rule-gum-rope-requires-grommets"},
		{"double-sided banner", "cat-banners", banner, main("mat-pvc-510g", "pm-solvent-inkjet", Cmyk4_4), anyError},
		{"roll-up without a stand", "cat-roll-ups", rollUp, main("mat-rollup-banner-film", "pm-solvent-inkjet", Cmyk4_0), valid},
		{"printed roll-up stand", "cat-roll-ups", rollUp, append(
			main("mat-rollup-banner-film", "pm-solvent-inkjet", Cmyk4_0),
			printed(shared.ComponentStand, "mat-rollup-stand-economy", "pm-solvent-inkjet", Cmyk4_0)), anyError},
		{"roll-up of an odd size", "cat-roll-ups", flat(900, 2000, 1),
			main("mat-rollup-banner-film", "pm-solvent-inkjet", Cmyk4_0), "rule-rollups-exact-sizes"},
		{"vinyl on a digital press", "cat-stickers", sticker, main("mat-vinyl", "pm-digital", Cmyk4_0),
			"rule-stickers-vinyl-requires-large-format"},
		{"white under clear vinyl", "cat-stickers", sticker,
			main("mat-clear-vinyl", "pm-uv-inkjet", Cmyk4W_0, finish("fin-kiss-cut")), valid},
		{"kiss cut and die cut", "cat-stickers", sticker,
			main("mat-adhesive-stock", "pm-digital", Cmyk4_0, finish("fin-kiss-cut"), finish("fin-die-cut")), "rule-kisscut-diecut-exclusive"},

		{"sublimation on cotton", "cat-tshirts", area(280, 350, 10), main("mat-cotton-tshirt-180", "pm-sublimation", Cmyk4_0),
			"rule-tshirts-sublimation-polyester-only"},
		{"sublimation on polyester", "cat-tshirts", area(280, 350, 10), main("mat-polyester-tshirt", "pm-sublimation", Cmyk4_0), valid},
		{"screen print of ten shirts", "cat-tshirts", area(280, 350, 10), main("mat-cotton-tshirt-180", "pm-screen-print", Cmyk4_0),
			"rule-tshirts-min-qty-screenprint"},
		{"badge with two backs", "cat-pin-badges", badge,
			main("mat-tinplate-badge", "pm-digital", Cmyk4_0, finish("fin-safety-pin"), finish("fin-magnet-back")),
			"rule-pinbadges-single-back-mechanism"},
		{"three mugs", "cat-cups", area(200, 85, 3), main("mat-ceramic-mug-white", "pm-sublimation", Cmyk4_0), "rule-cups-min-qty"},
		{"sublimation on steel", "cat-cups", area(200, 85, 12), main("mat-stainless-travel-mug", "pm-sublimation", Cmyk4_0),
			"rule-cups-sublimation-glazed-only"},
		{"UV print on steel", "cat-cups", area(200, 85, 12), main("mat-stainless-travel-mug", "pm-uv-inkjet", Cmyk4W_0), valid},
	} {
		t.Run(c.name, func(t *testing.T) {
			_, err := service.Configure(t.Context(), ConfigureProductCmd{
				ConfigurationId: "cfg", CategoryId: c.category, Components: c.components, Specs: c.specs,
			})
			switch {
			case c.violated == valid && err != nil:
				t.Error(err)
			case c.violated == anyError && err == nil:
				t.Error("accepted")
			case c.violated != valid && c.violated != anyError && !violates(err, c.violated):
				t.Errorf("want a violation of %s, got %v", c.violated, err)
			}
		})
	}
}

func TestBrochureUnfoldsAndAdvisesScoring(t *testing.T) {
	service := seeded(t)
	result, err := service.Configure(t.Context(), ConfigureProductCmd{
		ConfigurationId: "cfg", CategoryId: "cat-brochures",
		Components: []ComponentSelection{printed(shared.ComponentMain, "mat-coated-matte-200gsm", "pm-digital", Cmyk4_4)},
		Specs:      NewProductSpecs(Folded2D{FinishedSize: shared.SizeDL, FoldType: FoldTri}, 200),
	})
	if err != nil {
		t.Fatal(err)
	}
	geometry := result.Product.Components[0].Geometry
	testkit.Equal(t, shared.Dim(297, 210), geometry.FlatSize)
	sheets := geometry.Imposition.V.(SheetImposition)
	if sheets.PiecesPerSheet != 2 || sheets.SheetsNeeded != 100 {
		t.Error(sheets)
	}
	if len(result.Warnings) != 1 || result.Warnings[0].RuleId != "rule-brochures-heavy-stock-scoring-advisory" {
		t.Error(result.Warnings)
	}
	limits, err := service.FinishParameterLimits(t.Context(), "cat-brochures", shared.ComponentMain,
		"mat-coated-matte-200gsm", shared.Ptr(shared.PrintingMethodId("pm-digital")))
	if err != nil {
		t.Fatal(err)
	}
	if limit, ok := limits[FinishScoring]; !ok || !limit.Less(shared.Dec(6)) {
		t.Error(limits)
	}
}

func TestSeededCompatibleFinishes(t *testing.T) {
	service := seeded(t)
	for _, c := range []struct {
		category         shared.CategoryId
		material         shared.MaterialId
		selected         []shared.FinishId
		offered, refused []shared.FinishId
	}{
		{"cat-business-cards", "mat-kraft", nil, nil, []shared.FinishId{"fin-uv-coating", "fin-foil-stamping"}},
		{"cat-flyers", "mat-coated-glossy-130gsm", nil, nil, []shared.FinishId{"fin-matte-lamination", "fin-aqueous-coating"}},
		{"cat-business-cards", "mat-coated-300gsm", nil, []shared.FinishId{"fin-matte-lamination"}, []shared.FinishId{"fin-varnish"}},
		{"cat-business-cards", "mat-coated-300gsm", []shared.FinishId{"fin-matte-lamination", "fin-matte-lamination"},
			[]shared.FinishId{"fin-matte-lamination", "fin-varnish"}, []shared.FinishId{"fin-gloss-lamination"}},
	} {
		finishes, err := service.CompatibleFinishes(t.Context(), c.category, shared.ComponentMain, c.material,
			shared.Ptr(shared.PrintingMethodId("pm-digital")), c.selected)
		if err != nil {
			t.Fatal(err)
		}
		offers := func(id shared.FinishId) bool {
			return slices.ContainsFunc(finishes, func(f Finish) bool { return f.Id == id })
		}
		for _, id := range c.offered {
			if !offers(id) {
				t.Errorf("%s with %v: %s is missing", c.material, c.selected, id)
			}
		}
		for _, id := range c.refused {
			if offers(id) {
				t.Errorf("%s with %v: %s is offered", c.material, c.selected, id)
			}
		}
	}
}

func TestMaterialInUseCannotBeDeleted(t *testing.T) {
	_, err := seeded(t).DeleteMaterial(t.Context(), "mat-coated-matte-200gsm")
	want := "Cannot delete Material 'mat-coated-matte-200gsm': still referenced by cat-brochures, cat-free, " +
		"cat-calendars, cat-booklets, cat-flyers"
	if err == nil || err.Error() != want {
		t.Errorf("got %v", err)
	}
}

// The recorded results cover every geometry and weight the Scala engine computed, including decimal scales.
func TestRecordedConfigurationsAreReproduced(t *testing.T) {
	service := seeded(t)
	reproduced := 0
	for _, sample := range testkit.Samples(t, "catalog/ConfigurationResult.json") {
		var want ConfigurationResult
		if err := json.Unmarshal(sample, &want); err != nil {
			t.Fatal(err)
		}
		product := want.Product
		if product.CatalogVersion != seedCatalog(t).Version || product.RulesetVersion != seedRuleset(t).Version {
			continue // generated, or recorded after an admin edit
		}
		cmd := ConfigureProductCmd{ConfigurationId: product.Id, CategoryId: product.CategoryId, Specs: product.Specs}
		for _, c := range product.Components {
			sel := ComponentSelection{Key: c.Key, MaterialId: c.Material.Id}
			if c.Print != nil {
				sel.PrintingMethodId, sel.InkConfiguration = &c.Print.PrintingMethod.Id, &c.Print.Ink
			}
			for _, f := range c.Finishes {
				sel.Finishes = append(sel.Finishes, FinishSelection{f.Finish.Id, f.AppliedSide, f.Params})
			}
			cmd.Components = append(cmd.Components, sel)
		}
		got, err := service.Configure(t.Context(), cmd)
		if err != nil {
			t.Errorf("%s: %v", product.Id, err)
			continue
		}
		testkit.EqualJSON(t, string(product.Id), sample, testkit.Encode(t, got))
		reproduced++
	}
	if reproduced == 0 {
		t.Error("no recorded configuration matches the seed")
	}
	t.Logf("%d configurations reproduced", reproduced)
}

func BenchmarkConfigure(b *testing.B) {
	service := seeded(b)
	c, _ := service.GetCatalog(b.Context())
	for _, id := range []shared.CategoryId{"cat-business-cards", "cat-booklets"} {
		cmd := presetCmd(id, c.Categories[id].Presets[0])
		b.Run(string(id), func(b *testing.B) {
			b.ReportAllocs()
			for b.Loop() {
				if _, err := service.Configure(b.Context(), cmd); err != nil {
					b.Fatal(err)
				}
			}
		})
	}
}

func BenchmarkEncodeCatalog(b *testing.B) {
	c := seedCatalog(b)
	b.ReportAllocs()
	for b.Loop() {
		if err := json.MarshalWrite(io.Discard, c); err != nil {
			b.Fatal(err)
		}
	}
}
