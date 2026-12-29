package backoffice

import (
	"context"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/identity"
	"mpbuilder/shared"
)

func (f *Facade) GetCatalog(ctx context.Context, token identity.SessionToken) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Catalog.GetCatalog(ctx)
}

func (f *Facade) GetRuleset(ctx context.Context, token identity.SessionToken) (*catalog.CompatibilityRuleset, error) {
	if _, err := f.authorize(ctx, token, anyStaff); err != nil {
		return nil, err
	}
	return f.deps.Catalog.GetRuleset(ctx)
}

func (f *Facade) UpsertCategory(ctx context.Context, token identity.SessionToken, category catalog.ProductCategory) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.UpsertCategory(ctx, category))
}

func (f *Facade) DeleteCategory(ctx context.Context, token identity.SessionToken, id shared.CategoryId) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.DeleteCategory(ctx, id))
}

func (f *Facade) UpsertMaterial(ctx context.Context, token identity.SessionToken, material catalog.Material) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.UpsertMaterial(ctx, material))
}

func (f *Facade) DeleteMaterial(ctx context.Context, token identity.SessionToken, id shared.MaterialId) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.DeleteMaterial(ctx, id))
}

func (f *Facade) UpsertFinish(ctx context.Context, token identity.SessionToken, finish catalog.Finish) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.UpsertFinish(ctx, finish))
}

func (f *Facade) DeleteFinish(ctx context.Context, token identity.SessionToken, id shared.FinishId) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.DeleteFinish(ctx, id))
}

func (f *Facade) UpsertPrintingMethod(ctx context.Context, token identity.SessionToken, method catalog.PrintingMethod) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.UpsertPrintingMethod(ctx, method))
}

func (f *Facade) DeletePrintingMethod(ctx context.Context, token identity.SessionToken, id shared.PrintingMethodId) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.DeletePrintingMethod(ctx, id))
}

func (f *Facade) UpsertShowcaseListing(ctx context.Context, token identity.SessionToken, listing catalog.ShowcaseListing) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.UpsertShowcaseListing(ctx, listing))
}

func (f *Facade) DeleteShowcaseListing(ctx context.Context, token identity.SessionToken, id shared.CategoryId) (*catalog.ProductCatalog, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.DeleteShowcaseListing(ctx, id))
}

func (f *Facade) UpsertRule(ctx context.Context, token identity.SessionToken, rule catalog.CompatibilityRule) (*catalog.CompatibilityRuleset, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.UpsertRule(ctx, rule))
}

func (f *Facade) DeleteRule(ctx context.Context, token identity.SessionToken, id catalog.RuleId) (*catalog.CompatibilityRuleset, error) {
	if _, err := f.authorize(ctx, token, managers); err != nil {
		return nil, err
	}
	return wrap(f.deps.Catalog.DeleteRule(ctx, id))
}
