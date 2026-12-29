package core

import (
	"testing"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

func inks(processes ...catalog.ProcessInkCase) (out []catalog.ProcessInk) {
	for _, p := range processes {
		out = append(out, catalog.ProcessInk{V: p})
	}
	return out
}

func finished(id shared.FinishId, kind catalog.FinishType, params catalog.FinishParamsCase) catalog.SelectedFinish {
	f := catalog.SelectedFinish{Finish: catalog.Finish{Id: id, FinishType: kind}}
	if params != nil {
		f.Params = &catalog.FinishParams{V: params}
	}
	return f
}

// flyer is 170 g paper printed 4+W/1; stand is unprinted hardware without a grammage.
func flyerAndStand() (flyer, stand catalog.ConfiguredComponent) {
	flyer = catalog.ConfiguredComponent{
		Key: shared.ComponentMain,
		Material: catalog.Material{
			Id: "paper", Family: catalog.FamilyPaper, SurfaceCoating: catalog.CoatingCoatedSilk,
			Weight:     catalog.MaterialWeight{V: catalog.Grammage{Weight: 170}},
			Properties: []catalog.MaterialProperty{catalog.PropertyWritable},
		},
		Print: &catalog.PrintSpec{
			PrintingMethod: catalog.PrintingMethod{Id: "digital", ProcessType: catalog.ProcessDigital},
			Ink:            catalog.InkConfiguration{Front: catalog.CmykWhiteSide, Back: catalog.GrayscaleSide},
		},
		Finishes: []catalog.SelectedFinish{
			finished("matte", catalog.FinishLamination, nil),
			finished("creases", catalog.FinishScoring, catalog.Scoring{CreaseCount: 2}),
			finished("foil", catalog.FinishFoilStamping, catalog.FoilStamping{Color: catalog.FoilGold}),
		},
	}
	stand = catalog.ConfiguredComponent{Key: shared.ComponentStand, Material: catalog.Material{
		Id: "alu", Family: catalog.FamilyHardware, SurfaceCoating: catalog.CoatingMetallic,
		Weight: catalog.MaterialWeight{V: catalog.UnitWeight{Grams: shared.UncheckedGrams(shared.Dec(2000))}},
	}}
	return flyer, stand
}

func TestComponentPredicates(t *testing.T) {
	flyer, stand := flyerAndStand()
	reversed, singleSided := flyer, flyer
	reversed.Print = &catalog.PrintSpec{Ink: catalog.InkConfiguration{Front: catalog.GrayscaleSide, Back: catalog.CmykWhiteSide}}
	singleSided.Print = &catalog.PrintSpec{Ink: catalog.Cmyk4_0}

	yes := catalog.ComponentPredicate{V: catalog.AnyComponent{}}
	no := catalog.ComponentPredicate{V: catalog.ComponentNot{Inner: yes}}
	upTo := func(kind catalog.FinishType, limit string) catalog.FinishParamMax {
		return catalog.FinishParamMax{FinishType: kind, MaxValue: shared.MustDec(limit)}
	}
	for _, c := range []struct {
		predicate catalog.ComponentPredicateCase
		component catalog.ConfiguredComponent
		want      bool
	}{
		{catalog.AnyComponent{}, stand, true},
		{catalog.KeyIs{Key: shared.ComponentMain}, flyer, true},
		{catalog.KeyIs{Key: shared.ComponentMain}, stand, false},
		{catalog.MaterialIs{MaterialId: "paper"}, flyer, true},
		{catalog.MaterialIs{MaterialId: "paper"}, stand, false},
		{catalog.MaterialFamilyIs{Family: catalog.FamilyPaper}, flyer, true},
		{catalog.MaterialFamilyIs{Family: catalog.FamilyPaper}, stand, false},
		{catalog.SurfaceCoatingIs{Coating: catalog.CoatingCoatedSilk}, flyer, true},
		{catalog.SurfaceCoatingIs{Coating: catalog.CoatingCoatedSilk}, stand, false},
		{catalog.HasMaterialProperty{Property: catalog.PropertyWritable}, flyer, true},
		{catalog.HasMaterialProperty{Property: catalog.PropertyWritable}, stand, false},
		{catalog.MinGrammage{MinGsm: 170}, flyer, true},
		{catalog.MinGrammage{MinGsm: 171}, flyer, false},
		{catalog.MinGrammage{MinGsm: 0}, stand, false},
		{catalog.MaxGrammage{MaxGsm: 170}, flyer, true},
		{catalog.MaxGrammage{MaxGsm: 169}, flyer, false},
		{catalog.MaxGrammage{MaxGsm: 170}, stand, false},

		{catalog.HasFinish{FinishId: "creases"}, flyer, true},
		{catalog.HasFinish{FinishId: "gloss"}, flyer, false},
		{catalog.HasFinishType{FinishType: catalog.FinishScoring}, flyer, true},
		{catalog.HasFinishType{FinishType: catalog.FinishVarnish}, flyer, false},
		{catalog.FinishCategoryCountAtMost{Category: catalog.FinishCategorySurface, MaxCount: 1}, flyer, true},
		{catalog.FinishCategoryCountAtMost{Category: catalog.FinishCategorySurface, MaxCount: 0}, flyer, false},
		{catalog.FinishCategoryCountAtMost{Category: catalog.FinishCategoryPackaging, MaxCount: 0}, flyer, true},
		{upTo(catalog.FinishScoring, "2"), flyer, true},
		{upTo(catalog.FinishScoring, "1.9"), flyer, false},
		{upTo(catalog.FinishPerforation, "0"), flyer, true},  // not selected
		{upTo(catalog.FinishLamination, "0"), flyer, true},   // no parameters
		{upTo(catalog.FinishFoilStamping, "0"), flyer, true}, // parameters without a number

		{catalog.HasPrintingProcess{ProcessType: catalog.ProcessDigital}, flyer, true},
		{catalog.HasPrintingProcess{ProcessType: catalog.ProcessOffset}, flyer, false},
		{catalog.HasPrintingProcess{ProcessType: catalog.ProcessDigital}, stand, false},
		{catalog.HasPrintingMethod{MethodId: "digital"}, flyer, true},
		{catalog.HasPrintingMethod{MethodId: "offset"}, flyer, false},
		{catalog.HasPrintingMethod{MethodId: "digital"}, stand, false},
		{catalog.AllowedProcessInks{Inks: inks(catalog.InkCMYK{}, catalog.InkGrayscale{})}, flyer, true},
		{catalog.AllowedProcessInks{Inks: inks(catalog.InkCMYK{})}, flyer, false},
		{catalog.AllowedProcessInks{Inks: inks(catalog.InkGrayscale{})}, flyer, false},
		{catalog.AllowedProcessInks{Inks: inks(catalog.InkCMYK{})}, singleSided, true}, // a blank side is always allowed
		{catalog.AllowedProcessInks{}, stand, true},
		{catalog.HasSpecialInk{Ink: catalog.SpecialWhite}, flyer, true},
		{catalog.HasSpecialInk{Ink: catalog.SpecialWhite}, reversed, true},
		{catalog.HasSpecialInk{Ink: catalog.SpecialMetallicGold}, flyer, false},
		{catalog.HasSpecialInk{Ink: catalog.SpecialWhite}, stand, false},
		{catalog.MaxColorsPerSide{Max: 5}, flyer, true},
		{catalog.MaxColorsPerSide{Max: 4}, flyer, false},
		{catalog.MaxColorsPerSide{Max: 4}, reversed, false},
		{catalog.MaxColorsPerSide{Max: 0}, stand, true},
		{catalog.IsSingleSided{}, singleSided, true},
		{catalog.IsSingleSided{}, flyer, false},
		{catalog.IsSingleSided{}, stand, true},
		{catalog.IsPrintable{}, flyer, true},
		{catalog.IsPrintable{}, stand, false},

		{catalog.ComponentAnd{Left: yes, Right: yes}, flyer, true},
		{catalog.ComponentAnd{Left: yes, Right: no}, flyer, false},
		{catalog.ComponentAnd{Left: no, Right: yes}, flyer, false},
		{catalog.ComponentOr{Left: yes, Right: no}, flyer, true},
		{catalog.ComponentOr{Left: no, Right: yes}, flyer, true},
		{catalog.ComponentOr{Left: no, Right: no}, flyer, false},
		{catalog.ComponentNot{Inner: no}, flyer, true},
		{catalog.ComponentNot{Inner: yes}, flyer, false},
	} {
		if got := componentHolds(catalog.ComponentPredicate{V: c.predicate}, &c.component); got != c.want {
			t.Errorf("%T%+v on %s: got %v", c.predicate, c.predicate, c.component.Key, got)
		}
	}
}

func TestConfigPredicates(t *testing.T) {
	flyer, stand := flyerAndStand()
	flat := catalog.NewProductSpecs(catalog.Flat2D{Size: shared.Dim(100, 200)}, 50)
	square := catalog.NewProductSpecs(catalog.Circular{Diameter: shared.Mm(100)}, 50)
	folded := catalog.NewProductSpecs(catalog.Folded2D{FinishedSize: shared.SizeDL, FoldType: catalog.FoldTri}, 50)
	bound := flat
	bound.Binding = &catalog.BindingSpec{Method: catalog.SaddleStitch, TotalPages: 64}

	component := func(p catalog.ComponentPredicateCase) catalog.ComponentPredicate {
		return catalog.ComponentPredicate{V: p}
	}
	dimension := func(p catalog.DimensionPredicateCase) catalog.ConfigPredicateCase {
		return catalog.DimensionCheck{Predicate: catalog.DimensionPredicate{V: p}}
	}
	quantity := func(p catalog.QuantityPredicateCase) catalog.ConfigPredicateCase {
		return catalog.QuantityCheck{Predicate: catalog.QuantityPredicate{V: p}}
	}
	binding := func(p catalog.BindingPredicateCase) catalog.ConfigPredicateCase {
		return catalog.BindingCheck{Predicate: catalog.BindingPredicate{V: p}}
	}
	fold := func(p catalog.FoldPredicateCase) catalog.ConfigPredicateCase {
		return catalog.FoldCheck{Predicate: catalog.FoldPredicate{V: p}}
	}
	minSize := func(w, h int64) catalog.ConfigPredicateCase {
		return dimension(catalog.MinSize{MinWidth: shared.Mm(w), MinHeight: shared.Mm(h)})
	}
	maxSize := func(w, h int64) catalog.ConfigPredicateCase {
		return dimension(catalog.MaxSize{MaxWidth: shared.Mm(w), MaxHeight: shared.Mm(h)})
	}
	exactly := func(w, h int64) catalog.ConfigPredicateCase {
		return dimension(catalog.AllowedExactSizes{Sizes: []shared.Dimension2D{shared.SizeA4, shared.Dim(w, h)}})
	}
	stitched, glued := []catalog.BindingMethod{catalog.SaddleStitch}, []catalog.BindingMethod{catalog.PerfectBinding}
	yes := catalog.ConfigPredicate{V: catalog.Always{}}
	no := catalog.ConfigPredicate{V: catalog.ConfigNot{Inner: yes}}

	for _, c := range []struct {
		predicate catalog.ConfigPredicateCase
		specs     catalog.ProductSpecs
		want      bool
	}{
		{catalog.Always{}, flat, true},
		{catalog.ForAllComponents{Predicate: component(catalog.AnyComponent{})}, flat, true},
		{catalog.ForAllComponents{Predicate: component(catalog.IsPrintable{})}, flat, false},
		{catalog.ExistsComponent{Predicate: component(catalog.KeyIs{Key: shared.ComponentStand})}, flat, true},
		{catalog.ExistsComponent{Predicate: component(catalog.KeyIs{Key: shared.ComponentBody})}, flat, false},
		{catalog.ForComponent{Key: shared.ComponentMain, Predicate: component(catalog.IsPrintable{})}, flat, true},
		{catalog.ForComponent{Key: shared.ComponentStand, Predicate: component(catalog.IsPrintable{})}, flat, false},
		{catalog.ForComponent{Key: shared.ComponentBody, Predicate: component(catalog.AnyComponent{})}, flat, false},

		{minSize(100, 200), flat, true},
		{minSize(101, 200), flat, false},
		{minSize(100, 201), flat, false},
		{maxSize(100, 200), flat, true},
		{maxSize(99, 200), flat, false},
		{maxSize(100, 199), flat, false},
		{dimension(catalog.IsSquare{}), square, true},
		{dimension(catalog.IsSquare{}), flat, false},
		{exactly(100, 200), flat, true},
		{exactly(200, 100), flat, true},
		{exactly(100, 201), flat, false},
		{quantity(catalog.MinQuantity{Min: 50}), flat, true},
		{quantity(catalog.MinQuantity{Min: 51}), flat, false},
		{quantity(catalog.MaxQuantity{Max: 50}), flat, true},
		{quantity(catalog.MaxQuantity{Max: 49}), flat, false},

		{binding(catalog.AllowedMethods{Methods: stitched}), bound, true},
		{binding(catalog.AllowedMethods{Methods: glued}), bound, false},
		{binding(catalog.AllowedMethods{Methods: glued}), flat, true},
		{binding(catalog.MethodIn{Methods: stitched}), bound, true},
		{binding(catalog.MethodIn{Methods: glued}), bound, false},
		{binding(catalog.MethodIn{Methods: stitched}), flat, false},
		{binding(catalog.MinPages{Min: 64}), bound, true},
		{binding(catalog.MinPages{Min: 65}), bound, false},
		{binding(catalog.MinPages{Min: 65}), flat, true},
		{binding(catalog.MaxPages{Max: 64}), bound, true},
		{binding(catalog.MaxPages{Max: 63}), bound, false},
		{binding(catalog.MaxPages{Max: 0}), flat, true},
		{binding(catalog.PagesDivisibleBy{Divisor: 4}), bound, true},
		{binding(catalog.PagesDivisibleBy{Divisor: 1}), bound, true},
		{binding(catalog.PagesDivisibleBy{Divisor: 6}), bound, false},
		{binding(catalog.PagesDivisibleBy{Divisor: 0}), bound, false},
		{binding(catalog.PagesDivisibleBy{Divisor: 6}), flat, true},

		{fold(catalog.AllowedFolds{Folds: []catalog.FoldType{catalog.FoldTri}}), folded, true},
		{fold(catalog.AllowedFolds{Folds: []catalog.FoldType{catalog.FoldHalf}}), folded, false},
		{fold(catalog.AllowedFolds{}), flat, true},
		{fold(catalog.FoldIs{Fold: catalog.FoldTri}), folded, true},
		{fold(catalog.FoldIs{Fold: catalog.FoldHalf}), folded, false},
		{fold(catalog.FoldIs{Fold: catalog.FoldTri}), flat, false},
		{fold(catalog.FoldIs{}), flat, false}, // not even for the zero fold of an unfolded product

		{catalog.ConfigAnd{Left: yes, Right: yes}, flat, true},
		{catalog.ConfigAnd{Left: yes, Right: no}, flat, false},
		{catalog.ConfigAnd{Left: no, Right: yes}, flat, false},
		{catalog.ConfigOr{Left: yes, Right: no}, flat, true},
		{catalog.ConfigOr{Left: no, Right: yes}, flat, true},
		{catalog.ConfigOr{Left: no, Right: no}, flat, false},
		{catalog.ConfigNot{Inner: no}, flat, true},
		{catalog.ConfigNot{Inner: yes}, flat, false},
	} {
		config := configuration{[]catalog.ConfiguredComponent{flyer, stand}, &c.specs}
		if got := config.holds(catalog.ConfigPredicate{V: c.predicate}); got != c.want {
			t.Errorf("%T%+v on %+v: got %v", c.predicate, c.predicate, c.specs.Dimensions.V, got)
		}
	}
}

func TestRuleApplicability(t *testing.T) {
	flyers := catalog.ScopeCategory{CategoryId: "flyers"}
	for _, c := range []struct {
		scope    catalog.RuleScopeCase
		enabled  bool
		category shared.CategoryId
		want     bool
	}{
		{catalog.ScopeGlobal{}, true, "flyers", true},
		{catalog.ScopeGlobal{}, false, "flyers", false},
		{flyers, true, "flyers", true},
		{flyers, true, "mugs", false},
		{flyers, false, "flyers", false},
	} {
		rule := &catalog.CompatibilityRule{Scope: catalog.RuleScope{V: c.scope}, Enabled: c.enabled}
		if got := applies(rule, c.category); got != c.want {
			t.Errorf("%+v, enabled %v, on %s: got %v", c.scope, c.enabled, c.category, got)
		}
	}
}
