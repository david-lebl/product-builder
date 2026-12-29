package core

import (
	"slices"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

// configurator resolves one command against the catalog and collects every problem on the way.
type configurator struct {
	catalog  *catalog.ProductCatalog
	category *catalog.ProductCategory
	specs    *catalog.ProductSpecs
	problems wire.NonEmpty[wire.Sum[catalog.Error]]
}

func (c *configurator) fail(e catalog.Error) { c.problems = append(c.problems, wire.Of(e)) }

func (c *configurator) err() error {
	switch len(c.problems) {
	case 0:
		return nil
	case 1:
		return c.problems[0].V
	default:
		return catalog.ConfigurationValidationFailed{Errors: c.problems}
	}
}

func configure(cmd catalog.ConfigureProductCmd, current *catalog.ProductCatalog, rules *catalog.CompatibilityRuleset) (*catalog.ConfigurationResult, error) {
	category, ok := current.Categories[cmd.CategoryId]
	if !ok {
		return nil, catalog.CategoryNotFound{CategoryId: cmd.CategoryId}
	}
	if !category.Enabled {
		return nil, catalog.CategoryDisabled{CategoryId: cmd.CategoryId}
	}
	c := &configurator{catalog: current, category: &category, specs: &cmd.Specs}
	c.checkKeys(cmd.Components)
	c.checkSpecs()
	components := make([]catalog.ConfiguredComponent, len(cmd.Components))
	for i := range cmd.Components {
		c.resolve(&components[i], &cmd.Components[i])
	}
	if err := c.err(); err != nil {
		return nil, err
	}
	// The rules need resolved components, so their violations are only reported once everything else is right.
	warnings := c.checkRules(rules, components)
	if err := c.err(); err != nil {
		return nil, err
	}
	return &catalog.ConfigurationResult{
		Product: catalog.ConfiguredProduct{
			Id:             cmd.ConfigurationId,
			CatalogVersion: current.Version,
			RulesetVersion: rules.Version,
			CategoryId:     category.Id,
			CategoryName:   category.Name,
			Components:     components,
			Specs:          cmd.Specs,
			Weight:         weigh(components, cmd.Specs.Quantity),
		},
		Warnings: warnings,
	}, nil
}

func (c *configurator) checkKeys(selections []catalog.ComponentSelection) {
	count := func(key shared.ComponentKey) (n int) {
		for i := range selections {
			if selections[i].Key == key {
				n++
			}
		}
		return n
	}
	var keys []shared.ComponentKey
	for i := range selections {
		if key := selections[i].Key; !slices.Contains(keys, key) {
			keys = append(keys, key)
		}
	}
	if len(keys) < len(selections) {
		for _, key := range shared.HashOrder(slices.Clone(keys)) {
			if count(key) > 1 {
				c.fail(catalog.DuplicateComponent{Key: key})
			}
		}
	}
	for i := range c.category.Components {
		if t := &c.category.Components[i]; t.Required && !slices.Contains(keys, t.Key) {
			c.fail(catalog.MissingRequiredComponent{CategoryId: c.category.Id, Key: t.Key})
		}
	}
	for _, key := range keys {
		if c.category.TemplateFor(key) == nil {
			c.fail(catalog.UnexpectedComponent{CategoryId: c.category.Id, Key: key})
		}
	}
}

func (c *configurator) checkSpecs() {
	missing := func(spec string) {
		c.fail(catalog.MissingRequiredSpecification{CategoryId: c.category.Id, SpecName: spec})
	}
	required := c.category.SpecRequirements
	if _, folded := catalog.FoldOf(c.specs.Dimensions); required.RequiresFoldedDimensions && !folded {
		missing("Folded2D dimensions")
	}
	if required.RequiresBinding && c.specs.Binding == nil {
		missing("BindingSpec")
	}
	if required.RequiresOrientation && c.specs.Orientation == nil {
		missing("Orientation")
	}
}

// resolve fills out. An unknown key is reported a second time after checkKeys: the platform's error lists it twice.
func (c *configurator) resolve(out *catalog.ConfiguredComponent, sel *catalog.ComponentSelection) {
	template := c.category.TemplateFor(sel.Key)
	if template == nil {
		c.fail(catalog.UnexpectedComponent{CategoryId: c.category.Id, Key: sel.Key})
		return
	}
	before := len(c.problems)
	out.Key = sel.Key
	out.Material = c.resolveMaterial(template, sel.MaterialId)
	out.Print = c.resolvePrint(template, sel)
	out.Finishes = c.resolveFinishes(template, sel.Finishes)
	if len(c.problems) > before {
		return
	}
	geometry, err := resolveGeometry(sel.Key, &out.Material, template.Printable, c.specs)
	if err != nil {
		c.fail(err)
	}
	out.Geometry = geometry
}

func (c *configurator) resolveMaterial(template *catalog.ComponentTemplate, id shared.MaterialId) catalog.Material {
	material, ok := c.catalog.Materials[id]
	switch {
	case !ok:
		c.fail(catalog.MaterialNotFound{MaterialId: id})
	case !material.Enabled:
		c.fail(catalog.MaterialDisabled{MaterialId: id})
	case !slices.Contains(template.AllowedMaterialIds, id):
		c.fail(catalog.MaterialNotAllowed{CategoryId: c.category.Id, Key: template.Key, MaterialId: id})
	}
	return material
}

func (c *configurator) resolvePrint(template *catalog.ComponentTemplate, sel *catalog.ComponentSelection) *catalog.PrintSpec {
	key := template.Key
	if !template.Printable {
		if sel.PrintingMethodId != nil || sel.InkConfiguration != nil {
			c.fail(catalog.UnexpectedPrintSpec{Key: key})
		}
		return nil
	}
	if sel.PrintingMethodId == nil || sel.InkConfiguration == nil {
		c.fail(catalog.MissingPrintSpec{Key: key})
		return nil
	}
	id, ink := *sel.PrintingMethodId, *sel.InkConfiguration
	method, ok := c.catalog.PrintingMethods[id]
	if !ok {
		c.fail(catalog.PrintingMethodNotFound{MethodId: id})
		return nil
	}
	if !method.Enabled {
		c.fail(catalog.PrintingMethodDisabled{MethodId: id})
		return nil
	}
	allowed := template.AllowedPrintingMethodIds
	if allowed == nil {
		allowed = c.category.AllowedPrintingMethodIds
	}
	if len(allowed) > 0 && !slices.Contains(allowed, id) {
		c.fail(catalog.PrintingMethodNotAllowed{CategoryId: c.category.Id, Key: key, MethodId: id})
	}
	if limit, channels := method.MaxColorsPerSide, ink.MaxChannelsPerSide(); limit != nil && channels > *limit {
		c.fail(catalog.InkExceedsMethodColorLimit{MethodId: id, Key: key, Actual: channels, MaxAllowed: *limit})
	}
	if ink.IsDoubleSided() && !method.SupportsDoubleSided {
		c.fail(catalog.DoubleSidedNotSupported{MethodId: id, Key: key})
	}
	for _, special := range ink.AllSpecialInks() {
		if !slices.Contains(method.SupportedSpecialInks, special) {
			c.fail(catalog.UnsupportedSpecialInk{MethodId: id, Key: key, Ink: special})
		}
	}
	return &catalog.PrintSpec{PrintingMethod: method, Ink: ink}
}

func (c *configurator) resolveFinishes(template *catalog.ComponentTemplate, selections []catalog.FinishSelection) []catalog.SelectedFinish {
	if len(selections) == 0 {
		return nil
	}
	finishes := make([]catalog.SelectedFinish, 0, len(selections))
	for _, sel := range selections {
		finish, ok := c.catalog.Finishes[sel.FinishId]
		if !ok {
			c.fail(catalog.FinishNotFound{FinishId: sel.FinishId})
			continue
		}
		if !finish.Enabled {
			c.fail(catalog.FinishDisabled{FinishId: finish.Id})
			continue
		}
		if !slices.Contains(template.AllowedFinishIds, finish.Id) {
			c.fail(catalog.FinishNotAllowed{CategoryId: c.category.Id, Key: template.Key, FinishId: finish.Id})
		}
		side, problem := resolveSide(finish.SidePolicy, sel.RequestedSide)
		if problem != "" {
			c.fail(catalog.InvalidFinishSide{FinishId: finish.Id, Detail: problem})
		}
		for _, problem := range checkParams(finish.ParamSchema, sel.Params) {
			c.fail(catalog.InvalidFinishParameters{FinishId: finish.Id, Detail: problem})
		}
		finishes = append(finishes, catalog.SelectedFinish{Finish: finish, AppliedSide: side, Params: sel.Params})
	}
	return finishes
}

func (c *configurator) checkRules(rules *catalog.CompatibilityRuleset, components []catalog.ConfiguredComponent) (warnings []catalog.ConfigurationWarning) {
	config := configuration{components, c.specs}
	for i := range rules.Rules {
		rule := &rules.Rules[i]
		if !applies(rule, c.category.Id) || config.obeys(rule) {
			continue
		}
		if rule.Severity == catalog.SeverityError {
			c.fail(catalog.RuleViolation{RuleId: rule.Id, Reason: rule.Reason})
		} else {
			warnings = append(warnings, catalog.ConfigurationWarning{RuleId: rule.Id, Reason: rule.Reason})
		}
	}
	return warnings
}
