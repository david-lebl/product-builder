// Package core implements the artwork service over its repository ports and the blob store.
package core

import (
	"context"

	"mpbuilder/modules/artwork"
	"mpbuilder/shared"
)

type Repositories struct {
	Submissions SubmissionRepository
	Uploads     StagedUploadRepository
}

// SubmissionRepository returns shared values, which must not be modified.
type SubmissionRepository interface {
	// FindById returns nil when there is none.
	FindById(ctx context.Context, id shared.ArtworkId) (*artwork.Submission, error)
	// FindByOwner sorts by id.
	FindByOwner(ctx context.Context, owner artwork.Owner) ([]*artwork.Submission, error)
	Save(ctx context.Context, submission *artwork.Submission) error
	Delete(ctx context.Context, id shared.ArtworkId) error
}

// StagedUploadRepository inserts a record once and then changes only its state, by compare-and-set, and its owner.
type StagedUploadRepository interface {
	Insert(ctx context.Context, upload StagedUpload) error
	// Find returns nil when there is none.
	Find(ctx context.Context, id artwork.UploadId) (*StagedUpload, error)
	// Transition atomically replaces the state if it still equals from. It reports false, and changes nothing, when
	// the upload is in another state or gone.
	Transition(ctx context.Context, id artwork.UploadId, from, to UploadState) (bool, error)
	// Remove reports false when the record was already gone.
	Remove(ctx context.Context, id artwork.UploadId) (bool, error)
	// Expired lists the uploads that expire at or before now, by expiry.
	Expired(ctx context.Context, now shared.Instant) ([]StagedUpload, error)
	// CountOpen counts the owner's uploads that are not expired at now.
	CountOpen(ctx context.Context, owner artwork.UploadOwner, now shared.Instant) (int, error)
	TransferOwner(ctx context.Context, from, to artwork.UploadOwner) (int, error)
}
