// Package db stores the ordering data in PostgreSQL. Everything is relational except the frozen product of a line and
// localized texts, which are JSONB.
package db

import (
	"context"
	"embed"

	"mpbuilder/modules/ordering"
	"mpbuilder/modules/ordering/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

//go:embed migrations/*.sql
var files embed.FS

var Migrations = db.Migrations("ordering", files, "migrations")

// New are ordering services over d.
func New(d *db.Database, bus *shared.EventBus) ordering.Services {
	return core.NewServices(repositories(d), bus)
}

func repositories(d *db.Database) core.Repositories {
	return core.Repositories{Carts: carts{d}, Orders: orders{d}, Delivery: deliveryCatalog{d}}
}

// SeedIfEmpty stores data unless a pickup location exists. It reports whether it did.
func SeedIfEmpty(ctx context.Context, d *db.Database, data ordering.InitialData) (bool, error) {
	r := repositories(d)
	existing, err := r.Delivery.PickupLocations(ctx)
	if err != nil || len(existing) > 0 {
		return false, err
	}
	for _, l := range data.PickupLocations {
		if err := r.Delivery.SavePickupLocation(ctx, l); err != nil {
			return false, err
		}
	}
	for _, options := range data.CourierOptions {
		for _, o := range options {
			if err := r.Delivery.SaveCourierOption(ctx, o); err != nil {
				return false, err
			}
		}
	}
	for currency, account := range data.BankAccounts {
		if err := r.Delivery.SaveBankAccount(ctx, currency, account); err != nil {
			return false, err
		}
	}
	for _, o := range data.Orders {
		if err := r.Orders.Save(ctx, shared.Ptr(core.Order(o))); err != nil {
			return false, err
		}
	}
	return true, nil
}
