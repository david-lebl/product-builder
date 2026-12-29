package core

import (
	"context"
	"maps"
	"slices"
	"strconv"
	"strings"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

// editCatalog publishes the next version of the catalog. edit receives a shallow copy: it replaces maps, it does not
// modify them.
func (s *service) editCatalog(ctx context.Context, edit func(next *catalog.ProductCatalog) error) (*catalog.ProductCatalog, error) {
	current, err := s.repo.LoadCatalog(ctx)
	if err != nil {
		return nil, err
	}
	next := *current
	next.Version = bumpVersion(current.Version)
	if err := edit(&next); err != nil {
		return nil, err
	}
	if err := s.repo.SaveCatalog(ctx, &next); err != nil {
		return nil, err
	}
	return &next, nil
}

func (s *service) UpsertCategory(ctx context.Context, category catalog.ProductCategory) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		next.Categories = with(next.Categories, category.Id, category)
		return nil
	})
}

func (s *service) DeleteCategory(ctx context.Context, id shared.CategoryId) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		if _, ok := next.Categories[id]; !ok {
			return catalog.CategoryNotFound{CategoryId: id}
		}
		next.Categories = without(next.Categories, id)
		next.Showcases = without(next.Showcases, id)
		return nil
	})
}

func (s *service) UpsertMaterial(ctx context.Context, material catalog.Material) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		next.Materials = with(next.Materials, material.Id, material)
		return nil
	})
}

func (s *service) DeleteMaterial(ctx context.Context, id shared.MaterialId) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		if _, ok := next.Materials[id]; !ok {
			return catalog.MaterialNotFound{MaterialId: id}
		}
		users := categoriesWith(next, func(t catalog.ComponentTemplate) bool {
			return slices.Contains(t.AllowedMaterialIds, id)
		})
		if len(users) > 0 {
			return catalog.EntityInUse{EntityType: "Material", EntityId: string(id), UsedBy: users}
		}
		next.Materials = without(next.Materials, id)
		return nil
	})
}

func (s *service) UpsertFinish(ctx context.Context, finish catalog.Finish) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		next.Finishes = with(next.Finishes, finish.Id, finish)
		return nil
	})
}

func (s *service) DeleteFinish(ctx context.Context, id shared.FinishId) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		if _, ok := next.Finishes[id]; !ok {
			return catalog.FinishNotFound{FinishId: id}
		}
		users := categoriesWith(next, func(t catalog.ComponentTemplate) bool {
			return slices.Contains(t.AllowedFinishIds, id)
		})
		if len(users) > 0 {
			return catalog.EntityInUse{EntityType: "Finish", EntityId: string(id), UsedBy: users}
		}
		next.Finishes = without(next.Finishes, id)
		return nil
	})
}

func (s *service) UpsertPrintingMethod(ctx context.Context, method catalog.PrintingMethod) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		next.PrintingMethods = with(next.PrintingMethods, method.Id, method)
		return nil
	})
}

// DeletePrintingMethod succeeds even when categories still allow the method. That is a known gap of the platform, kept
// so that all its servers behave the same.
func (s *service) DeletePrintingMethod(ctx context.Context, id shared.PrintingMethodId) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		if _, ok := next.PrintingMethods[id]; !ok {
			return catalog.PrintingMethodNotFound{MethodId: id}
		}
		next.PrintingMethods = without(next.PrintingMethods, id)
		return nil
	})
}

func (s *service) UpsertShowcaseListing(ctx context.Context, listing catalog.ShowcaseListing) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		if _, ok := next.Categories[listing.CategoryId]; !ok {
			return catalog.CategoryNotFound{CategoryId: listing.CategoryId}
		}
		next.Showcases = with(next.Showcases, listing.CategoryId, listing)
		return nil
	})
}

func (s *service) DeleteShowcaseListing(ctx context.Context, category shared.CategoryId) (*catalog.ProductCatalog, error) {
	return s.editCatalog(ctx, func(next *catalog.ProductCatalog) error {
		next.Showcases = without(next.Showcases, category)
		return nil
	})
}

func (s *service) UpsertRule(ctx context.Context, rule catalog.CompatibilityRule) (*catalog.CompatibilityRuleset, error) {
	return s.editRules(ctx, func(rules []catalog.CompatibilityRule) ([]catalog.CompatibilityRule, error) {
		if i := indexOfRule(rules, rule.Id); i >= 0 {
			rules[i] = rule
			return rules, nil
		}
		return append(rules, rule), nil
	})
}

func (s *service) DeleteRule(ctx context.Context, id catalog.RuleId) (*catalog.CompatibilityRuleset, error) {
	return s.editRules(ctx, func(rules []catalog.CompatibilityRule) ([]catalog.CompatibilityRule, error) {
		i := indexOfRule(rules, id)
		if i < 0 {
			return nil, catalog.RuleNotFound{RuleId: id}
		}
		return slices.Delete(rules, i, i+1), nil
	})
}

// editRules publishes the next version of the rule set. edit may modify the slice it receives.
func (s *service) editRules(ctx context.Context, edit func([]catalog.CompatibilityRule) ([]catalog.CompatibilityRule, error)) (*catalog.CompatibilityRuleset, error) {
	current, err := s.repo.LoadRuleset(ctx)
	if err != nil {
		return nil, err
	}
	rules, err := edit(slices.Clone(current.Rules))
	if err != nil {
		return nil, err
	}
	next := &catalog.CompatibilityRuleset{Version: bumpVersion(current.Version), Rules: rules}
	if err := s.repo.SaveRuleset(ctx, next); err != nil {
		return nil, err
	}
	return next, nil
}

func indexOfRule(rules []catalog.CompatibilityRule, id catalog.RuleId) int {
	return slices.IndexFunc(rules, func(r catalog.CompatibilityRule) bool { return r.Id == id })
}

func categoriesWith(c *catalog.ProductCatalog, matches func(catalog.ComponentTemplate) bool) []string {
	var ids []string
	for _, id := range shared.HashOrder(slices.Collect(maps.Keys(c.Categories))) {
		if slices.ContainsFunc(c.Categories[id].Components, matches) {
			ids = append(ids, string(id))
		}
	}
	return ids
}

func with[K comparable, V any](m map[K]V, key K, value V) map[K]V {
	next := make(map[K]V, len(m)+1)
	maps.Copy(next, m)
	next[key] = value
	return next
}

func without[K comparable, V any](m map[K]V, key K) map[K]V {
	next := maps.Clone(m)
	delete(next, key)
	return next
}

// bumpVersion increments the last dot-separated part, or appends ".1" when that is not a number.
func bumpVersion(v shared.Version) shared.Version {
	raw := string(v)
	last := strings.LastIndexByte(raw, '.') + 1
	n, err := strconv.ParseInt(raw[last:], 10, 32)
	if err != nil {
		return v + ".1"
	}
	return shared.Version(raw[:last] + strconv.FormatInt(n+1, 10))
}
