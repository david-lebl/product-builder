// Package core implements catalog.Service over the [Repository] port.
package core

import (
	"context"

	"mpbuilder/modules/catalog"
	"mpbuilder/shared"
)

// Repository stores the active catalog and rule set. Loaded and saved documents are shared and never modified.
type Repository interface {
	LoadCatalog(ctx context.Context) (*catalog.ProductCatalog, error)
	LoadRuleset(ctx context.Context) (*catalog.CompatibilityRuleset, error)
	SaveCatalog(ctx context.Context, c *catalog.ProductCatalog) error
	SaveRuleset(ctx context.Context, r *catalog.CompatibilityRuleset) error
}

type cachedRepository struct {
	Repository
	catalog *shared.Cached[*catalog.ProductCatalog]
	ruleset *shared.Cached[*catalog.CompatibilityRuleset]
}

// Cached keeps the documents in memory until the next save. Writes that bypass this repository (another application
// instance, manual SQL) are not seen before a restart.
func Cached(underlying Repository) Repository {
	return &cachedRepository{
		Repository: underlying,
		catalog:    shared.NewCached(underlying.LoadCatalog),
		ruleset:    shared.NewCached(underlying.LoadRuleset),
	}
}

func (r *cachedRepository) LoadCatalog(ctx context.Context) (*catalog.ProductCatalog, error) {
	return r.catalog.Get(ctx)
}

func (r *cachedRepository) LoadRuleset(ctx context.Context) (*catalog.CompatibilityRuleset, error) {
	return r.ruleset.Get(ctx)
}

// A failed save may still have reached the database, so the saves invalidate in any case.

func (r *cachedRepository) SaveCatalog(ctx context.Context, c *catalog.ProductCatalog) error {
	defer r.catalog.Invalidate()
	return r.Repository.SaveCatalog(ctx, c)
}

func (r *cachedRepository) SaveRuleset(ctx context.Context, rs *catalog.CompatibilityRuleset) error {
	defer r.ruleset.Invalidate()
	return r.Repository.SaveRuleset(ctx, rs)
}
