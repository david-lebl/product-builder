// Package core implements the design services over their repository ports.
package core

import (
	"context"

	"mpbuilder/modules/design"
	"mpbuilder/shared"
)

// Repositories return shared values, which must not be modified. A lookup returns nil when nothing matches.
type Repositories struct {
	Projects  ProjectRepository
	Assets    AssetRepository
	Snapshots SnapshotRepository
	Outputs   OutputRepository
}

type ProjectRepository interface {
	FindById(ctx context.Context, id shared.DesignId) (*design.Project, error)
	// FindByOwner sorts the last changed first; ties by id, descending.
	FindByOwner(ctx context.Context, owner shared.Shopper) ([]*design.Project, error)
	// Insert returns false when the id is taken.
	Insert(ctx context.Context, p *design.Project) (bool, error)
	// Replace stores next unless the project has changed since old was read (its revision or kind of status). It
	// returns false then.
	Replace(ctx context.Context, old, next *design.Project) (bool, error)
	// Delete has the same guard as Replace.
	Delete(ctx context.Context, old *design.Project) (bool, error)
	// TransferOwner gives every design of from to to, as a new revision, and counts them.
	TransferOwner(ctx context.Context, from, to shared.Shopper, now shared.Instant) (int, error)
}

// AssetRepository holds each photo once, together with the shoppers who may use it.
type AssetRepository interface {
	// Save grants the owner access. The first record of an id is kept.
	Save(ctx context.Context, asset *design.AssetRecord, owner shared.Shopper) error
	FindOwnedById(ctx context.Context, owner shared.Shopper, id design.AssetId) (*design.AssetRecord, error)
	FindOwnedBySha256s(ctx context.Context, owner shared.Shopper, sha256s []shared.Sha256Digest) ([]design.AssetRecord, error)
	FindByIds(ctx context.Context, ids []design.AssetId) ([]design.AssetRecord, error)
	TransferOwner(ctx context.Context, from, to shared.Shopper) (int, error)
}

type SnapshotRepository interface {
	// Insert fails when the id is taken: a snapshot never changes.
	Insert(ctx context.Context, s *design.Snapshot) error
	FindById(ctx context.Context, id shared.DesignSnapshotId) (*design.Snapshot, error)
	// FindByOrder sorts by order line, then by age.
	FindByOrder(ctx context.Context, orderId shared.OrderId) ([]*design.Snapshot, error)
}

type OutputRepository interface {
	// Save inserts or replaces. Becoming Generating records the start of the job.
	Save(ctx context.Context, o *design.ProductionOutput) error
	FindById(ctx context.Context, id design.ProductionOutputId) (*design.ProductionOutput, error)
	// FindByOrder sorts the newest first; ties by id, descending.
	FindByOrder(ctx context.Context, orderId shared.OrderId) ([]*design.ProductionOutput, error)
	// ClaimQueued atomically turns up to limit queued jobs, oldest first, into Generating ones. No job is claimed twice.
	ClaimQueued(ctx context.Context, limit int) ([]*design.ProductionOutput, error)
	// RequeueStaleGenerating requeues the jobs started before olderThan and counts them.
	RequeueStaleGenerating(ctx context.Context, olderThan shared.Instant) (int, error)
}
