package core

import (
	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

// Option filtering asks the rules about a component that is not complete yet, so rules that depend on something still
// unknown are left out.

// componentRules are the blocking rules that can be decided for a single component without specs and, unless printed,
// without a printing method.
func componentRules(ruleset *catalog.CompatibilityRuleset, category shared.CategoryId, printed bool) (rules []*catalog.CompatibilityRule) {
	decidable := func(p catalog.ConfigPredicate) bool {
		return !mentionsSpecs(p) && (printed || !mentionsPrinting(p))
	}
	for i := range ruleset.Rules {
		rule := &ruleset.Rules[i]
		if rule.Severity == catalog.SeverityError && applies(rule, category) && decidable(rule.When) && decidable(rule.MustHold) {
			rules = append(rules, rule)
		}
	}
	return rules
}

func allHold(rules []*catalog.CompatibilityRule, component *catalog.ConfiguredComponent) bool {
	config := configuration{components: []catalog.ConfiguredComponent{*component}}
	for _, rule := range rules {
		if !config.obeys(rule) {
			return false
		}
	}
	return true
}

func finishParameterLimits(ruleset *catalog.CompatibilityRuleset, category shared.CategoryId, component *catalog.ConfiguredComponent) map[catalog.FinishType]shared.Decimal {
	config := configuration{components: []catalog.ConfiguredComponent{*component}}
	limits := map[catalog.FinishType]shared.Decimal{}
	for i := range ruleset.Rules {
		rule := &ruleset.Rules[i]
		if rule.Severity != catalog.SeverityError || !applies(rule, category) || mentionsSpecs(rule.When) ||
			(component.Print == nil && mentionsPrinting(rule.When)) {
			continue
		}
		caps := configCaps(rule.MustHold, component)
		if len(caps) == 0 || !config.holds(assumeFinishes(rule.When)) {
			continue
		}
		for _, c := range caps {
			if limit, ok := limits[c.FinishType]; !ok || c.MaxValue.Less(limit) {
				limits[c.FinishType] = c.MaxValue
			}
		}
	}
	return limits
}

// configCaps finds the parameter limits a predicate puts on the component.
func configCaps(predicate catalog.ConfigPredicate, c *catalog.ConfiguredComponent) []catalog.FinishParamMax {
	switch p := predicate.V.(type) {
	case catalog.ForAllComponents:
		return componentCaps(p.Predicate, c)
	case catalog.ExistsComponent:
		return componentCaps(p.Predicate, c)
	case catalog.ForComponent:
		if p.Key == c.Key {
			return componentCaps(p.Predicate, c)
		}
	case catalog.ConfigAnd:
		return append(configCaps(p.Left, c), configCaps(p.Right, c)...)
	}
	return nil
}

func componentCaps(predicate catalog.ComponentPredicate, c *catalog.ConfiguredComponent) []catalog.FinishParamMax {
	switch p := predicate.V.(type) {
	case catalog.FinishParamMax:
		return []catalog.FinishParamMax{p}
	case catalog.ComponentAnd:
		return append(componentCaps(p.Left, c), componentCaps(p.Right, c)...)
	case catalog.ComponentOr:
		// "not guard, or limit" is an implication: the limit counts when the guard holds.
		guard, guarded := p.Left.V.(catalog.ComponentNot)
		limit := p.Right
		if !guarded {
			guard, guarded = p.Right.V.(catalog.ComponentNot)
			limit = p.Left
		}
		if guarded && componentHolds(assumeComponentFinishes(guard.Inner), c) {
			return componentCaps(limit, c)
		}
	}
	return nil
}

// assumeFinishes replaces the conditions "has this finish" by true, so that a limit is known before its finish is
// selected.
func assumeFinishes(predicate catalog.ConfigPredicate) catalog.ConfigPredicate {
	switch p := predicate.V.(type) {
	case catalog.ForAllComponents:
		p.Predicate = assumeComponentFinishes(p.Predicate)
		return catalog.ConfigPredicate{V: p}
	case catalog.ExistsComponent:
		p.Predicate = assumeComponentFinishes(p.Predicate)
		return catalog.ConfigPredicate{V: p}
	case catalog.ForComponent:
		p.Predicate = assumeComponentFinishes(p.Predicate)
		return catalog.ConfigPredicate{V: p}
	case catalog.ConfigAnd:
		return catalog.ConfigPredicate{V: catalog.ConfigAnd{Left: assumeFinishes(p.Left), Right: assumeFinishes(p.Right)}}
	default:
		return predicate
	}
}

func assumeComponentFinishes(predicate catalog.ComponentPredicate) catalog.ComponentPredicate {
	switch p := predicate.V.(type) {
	case catalog.HasFinish, catalog.HasFinishType:
		return catalog.ComponentPredicate{V: catalog.AnyComponent{}}
	case catalog.ComponentAnd:
		return catalog.ComponentPredicate{V: catalog.ComponentAnd{
			Left: assumeComponentFinishes(p.Left), Right: assumeComponentFinishes(p.Right),
		}}
	default:
		return predicate
	}
}

func mentionsSpecs(predicate catalog.ConfigPredicate) bool {
	switch p := predicate.V.(type) {
	case catalog.DimensionCheck, catalog.QuantityCheck, catalog.BindingCheck, catalog.FoldCheck:
		return true
	case catalog.ConfigAnd:
		return mentionsSpecs(p.Left) || mentionsSpecs(p.Right)
	case catalog.ConfigOr:
		return mentionsSpecs(p.Left) || mentionsSpecs(p.Right)
	case catalog.ConfigNot:
		return mentionsSpecs(p.Inner)
	default:
		return false
	}
}

func mentionsPrinting(predicate catalog.ConfigPredicate) bool {
	switch p := predicate.V.(type) {
	case catalog.ForAllComponents:
		return componentMentionsPrinting(p.Predicate)
	case catalog.ExistsComponent:
		return componentMentionsPrinting(p.Predicate)
	case catalog.ForComponent:
		return componentMentionsPrinting(p.Predicate)
	case catalog.ConfigAnd:
		return mentionsPrinting(p.Left) || mentionsPrinting(p.Right)
	case catalog.ConfigOr:
		return mentionsPrinting(p.Left) || mentionsPrinting(p.Right)
	case catalog.ConfigNot:
		return mentionsPrinting(p.Inner)
	default:
		return false
	}
}

func componentMentionsPrinting(predicate catalog.ComponentPredicate) bool {
	switch p := predicate.V.(type) {
	case catalog.HasPrintingProcess, catalog.HasPrintingMethod, catalog.AllowedProcessInks, catalog.HasSpecialInk,
		catalog.MaxColorsPerSide, catalog.IsSingleSided:
		return true
	case catalog.ComponentAnd:
		return componentMentionsPrinting(p.Left) || componentMentionsPrinting(p.Right)
	case catalog.ComponentOr:
		return componentMentionsPrinting(p.Left) || componentMentionsPrinting(p.Right)
	case catalog.ComponentNot:
		return componentMentionsPrinting(p.Inner)
	default:
		return false
	}
}
