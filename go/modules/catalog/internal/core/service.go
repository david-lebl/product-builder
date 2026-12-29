package core

import (
	"context"
	"slices"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

type service struct{ repo Repository }

func NewService(repo Repository) catalog.Service { return &service{repo} }

func (s *service) GetCatalog(ctx context.Context) (*catalog.ProductCatalog, error) {
	return s.repo.LoadCatalog(ctx)
}

func (s *service) GetRuleset(ctx context.Context) (*catalog.CompatibilityRuleset, error) {
	return s.repo.LoadRuleset(ctx)
}

func (s *service) GetCategory(ctx context.Context, id shared.CategoryId) (catalog.ProductCategory, error) {
	c, err := s.repo.LoadCatalog(ctx)
	if err != nil {
		return catalog.ProductCategory{}, err
	}
	return find(c.Categories, id, catalog.CategoryNotFound{CategoryId: id})
}

func (s *service) GetMaterial(ctx context.Context, id shared.MaterialId) (catalog.Material, error) {
	c, err := s.repo.LoadCatalog(ctx)
	if err != nil {
		return catalog.Material{}, err
	}
	return find(c.Materials, id, catalog.MaterialNotFound{MaterialId: id})
}

func (s *service) GetFinish(ctx context.Context, id shared.FinishId) (catalog.Finish, error) {
	c, err := s.repo.LoadCatalog(ctx)
	if err != nil {
		return catalog.Finish{}, err
	}
	return find(c.Finishes, id, catalog.FinishNotFound{FinishId: id})
}

func (s *service) GetPrintingMethod(ctx context.Context, id shared.PrintingMethodId) (catalog.PrintingMethod, error) {
	c, err := s.repo.LoadCatalog(ctx)
	if err != nil {
		return catalog.PrintingMethod{}, err
	}
	return find(c.PrintingMethods, id, catalog.PrintingMethodNotFound{MethodId: id})
}

func find[K comparable, V any](m map[K]V, id K, notFound catalog.Error) (V, error) {
	v, ok := m[id]
	if !ok {
		return v, notFound
	}
	return v, nil
}

func (s *service) Configure(ctx context.Context, cmd catalog.ConfigureProductCmd) (*catalog.ConfigurationResult, error) {
	c, err := s.repo.LoadCatalog(ctx)
	if err != nil {
		return nil, err
	}
	rules, err := s.repo.LoadRuleset(ctx)
	if err != nil {
		return nil, err
	}
	return configure(cmd, c, rules)
}

func (s *service) CompatibleFinishes(ctx context.Context, category shared.CategoryId, component shared.ComponentKey,
	material shared.MaterialId, method *shared.PrintingMethodId, selected []shared.FinishId,
) ([]catalog.Finish, error) {
	c, err := s.repo.LoadCatalog(ctx)
	if err != nil {
		return nil, err
	}
	partial, template, err := partialComponent(c, category, component, material, method)
	if err != nil {
		return nil, err
	}
	ruleset, err := s.repo.LoadRuleset(ctx)
	if err != nil {
		return nil, err
	}
	rules := componentRules(ruleset, category, method != nil)

	var existing []catalog.SelectedFinish
	for i, id := range selected {
		if f, ok := c.Finishes[id]; ok && !slices.Contains(selected[:i], id) {
			existing = append(existing, catalog.SelectedFinish{Finish: f})
		}
	}
	var compatible []catalog.Finish
	for _, id := range template.AllowedFinishIds {
		f, ok := c.Finishes[id]
		if !ok || !f.Enabled {
			continue
		}
		partial.Finishes = append(existing, catalog.SelectedFinish{Finish: f})
		if slices.Contains(selected, id) || allHold(rules, partial) {
			compatible = append(compatible, f)
		}
	}
	return compatible, nil
}

func (s *service) FinishParameterLimits(ctx context.Context, category shared.CategoryId, component shared.ComponentKey,
	material shared.MaterialId, method *shared.PrintingMethodId,
) (map[catalog.FinishType]shared.Decimal, error) {
	c, err := s.repo.LoadCatalog(ctx)
	if err != nil {
		return nil, err
	}
	partial, _, err := partialComponent(c, category, component, material, method)
	if err != nil {
		return nil, err
	}
	ruleset, err := s.repo.LoadRuleset(ctx)
	if err != nil {
		return nil, err
	}
	return finishParameterLimits(ruleset, category, partial), nil
}

// partialComponent is a component before its finishes and the product's specs are known. No rule about a component looks
// at its geometry, which stays empty; the ink is assumed to be 4/0.
func partialComponent(c *catalog.ProductCatalog, categoryId shared.CategoryId, key shared.ComponentKey,
	materialId shared.MaterialId, methodId *shared.PrintingMethodId,
) (*catalog.ConfiguredComponent, *catalog.ComponentTemplate, error) {
	category, ok := c.Categories[categoryId]
	if !ok {
		return nil, nil, catalog.CategoryNotFound{CategoryId: categoryId}
	}
	template := category.TemplateFor(key)
	if template == nil {
		return nil, nil, catalog.UnexpectedComponent{CategoryId: categoryId, Key: key}
	}
	material, ok := c.Materials[materialId]
	if !ok {
		return nil, nil, catalog.MaterialNotFound{MaterialId: materialId}
	}
	partial := &catalog.ConfiguredComponent{Key: key, Material: material}
	if methodId != nil {
		method, ok := c.PrintingMethods[*methodId]
		if !ok {
			return nil, nil, catalog.PrintingMethodNotFound{MethodId: *methodId}
		}
		partial.Print = &catalog.PrintSpec{PrintingMethod: method, Ink: catalog.Cmyk4_0}
	}
	return partial, template, nil
}
