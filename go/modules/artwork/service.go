package artwork

import (
	"context"
	"io"

	"mpbuilder/shared"
)

// BeginUploadCmd announces a file: what it is, who sends it, and exactly how many bytes will follow.
type BeginUploadCmd struct {
	Owner    UploadOwner
	Purpose  UploadPurpose
	FileName shared.NonEmptyString
	Size     shared.ByteSize
	Uploader Uploader
}

type UploadArtworkCmd struct {
	ArtworkId      shared.ArtworkId
	Owner          Owner
	ComponentKey   shared.ComponentKey
	File           FileUpload
	ExtractedSpecs ExtractedFileSpecs
	Requirement    *PreflightRequirement // nil skips the preflight
	// UploadedBy claims the staged uploads and must own them.
	UploadedBy   UploadOwner
	VersionIndex int    // 1 for an artwork without versions
	Source       Source // zero means CustomerUpload
}

type UploadRevisionCmd struct {
	ArtworkId      shared.ArtworkId
	File           FileUpload
	ExtractedSpecs ExtractedFileSpecs
	Requirement    *PreflightRequirement
	Uploader       Uploader
	UploadedBy     UploadOwner
}

// Events, published after the change was stored.
type (
	Uploaded struct {
		ArtworkId      shared.ArtworkId
		Owner          Owner
		ComponentKey   shared.ComponentKey
		RevisionNumber int
		At             shared.Instant
	}
	Approved struct {
		ArtworkId  shared.ArtworkId
		Owner      Owner
		ApprovedBy shared.EmployeeId
		At         shared.Instant
	}
	// ChangesRequested asks the customer for a new revision.
	ChangesRequested struct {
		ArtworkId    shared.ArtworkId
		Owner        Owner
		ComponentKey shared.ComponentKey
		Notes        shared.NonEmptyString
		At           shared.Instant
	}
	// Rejected refuses the file outright.
	Rejected struct {
		ArtworkId    shared.ArtworkId
		Owner        Owner
		ComponentKey shared.ComponentKey
		RejectedBy   shared.EmployeeId
		Reason       shared.NonEmptyString
		At           shared.Instant
	}
)

func (e Uploaded) OccurredAt() shared.Instant         { return e.At }
func (e Approved) OccurredAt() shared.Instant         { return e.At }
func (e ChangesRequested) OccurredAt() shared.Instant { return e.At }
func (e Rejected) OccurredAt() shared.Instant         { return e.At }

// Service is the public API of the artwork context. Refusals are [Error]s. Returned views share data with the store and
// must not be modified.
//
// A file arrives in two steps: BeginUpload stages an upload and says where to send its bytes; Upload, UploadRevision or
// ClaimDesignAssetUpload then claims it, which moves the verified bytes to their own key. Unclaimed uploads expire.
type Service interface {
	// BeginUpload checks the announced size and the number of open uploads of the owner.
	BeginUpload(ctx context.Context, cmd BeginUploadCmd) (*UploadTicket, error)
	// ReceiveUpload streams one part into the store.
	//
	// Parts arrive in order: the next one, or the previous one again. Each must have exactly its expected size, and
	// the first must already be of an allowed format; a refused part is not kept and may be sent again. The last part
	// completes the upload: the file is assembled and verified. A refused file discards all parts and starts over at
	// part 0. The last part sent again after that (its answer was lost) is answered with UploadComplete again.
	//
	// A failure to read body is returned unchanged.
	ReceiveUpload(ctx context.Context, id UploadId, owner UploadOwner, part PartNumber, body io.Reader) (UploadProgress, error)
	// PurgeExpiredUploads deletes expired staged uploads with their bytes and returns their number.
	PurgeExpiredUploads(ctx context.Context) (int, error)

	// Upload claims the staged files and records the submission. When it fails, they stay claimable.
	Upload(ctx context.Context, cmd UploadArtworkCmd) (*SubmissionView, error)
	// UploadRevision refuses a revision over the uploader's cap before it claims anything.
	UploadRevision(ctx context.Context, cmd UploadRevisionCmd) (*SubmissionView, error)

	RunPreflight(ctx context.Context, id shared.ArtworkId, requirement PreflightRequirement) (*SubmissionView, error)
	// Approve needs override for an artwork that failed the preflight.
	Approve(ctx context.Context, id shared.ArtworkId, operator shared.EmployeeId, override bool) (*SubmissionView, error)
	RequestChanges(ctx context.Context, id shared.ArtworkId, notes shared.NonEmptyString) (*SubmissionView, error)
	Reject(ctx context.Context, id shared.ArtworkId, operator shared.EmployeeId, reason shared.NonEmptyString) (*SubmissionView, error)

	// ReassignOwner moves a draft to its order line; anything but a draft is NotADraft.
	ReassignOwner(ctx context.Context, id shared.ArtworkId, newOwner Owner) (*SubmissionView, error)
	// CopyDraft copies the latest revision of a draft, files and preflight result included, into a new draft.
	CopyDraft(ctx context.Context, sourceId, newId shared.ArtworkId) (*SubmissionView, error)
	// DeleteDraft deletes the files too.
	DeleteDraft(ctx context.Context, id shared.ArtworkId) error
	// TransferDrafts moves every draft and every unclaimed upload (a guest signing in) and returns the number of drafts.
	TransferDrafts(ctx context.Context, from, to shared.Shopper) (int, error)

	// ClaimDesignAssetUpload moves the verified bytes to destination(sha256), or drops them when that object exists.
	// It returns the original file name and the stored file.
	ClaimDesignAssetUpload(ctx context.Context, id UploadId, owner UploadOwner, destination func(shared.Sha256Digest) (shared.BlobKey, error)) (shared.NonEmptyString, StoredFile, error)
	// AttachDesignSnapshot records the snapshot frozen at checkout. A customer upload is left as it is.
	AttachDesignSnapshot(ctx context.Context, id shared.ArtworkId, snapshot shared.DesignSnapshotId) (*SubmissionView, error)

	// GetById fails only with NotFound (or an infrastructure failure).
	GetById(ctx context.Context, id shared.ArtworkId) (*SubmissionView, error)
	// ListByOwner sorts by id.
	ListByOwner(ctx context.Context, owner Owner) ([]*SubmissionView, error)
}
