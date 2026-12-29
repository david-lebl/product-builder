package design

import (
	"context"

	"mpbuilder/shared"
)

// DesignSubmitted is published when a design becomes the artwork of a cart or order line.
type DesignSubmitted struct {
	DesignId  shared.DesignId
	ArtworkId shared.ArtworkId
	Revision  int64
	At        shared.Instant
}

type SnapshotCreated struct {
	SnapshotId   shared.DesignSnapshotId
	DesignId     shared.DesignId
	OrderId      shared.OrderId
	LineIndex    int
	ComponentKey shared.ComponentKey
	ArtworkId    shared.ArtworkId
	At           shared.Instant
}

// ProductionPdfGenerated is published when an output becomes Ready.
type ProductionPdfGenerated struct {
	OutputId   ProductionOutputId
	OrderId    shared.OrderId
	SnapshotId shared.DesignSnapshotId
	ProfileId  ProductionProfileId
	At         shared.Instant
}

func (e DesignSubmitted) OccurredAt() shared.Instant        { return e.At }
func (e SnapshotCreated) OccurredAt() shared.Instant        { return e.At }
func (e ProductionPdfGenerated) OccurredAt() shared.Instant { return e.At }

type CreateCmd struct {
	Id       shared.DesignId
	Owner    shared.Shopper
	Name     string
	Document Document
}

type SaveCmd struct {
	Id        shared.DesignId
	Requester shared.Shopper
	// ExpectedRevision is the revision the edit started from.
	ExpectedRevision int64
	Name             string
	Document         Document
}

type RegisterAssetCmd struct {
	Owner       shared.Shopper
	FileName    shared.NonEmptyString
	StorageKey  shared.BlobKey
	Format      shared.FileFormat
	Size        shared.ByteSize
	Sha256      shared.Sha256Digest
	PixelWidth  int
	PixelHeight int
}

type CreateSnapshotCmd struct {
	SnapshotId   shared.DesignSnapshotId
	DesignId     shared.DesignId
	Requester    shared.Shopper
	OrderId      shared.OrderId
	LineIndex    int
	ComponentKey shared.ComponentKey
	ArtworkId    shared.ArtworkId
}

type GenerateProductionPdfCmd struct {
	OutputId               ProductionOutputId
	SnapshotId             shared.DesignSnapshotId
	ProfileId              ProductionProfileId
	RequestedBy            *shared.EmployeeId
	IncludeWhiteUnderprint bool
}

// Service manages designs, their photos and their snapshots. Refusals are [Error]s; a design or photo of someone else
// is AccessDenied or AssetNotFound. Returned values are shared and must not be modified.
type Service interface {
	// Create stores a draft at revision 1. It drops images no element uses, as Save does.
	Create(ctx context.Context, cmd CreateCmd) (*Project, error)
	// Save replaces a draft that is still at the expected revision.
	Save(ctx context.Context, cmd SaveCmd) (*Project, error)
	Get(ctx context.Context, id shared.DesignId, requester shared.Shopper) (*Project, error)
	// ListByOwner omits archived designs and sorts the last changed first.
	ListByOwner(ctx context.Context, owner shared.Shopper) ([]Summary, error)
	// Rename also works on a submitted design.
	Rename(ctx context.Context, id shared.DesignId, requester shared.Shopper, name string) (*Project, error)
	Duplicate(ctx context.Context, id, newId shared.DesignId, requester shared.Shopper, name string) (*Project, error)
	// Delete archives a submitted design, which production still needs, and removes any other.
	Delete(ctx context.Context, id shared.DesignId, requester shared.Shopper) error
	// MarkSubmitted freezes the design as the artwork of a cart or order line.
	MarkSubmitted(ctx context.Context, id shared.DesignId, requester shared.Shopper, artworkId shared.ArtworkId) (*Project, error)
	// TransferDesigns gives a guest's designs and photos to the customer who signed in. It returns the number of designs.
	TransferDesigns(ctx context.Context, from, to shared.Shopper) (int, error)
	// GetForProduction reads any design, for staff.
	GetForProduction(ctx context.Context, id shared.DesignId) (*Project, error)

	// CheckAssets returns the photos the owner already has, so that they need not be uploaded again.
	CheckAssets(ctx context.Context, owner shared.Shopper, sha256s []shared.Sha256Digest) (map[shared.Sha256Digest]AssetRecord, error)
	// RegisterAsset records an uploaded photo whose verified bytes are already stored at the key.
	RegisterAsset(ctx context.Context, cmd RegisterAssetCmd) (*AssetRecord, error)
	GetAsset(ctx context.Context, id AssetId, requester shared.Shopper) (*AssetRecord, error)
	// OpenAsset streams a photo; the caller closes it.
	OpenAsset(ctx context.Context, id AssetId, requester shared.Shopper) (*AssetRecord, *shared.BlobContent, error)

	// CreateSnapshot freezes a design for an order line. Every photo in use must be uploaded.
	CreateSnapshot(ctx context.Context, cmd CreateSnapshotCmd) (*Snapshot, error)
	GetSnapshot(ctx context.Context, id shared.DesignSnapshotId) (*Snapshot, error)
	// ListSnapshotsByOrder sorts by order line.
	ListSnapshotsByOrder(ctx context.Context, orderId shared.OrderId) ([]*Snapshot, error)
}

// DefaultProcessLimit is how many queued jobs the dispatcher takes at once.
const DefaultProcessLimit = 8

// ProductionService generates manufacturing PDFs. It is for staff only: customers see low-resolution proofs.
//
// A job that fails to render ends as a Failed output, not as an error. A job interrupted by the cancellation of its
// context goes back to the queue.
type ProductionService interface {
	ListProfiles() []ProductionProfile
	RecommendProfile(ctx context.Context, snapshotId shared.DesignSnapshotId) (*ProductionProfile, error)
	// Enqueue stores a job for the [Dispatcher].
	Enqueue(ctx context.Context, cmd GenerateProductionPdfCmd) (*ProductionOutput, error)
	// Generate renders within the call.
	Generate(ctx context.Context, cmd GenerateProductionPdfCmd) (*ProductionOutput, error)
	// ProcessQueued claims up to limit queued jobs, oldest first, and renders them. An infrastructure failure of one job
	// does not stop the others; the report counts the jobs that finished.
	ProcessQueued(ctx context.Context, limit int) (DispatchReport, error)
	// RecoverStaleGenerating puts jobs started before olderThan back into the queue and counts them.
	RecoverStaleGenerating(ctx context.Context, olderThan shared.Instant) (int, error)
	// ListByOrder sorts the newest first.
	ListByOrder(ctx context.Context, orderId shared.OrderId) ([]*ProductionOutput, error)
	GetOutput(ctx context.Context, id ProductionOutputId) (*ProductionOutput, error)
	// OpenFile streams a generated PDF; the caller closes it.
	OpenFile(ctx context.Context, id ProductionOutputId, role ProductionFileRole) (*ProductionFile, *shared.BlobContent, error)
}

// Services are the services over one set of repositories.
type Services struct {
	Designs    Service
	Production ProductionService
}
