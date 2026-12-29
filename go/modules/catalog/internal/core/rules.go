package core

import (
	"fmt"
	"slices"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

// configuration is what rules are evaluated against. Configure passes a complete one; option filtering passes a single
// partial component without specs, and only rules that do not mention the specs.
type configuration struct {
	components []catalog.ConfiguredComponent
	specs      *catalog.ProductSpecs
}

// applies reports whether an enabled rule covers the category.
func applies(rule *catalog.CompatibilityRule, category shared.CategoryId) bool {
	if !rule.Enabled {
		return false
	}
	scope, limited := rule.Scope.V.(catalog.ScopeCategory)
	return !limited || scope.CategoryId == category
}

func (c configuration) obeys(rule *catalog.CompatibilityRule) bool {
	return !c.holds(rule.When) || c.holds(rule.MustHold)
}

func (c configuration) holds(predicate catalog.ConfigPredicate) bool {
	switch p := predicate.V.(type) {
	case catalog.Always:
		return true
	case catalog.ForAllComponents:
		for i := range c.components {
			if !componentHolds(p.Predicate, &c.components[i]) {
				return false
			}
		}
		return true
	case catalog.ExistsComponent:
		for i := range c.components {
			if componentHolds(p.Predicate, &c.components[i]) {
				return true
			}
		}
		return false
	case catalog.ForComponent:
		for i := range c.components {
			if c.components[i].Key == p.Key {
				return componentHolds(p.Predicate, &c.components[i])
			}
		}
		return false
	case catalog.DimensionCheck:
		return dimensionHolds(p.Predicate, c.specs.Dimensions.V.FinishedBoundingBox())
	case catalog.QuantityCheck:
		return quantityHolds(p.Predicate, int(c.specs.Quantity))
	case catalog.BindingCheck:
		return bindingHolds(p.Predicate, c.specs.Binding)
	case catalog.FoldCheck:
		return foldHolds(p.Predicate, c.specs.Dimensions)
	case catalog.ConfigAnd:
		return c.holds(p.Left) && c.holds(p.Right)
	case catalog.ConfigOr:
		return c.holds(p.Left) || c.holds(p.Right)
	case catalog.ConfigNot:
		return !c.holds(p.Inner)
	default:
		panic(fmt.Sprintf("unknown configuration predicate %T", p))
	}
}

func componentHolds(predicate catalog.ComponentPredicate, c *catalog.ConfiguredComponent) bool {
	switch p := predicate.V.(type) {
	case catalog.AnyComponent:
		return true
	case catalog.KeyIs:
		return c.Key == p.Key
	case catalog.MaterialIs:
		return c.Material.Id == p.MaterialId
	case catalog.MaterialFamilyIs:
		return c.Material.Family == p.Family
	case catalog.SurfaceCoatingIs:
		return c.Material.SurfaceCoating == p.Coating
	case catalog.HasMaterialProperty:
		return slices.Contains(c.Material.Properties, p.Property)
	case catalog.MinGrammage:
		gsm, ok := c.Material.Weight.V.GrammageGsm()
		return ok && int(gsm) >= p.MinGsm
	case catalog.MaxGrammage:
		gsm, ok := c.Material.Weight.V.GrammageGsm()
		return ok && int(gsm) <= p.MaxGsm
	case catalog.HasFinish:
		return hasFinish(c, func(f *catalog.SelectedFinish) bool { return f.Finish.Id == p.FinishId })
	case catalog.HasFinishType:
		return hasFinish(c, func(f *catalog.SelectedFinish) bool { return f.Finish.FinishType == p.FinishType })
	case catalog.FinishCategoryCountAtMost:
		count := 0
		for i := range c.Finishes {
			if c.Finishes[i].Finish.FinishType.Category() == p.Category {
				count++
			}
		}
		return count <= p.MaxCount
	case catalog.FinishParamMax:
		return !hasFinish(c, func(f *catalog.SelectedFinish) bool { return exceeds(f, p) })
	case catalog.HasPrintingProcess:
		return c.Print != nil && c.Print.PrintingMethod.ProcessType == p.ProcessType
	case catalog.HasPrintingMethod:
		return c.Print != nil && c.Print.PrintingMethod.Id == p.MethodId
	case catalog.AllowedProcessInks:
		return c.Print == nil || (inkAllowed(c.Print.Ink.Front.Process, p.Inks) && inkAllowed(c.Print.Ink.Back.Process, p.Inks))
	case catalog.HasSpecialInk:
		return c.Print != nil && (slices.Contains(c.Print.Ink.Front.SpecialInks, p.Ink) ||
			slices.Contains(c.Print.Ink.Back.SpecialInks, p.Ink))
	case catalog.MaxColorsPerSide:
		return c.Print == nil || c.Print.Ink.MaxChannelsPerSide() <= p.Max
	case catalog.IsSingleSided:
		return c.Print == nil || c.Print.Ink.IsSingleSided()
	case catalog.IsPrintable:
		return c.Print != nil
	case catalog.ComponentAnd:
		return componentHolds(p.Left, c) && componentHolds(p.Right, c)
	case catalog.ComponentOr:
		return componentHolds(p.Left, c) || componentHolds(p.Right, c)
	case catalog.ComponentNot:
		return !componentHolds(p.Inner, c)
	default:
		panic(fmt.Sprintf("unknown component predicate %T", p))
	}
}

func hasFinish(c *catalog.ConfiguredComponent, matches func(*catalog.SelectedFinish) bool) bool {
	for i := range c.Finishes {
		if matches(&c.Finishes[i]) {
			return true
		}
	}
	return false
}

func exceeds(f *catalog.SelectedFinish, limit catalog.FinishParamMax) bool {
	if f.Finish.FinishType != limit.FinishType || f.Params == nil {
		return false
	}
	metric, ok := f.Params.V.NumericMetric()
	return ok && metric.Greater(limit.MaxValue)
}

func inkAllowed(ink catalog.ProcessInk, allowed []catalog.ProcessInk) bool {
	return ink.V == catalog.InkNone{} || slices.Contains(allowed, ink)
}

func dimensionHolds(predicate catalog.DimensionPredicate, box shared.Dimension2D) bool {
	switch p := predicate.V.(type) {
	case catalog.MinSize:
		return box.Width.Cmp(p.MinWidth) >= 0 && box.Height.Cmp(p.MinHeight) >= 0
	case catalog.MaxSize:
		return box.Width.Cmp(p.MaxWidth) <= 0 && box.Height.Cmp(p.MaxHeight) <= 0
	case catalog.IsSquare:
		return box.IsSquare()
	case catalog.AllowedExactSizes:
		return slices.ContainsFunc(p.Sizes, box.Equal) || slices.ContainsFunc(p.Sizes, box.Rotated().Equal)
	default:
		panic(fmt.Sprintf("unknown dimension predicate %T", p))
	}
}

func quantityHolds(predicate catalog.QuantityPredicate, quantity int) bool {
	switch p := predicate.V.(type) {
	case catalog.MinQuantity:
		return quantity >= p.Min
	case catalog.MaxQuantity:
		return quantity <= p.Max
	default:
		panic(fmt.Sprintf("unknown quantity predicate %T", p))
	}
}

func bindingHolds(predicate catalog.BindingPredicate, binding *catalog.BindingSpec) bool {
	if binding == nil {
		_, required := predicate.V.(catalog.MethodIn)
		return !required
	}
	switch p := predicate.V.(type) {
	case catalog.AllowedMethods:
		return slices.Contains(p.Methods, binding.Method)
	case catalog.MethodIn:
		return slices.Contains(p.Methods, binding.Method)
	case catalog.MinPages:
		return binding.TotalPages >= p.Min
	case catalog.MaxPages:
		return binding.TotalPages <= p.Max
	case catalog.PagesDivisibleBy:
		return p.Divisor > 0 && binding.TotalPages%p.Divisor == 0
	default:
		panic(fmt.Sprintf("unknown binding predicate %T", p))
	}
}

func foldHolds(predicate catalog.FoldPredicate, dimensions catalog.ProductDimensions) bool {
	fold, folded := catalog.FoldOf(dimensions)
	switch p := predicate.V.(type) {
	case catalog.AllowedFolds:
		return !folded || slices.Contains(p.Folds, fold)
	case catalog.FoldIs:
		return folded && fold == p.Fold
	default:
		panic(fmt.Sprintf("unknown fold predicate %T", p))
	}
}
