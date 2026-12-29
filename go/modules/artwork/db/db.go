// Package db stores artwork records in PostgreSQL. The files themselves are in blob storage.
package db

import (
	"context"
	"embed"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/artwork/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

//go:embed migrations/*.sql
var files embed.FS

var Migrations = db.Migrations("artwork", files, "migrations")

// New is an artwork service over d. direct is nil unless the blob store lets clients upload straight to it.
func New(d *db.Database, bus *shared.EventBus, blobs shared.BlobStorage, policy artwork.StoragePolicy, direct shared.DirectUploads) artwork.Service {
	return core.NewService(repositories(d), bus, blobs, policy, direct)
}

func repositories(d *db.Database) core.Repositories {
	return core.Repositories{Submissions: submissions{d}, Uploads: stagedUploads{d}}
}

// SeedIfEmpty stores initial unless there is a submission already. It reports whether it did. The files of initial must
// be put into the blob store separately.
func SeedIfEmpty(ctx context.Context, d *db.Database, initial []*artwork.Submission) (bool, error) {
	exists, err := db.Scalar[bool](ctx, d, "SELECT EXISTS (SELECT FROM artwork.submissions)")
	if err != nil || *exists {
		return false, err
	}
	err = submissions{d}.saveAll(ctx, initial...)
	return err == nil, err
}
