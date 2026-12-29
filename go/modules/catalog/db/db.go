// Package db stores the catalog in PostgreSQL: the two active documents as JSONB, and a history of every version.
package db

import (
	"context"
	"embed"
	"fmt"

	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/catalog"
	"mpbuilder/modules/catalog/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

//go:embed migrations/*.sql
var files embed.FS

var Migrations = db.Migrations("catalog", files, "migrations")

const (
	catalogDoc = "catalog"
	rulesetDoc = "ruleset"
)

// New is a catalog.Service that keeps the documents in memory between its own writes, so one application instance may
// use a database at a time.
func New(d *db.Database) catalog.Service { return core.NewService(core.Cached(repository{d})) }

// SeedIfEmpty stores the documents in an empty database and reports whether it did.
func SeedIfEmpty(ctx context.Context, d *db.Database, c *catalog.ProductCatalog, r *catalog.CompatibilityRuleset) (bool, error) {
	count, err := db.Scalar[int64](ctx, d, "SELECT count(*) FROM catalog.documents")
	if err != nil || *count > 0 {
		return false, err
	}
	repo := repository{d}
	if err := repo.SaveCatalog(ctx, c); err != nil {
		return false, err
	}
	if err := repo.SaveRuleset(ctx, r); err != nil {
		return false, err
	}
	return true, nil
}

type repository struct{ db *db.Database }

func (r repository) LoadCatalog(ctx context.Context) (*catalog.ProductCatalog, error) {
	return load[catalog.ProductCatalog](ctx, r.db, catalogDoc)
}

func (r repository) LoadRuleset(ctx context.Context) (*catalog.CompatibilityRuleset, error) {
	return load[catalog.CompatibilityRuleset](ctx, r.db, rulesetDoc)
}

func (r repository) SaveCatalog(ctx context.Context, c *catalog.ProductCatalog) error {
	return store(ctx, r.db, catalogDoc, c.Version, c)
}

func (r repository) SaveRuleset(ctx context.Context, rs *catalog.CompatibilityRuleset) error {
	return store(ctx, r.db, rulesetDoc, rs.Version, rs)
}

func load[Doc any](ctx context.Context, d *db.Database, name string) (*Doc, error) {
	doc, err := db.Scalar[Doc](ctx, d, "SELECT doc FROM catalog.documents WHERE name = $1", name)
	if err != nil {
		return nil, err
	}
	if doc == nil {
		return nil, fmt.Errorf("catalog.documents['%s'] is missing — run the DB seeder (--seed) first", name)
	}
	return doc, nil
}

func store(ctx context.Context, d *db.Database, name string, version shared.Version, doc any) error {
	return d.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `INSERT INTO catalog.documents (name, version, doc) VALUES ($1, $2, $3)
			ON CONFLICT (name) DO UPDATE SET version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()`,
			name, version, doc); err != nil {
			return err
		}
		_, err := tx.Exec(ctx, "INSERT INTO catalog.document_history (name, version, doc) VALUES ($1, $2, $3)",
			name, version, doc)
		return err
	})
}
