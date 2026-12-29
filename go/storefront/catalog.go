package storefront

import (
	"cmp"
	"context"
	"maps"
	"slices"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

func (f *Facade) GetCatalog(ctx context.Context) (*catalog.ProductCatalog, error) {
	return wrap(f.deps.Catalog.GetCatalog(ctx))
}

// publishedShowcases are the listings of one catalog version.
type publishedShowcases struct {
	of       *catalog.ProductCatalog
	listings []catalog.ShowcaseListing
}

// ListShowcaseListings lists the enabled listings of enabled categories in display order.
func (f *Facade) ListShowcaseListings(ctx context.Context) ([]catalog.ShowcaseListing, error) {
	c, err := f.GetCatalog(ctx)
	if err != nil {
		return nil, err
	}
	if s := f.showcases.Load(); s != nil && s.of == c {
		return s.listings, nil
	}
	s := &publishedShowcases{of: c}
	for _, id := range shared.HashOrder(slices.Collect(maps.Keys(c.Showcases))) {
		if listing := c.Showcases[id]; listing.Enabled && c.Categories[listing.CategoryId].Enabled {
			s.listings = append(s.listings, listing)
		}
	}
	slices.SortStableFunc(s.listings, func(a, b catalog.ShowcaseListing) int { return cmp.Compare(a.SortOrder, b.SortOrder) })
	f.showcases.Store(s)
	return s.listings, nil
}

func (f *Facade) CompatibleFinishes(ctx context.Context, r CompatibleFinishesRequest) ([]catalog.Finish, error) {
	return wrap(f.deps.Catalog.CompatibleFinishes(ctx, r.CategoryId, r.ComponentKey, r.MaterialId, r.PrintingMethodId, r.AlreadySelectedFinishIds))
}

// FinishParameterLimits is the highest value of each finish parameter that the rules allow.
func (f *Facade) FinishParameterLimits(ctx context.Context, r FinishLimitsRequest) (map[catalog.FinishType]shared.Decimal, error) {
	return wrap(f.deps.Catalog.FinishParameterLimits(ctx, r.CategoryId, r.ComponentKey, r.MaterialId, r.PrintingMethodId))
}
