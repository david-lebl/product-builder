// Package db stores the pricing data in PostgreSQL: pricelists, agreements and cost sheets as JSONB documents, promo
// codes as rows.
package db

import (
	"context"
	"embed"

	"mpbuilder/modules/pricing"
	"mpbuilder/modules/pricing/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

//go:embed migrations/*.sql
var files embed.FS

var Migrations = db.Migrations("pricing", files, "migrations")

// New is a pricing service over d. It caches the documents in memory, so nothing else may write them while it runs.
func New(d *db.Database, bus *shared.EventBus, capacity pricing.Capacity) pricing.Service {
	return core.NewService(core.Cached(repositories(d)), capacity, bus)
}

func repositories(d *db.Database) core.Repositories {
	return core.Repositories{
		Pricelists: pricelists{d},
		Agreements: agreements{d},
		PromoCodes: promoCodes{d},
		CostSheets: costSheets{d},
	}
}

// SeedIfEmpty stores data unless a pricelist exists. It reports whether it did.
func SeedIfEmpty(ctx context.Context, d *db.Database, data pricing.MasterData) (bool, error) {
	r := repositories(d)
	existing, err := r.Pricelists.ListAll(ctx)
	if err != nil || len(existing) > 0 {
		return false, err
	}
	for _, p := range data.Pricelists {
		if err := r.Pricelists.Save(ctx, p); err != nil {
			return false, err
		}
	}
	for _, a := range data.Agreements {
		if err := r.Agreements.Save(ctx, a); err != nil {
			return false, err
		}
	}
	for _, p := range data.PromoCodes {
		if err := r.PromoCodes.Save(ctx, p); err != nil {
			return false, err
		}
	}
	for _, s := range data.CostSheets {
		if err := r.CostSheets.Save(ctx, s); err != nil {
			return false, err
		}
	}
	return true, nil
}
