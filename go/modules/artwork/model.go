// Package artwork manages print files: staged uploads, preflight, submissions with their revision history, and review.
package artwork

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"time"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

// Owner is whose artwork it is: a [Draft] belongs to the shopper who uploaded it, until checkout moves it to the order
// line it was ordered with ([OrderLineRef]).
type Owner = wire.Sum[OwnerCase]

type OwnerCase interface{ owner() }

type (
	Draft struct {
		Shopper shared.Shopper `json:"shopper"`
	}
	OrderLineRef struct {
		OrderId   shared.OrderId `json:"orderId"`
		LineIndex int            `json:"lineIndex"`
	}
)

func (Draft) owner()        {}
func (OrderLineRef) owner() {}

var _ = wire.Register(wire.Case[Draft, OwnerCase]("Draft"), wire.Case[OrderLineRef, OwnerCase]("OrderLineRef"))

func DraftOf(shopper shared.Shopper) Owner { return wire.Of[OwnerCase](Draft{shopper}) }

func OrderLine(id shared.OrderId, lineIndex int) Owner {
	return wire.Of[OwnerCase](OrderLineRef{id, lineIndex})
}

// IsDraft reports whether the artwork is not attached to an order yet.
func IsDraft(o Owner) bool { _, ok := o.V.(Draft); return ok }

// StoredFile is a verified object in blob storage: its format is the one detected from the content. It never holds a
// URL; download links are derived from the key.
type StoredFile struct {
	Key    shared.BlobKey      `json:"key"`
	Format shared.FileFormat   `json:"format"`
	Size   shared.ByteSize     `json:"size"`
	Sha256 shared.Sha256Digest `json:"sha256"`
}

// AssetFileMetadata describes the files of one revision: the print original and an optional lightweight preview.
type AssetFileMetadata struct {
	FileName shared.NonEmptyString `json:"fileName"`
	Original StoredFile            `json:"original"`
	Preview  *StoredFile           `json:"preview,omitzero"`
}

// PreviewOrOriginal is what to show as a thumbnail.
func (f AssetFileMetadata) PreviewOrOriginal() StoredFile {
	if f.Preview != nil {
		return *f.Preview
	}
	return f.Original
}

func (f AssetFileMetadata) StoredFiles() []StoredFile {
	if f.Preview != nil {
		return []StoredFile{f.Original, *f.Preview}
	}
	return []StoredFile{f.Original}
}

// Status is where a submission stands in the review.
type Status = wire.Sum[StatusCase]

type StatusCase interface{ status() }

type (
	StatusUploaded         struct{}
	StatusPreflightPassed  struct{}
	StatusPreflightFailed  struct{}
	StatusChangesRequested struct {
		Notes shared.NonEmptyString `json:"notes"`
	}
	StatusOperatorApproved struct {
		ApprovedBy shared.EmployeeId `json:"approvedBy"`
		ApprovedAt shared.Instant    `json:"approvedAt"`
	}
	StatusRejected struct {
		Reason shared.NonEmptyString `json:"reason"`
	}
)

func (StatusUploaded) status()         {}
func (StatusPreflightPassed) status()  {}
func (StatusPreflightFailed) status()  {}
func (StatusChangesRequested) status() {}
func (StatusOperatorApproved) status() {}
func (StatusRejected) status()         {}

var _ = wire.Register(
	wire.Case[StatusUploaded, StatusCase]("Uploaded"),
	wire.Case[StatusPreflightPassed, StatusCase]("PreflightPassed"),
	wire.Case[StatusPreflightFailed, StatusCase]("PreflightFailed"),
	wire.Case[StatusChangesRequested, StatusCase]("ChangesRequested"),
	wire.Case[StatusOperatorApproved, StatusCase]("OperatorApproved"),
	wire.Case[StatusRejected, StatusCase]("Rejected"),
)

// Source is where an artwork came from.
type Source = wire.Sum[SourceCase]

type SourceCase interface{ source() }

type (
	CustomerUpload struct{}
	// DesignStudio artwork was made in the design editor. Its file is only a low-resolution proof; the print PDF is
	// generated from the snapshot frozen at checkout.
	DesignStudio struct {
		DesignId   shared.DesignId          `json:"designId"`
		SnapshotId *shared.DesignSnapshotId `json:"snapshotId,omitzero"`
	}
)

func (CustomerUpload) source() {}
func (DesignStudio) source()   {}

var _ = wire.Register(
	wire.Case[CustomerUpload, SourceCase]("CustomerUpload"),
	wire.Case[DesignStudio, SourceCase]("DesignStudio"),
)

type Revision struct {
	RevisionNumber int                `json:"revisionNumber"`
	File           AssetFileMetadata  `json:"file"`
	ExtractedSpecs ExtractedFileSpecs `json:"extractedSpecs"`
	Preflight      *PreflightReport   `json:"preflight,omitzero"`
	UploadedAt     shared.Instant     `json:"uploadedAt"`
}

// Submission is the aggregate behind [SubmissionView]. It is public only so that demo data can be decoded and handed to
// an adapter; other contexts work with views. Submissions are immutable: every change makes a new one.
type Submission struct {
	Id           shared.ArtworkId        `json:"id"`
	Owner        Owner                   `json:"owner"`
	ComponentKey shared.ComponentKey     `json:"componentKey"`
	VersionIndex int                     `json:"versionIndex"`
	Status       Status                  `json:"status"`
	Revisions    wire.NonEmpty[Revision] `json:"revisions"` // oldest first
	Source       Source                  `json:"source" wire:"default"`
}

func (s *Submission) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Submission
	v := plain{Source: Source{V: CustomerUpload{}}}
	if err := json.UnmarshalDecode(dec, &v); err != nil {
		return err
	}
	*s = Submission(v)
	return nil
}

func (s *Submission) Latest() *Revision { return &s.Revisions[len(s.Revisions)-1] }

// SubmissionView is an artwork as other contexts and clients see it.
type SubmissionView struct {
	Id             shared.ArtworkId    `json:"id"`
	Owner          Owner               `json:"owner"`
	ComponentKey   shared.ComponentKey `json:"componentKey"`
	VersionIndex   int                 `json:"versionIndex"`
	Status         Status              `json:"status"`
	LatestRevision Revision            `json:"latestRevision"`
	RevisionCount  int                 `json:"revisionCount"`
	Revisions      []Revision          `json:"revisions"`
	CreatedAt      shared.Instant      `json:"createdAt" wire:"default"`
	Source         Source              `json:"source" wire:"default"`
}

func (v *SubmissionView) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain SubmissionView
	d := plain{CreatedAt: shared.InstantOf(time.Unix(0, 0)), Source: Source{V: CustomerUpload{}}}
	if err := json.UnmarshalDecode(dec, &d); err != nil {
		return err
	}
	*v = SubmissionView(d)
	return nil
}

// AllRevisions falls back to the latest revision for a view without the history.
func (v *SubmissionView) AllRevisions() []Revision {
	if len(v.Revisions) == 0 {
		return []Revision{v.LatestRevision}
	}
	return v.Revisions
}
