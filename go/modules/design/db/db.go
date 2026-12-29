// Package db stores designs in PostgreSQL. Everything is relational except the documents, which are read and written as
// a whole (JSONB).
package db

import (
	"embed"

	"mpbuilder/modules/design"
	"mpbuilder/modules/design/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

//go:embed migrations/*.sql
var files embed.FS

var Migrations = db.Migrations("design", files, "migrations")

// New are the design services over d.
func New(d *db.Database, blobs shared.BlobStorage, renderer design.PdfRenderer, bus *shared.EventBus) design.Services {
	return core.NewServices(repositories(d), blobs, renderer, bus)
}

func repositories(d *db.Database) core.Repositories {
	return core.Repositories{Projects: projects{d}, Assets: assets{d}, Snapshots: snapshots{d}, Outputs: outputs{d}}
}
