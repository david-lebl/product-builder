// Package memory keeps the catalog in process, for tests and demo servers.
package memory

import (
	"context"
	"sync/atomic"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/catalog/internal/core"
)

// New is a catalog.Service that starts from the given documents and takes ownership of them.
func New(c *catalog.ProductCatalog, r *catalog.CompatibilityRuleset) catalog.Service {
	return core.NewService(NewRepository(c, r))
}

// Repository holds the current version of each document.
type Repository struct {
	catalog atomic.Pointer[catalog.ProductCatalog]
	ruleset atomic.Pointer[catalog.CompatibilityRuleset]
}

func NewRepository(c *catalog.ProductCatalog, r *catalog.CompatibilityRuleset) *Repository {
	repo := &Repository{}
	repo.catalog.Store(c)
	repo.ruleset.Store(r)
	return repo
}

func (r *Repository) LoadCatalog(context.Context) (*catalog.ProductCatalog, error) {
	return r.catalog.Load(), nil
}

func (r *Repository) LoadRuleset(context.Context) (*catalog.CompatibilityRuleset, error) {
	return r.ruleset.Load(), nil
}

func (r *Repository) SaveCatalog(_ context.Context, c *catalog.ProductCatalog) error {
	r.catalog.Store(c)
	return nil
}

func (r *Repository) SaveRuleset(_ context.Context, rs *catalog.CompatibilityRuleset) error {
	r.ruleset.Store(rs)
	return nil
}
