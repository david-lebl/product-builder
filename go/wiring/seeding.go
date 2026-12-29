package wiring

import (
	"context"
	"log/slog"

	"mpbuilder/demodata"
	artworkdb "mpbuilder/modules/artwork/db"
	catalogdb "mpbuilder/modules/catalog/db"
	customersdb "mpbuilder/modules/customers/db"
	orderingdb "mpbuilder/modules/ordering/db"
	pricingdb "mpbuilder/modules/pricing/db"
	"mpbuilder/platform/db"
	"mpbuilder/seed"
)

// SeedPostgres fills the contexts that are still empty: the catalog and the pricing, and with demo also the demo data,
// which must never reach a production database. Run it before c serves requests.
//
// It may run at every start. The files of the demo artwork are then written again, which repairs a deleted blob store.
func SeedPostgres(ctx context.Context, d *db.Database, c *Contexts, demo bool) error {
	catalog, err := catalogdb.SeedIfEmpty(ctx, d, seed.Catalog(), seed.Ruleset())
	if err != nil {
		return err
	}
	pricing, err := pricingdb.SeedIfEmpty(ctx, d, seed.Pricing(false))
	if err != nil {
		return err
	}
	slog.InfoContext(ctx, "catalog and pricing seeded", "catalog", catalog, "pricing", pricing)
	if !demo {
		return nil
	}
	customers, err := customersdb.SeedIfEmpty(ctx, d, demodata.Customers())
	if err != nil {
		return err
	}
	ordering, err := orderingdb.SeedIfEmpty(ctx, d, demodata.Ordering())
	if err != nil {
		return err
	}
	artwork, err := artworkdb.SeedIfEmpty(ctx, d, demodata.ArtworkSubmissions())
	if err != nil {
		return err
	}
	if err := demodata.StoreArtworkFiles(ctx, c.Blobs); err != nil {
		return err
	}
	logins, err := demodata.RegisterCredentials(ctx, c.Identity)
	if err != nil {
		return err
	}
	slog.InfoContext(ctx, "demo data seeded",
		"customers", customers, "ordering", ordering, "artwork", artwork, "newCredentials", logins)
	return nil
}
