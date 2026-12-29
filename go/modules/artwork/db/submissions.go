package db

import (
	"context"
	"fmt"

	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/artwork"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

// submissionRow is one revision with its submission.
type submissionRow struct {
	Id               shared.ArtworkId
	OwnerKind        string
	OwnerRef         string
	OwnerLineIndex   *int
	ComponentKey     shared.ComponentKey
	VersionIndex     int
	Status           string
	StatusNote       *shared.NonEmptyString
	ApprovedBy       *shared.EmployeeId
	ApprovedAt       *shared.Instant
	SourceKind       string
	DesignId         *shared.DesignId
	DesignSnapshotId *shared.DesignSnapshotId

	RevisionNumber             int
	FileName                   shared.NonEmptyString
	OriginalKey                shared.BlobKey
	OriginalFormat             shared.FileFormat
	OriginalSize               int64
	OriginalSha256             shared.Sha256Digest
	PreviewKey                 *shared.BlobKey
	PreviewFormat              *shared.FileFormat
	PreviewSize                *int64
	PreviewSha256              *shared.Sha256Digest
	ResolutionDpi              int
	TrimWidthMm                shared.PositiveMm
	TrimHeightMm               shared.PositiveMm
	BleedMm                    shared.NonNegativeMm
	ColorSpace                 artwork.ColorSpace
	PageCount                  int
	FontsEmbedded              bool
	HasUnflattenedTransparency bool
	PreflightEvaluatedAt       *shared.Instant
	UploadedAt                 shared.Instant
	Checks                     []artwork.PreflightCheckResult
}

// One statement, so that status and revisions are of the same moment. The left join makes a submission without revisions
// fail to scan instead of vanish. The checks are built in the JSON form of PreflightCheckResult.
const selectSubmissions = `
	SELECT s.id, s.owner_kind, s.owner_ref, s.owner_line_index, s.component_key, s.version_index, s.status,
	       s.status_note, s.approved_by, s.approved_at, s.source_kind, s.design_id, s.design_snapshot_id,
	       r.revision_number, r.file_name, r.original_key, r.original_format, r.original_size, r.original_sha256,
	       r.preview_key, r.preview_format, r.preview_size, r.preview_sha256, r.resolution_dpi, r.trim_width_mm,
	       r.trim_height_mm, r.bleed_mm, r.color_space, r.page_count, r.fonts_embedded,
	       r.has_unflattened_transparency, r.preflight_evaluated_at, r.uploaded_at,
	       (SELECT jsonb_agg(jsonb_build_object('kind', c.kind, 'outcome', jsonb_build_object(c.outcome,
	                           jsonb_strip_nulls(jsonb_build_object('detail', c.detail)))) ORDER BY c.position)
	        FROM artwork.preflight_checks c
	        WHERE c.artwork_id = r.artwork_id AND c.revision_number = r.revision_number) AS checks
	FROM artwork.submissions s LEFT JOIN artwork.revisions r ON r.artwork_id = s.id`

func (r *submissionRow) owner() artwork.Owner {
	switch r.OwnerKind {
	case "OrderLineRef":
		return artwork.OrderLine(shared.OrderId(r.OwnerRef), *r.OwnerLineIndex)
	case "Customer":
		return artwork.DraftOf(shared.CustomerShopper(shared.CustomerId(r.OwnerRef)))
	}
	return artwork.DraftOf(shared.GuestShopper(shared.GuestId(r.OwnerRef)))
}

// Check constraints guarantee the columns that belong to a status or source.
func (r *submissionRow) status() artwork.StatusCase {
	switch r.Status {
	case "PreflightPassed":
		return artwork.StatusPreflightPassed{}
	case "PreflightFailed":
		return artwork.StatusPreflightFailed{}
	case "ChangesRequested":
		return artwork.StatusChangesRequested{Notes: *r.StatusNote}
	case "OperatorApproved":
		return artwork.StatusOperatorApproved{ApprovedBy: *r.ApprovedBy, ApprovedAt: *r.ApprovedAt}
	case "Rejected":
		return artwork.StatusRejected{Reason: *r.StatusNote}
	}
	return artwork.StatusUploaded{}
}

func (r *submissionRow) submission() *artwork.Submission {
	source := artwork.Source{V: artwork.CustomerUpload{}}
	if r.SourceKind == "DesignStudio" {
		source.V = artwork.DesignStudio{DesignId: *r.DesignId, SnapshotId: r.DesignSnapshotId}
	}
	return &artwork.Submission{
		Id: r.Id, Owner: r.owner(), ComponentKey: r.ComponentKey, VersionIndex: r.VersionIndex,
		Status: artwork.Status{V: r.status()}, Source: source,
	}
}

func (r *submissionRow) revision() artwork.Revision {
	revision := artwork.Revision{
		RevisionNumber: r.RevisionNumber,
		File: artwork.AssetFileMetadata{
			FileName: r.FileName,
			Original: artwork.StoredFile{
				Key: r.OriginalKey, Format: r.OriginalFormat, Size: shared.ByteSize(r.OriginalSize), Sha256: r.OriginalSha256,
			},
		},
		ExtractedSpecs: artwork.ExtractedFileSpecs{
			ResolutionDpi:              r.ResolutionDpi,
			TrimSize:                   shared.Dimension2D{Width: r.TrimWidthMm, Height: r.TrimHeightMm},
			Bleed:                      r.BleedMm,
			ColorSpace:                 r.ColorSpace,
			PageCount:                  r.PageCount,
			FontsEmbedded:              r.FontsEmbedded,
			HasUnflattenedTransparency: r.HasUnflattenedTransparency,
		},
		UploadedAt: r.UploadedAt,
	}
	if r.PreviewKey != nil {
		revision.File.Preview = &artwork.StoredFile{
			Key: *r.PreviewKey, Format: *r.PreviewFormat, Size: shared.ByteSize(*r.PreviewSize), Sha256: *r.PreviewSha256,
		}
	}
	if r.PreflightEvaluatedAt != nil {
		revision.Preflight = &artwork.PreflightReport{Checks: r.Checks, EvaluatedAt: *r.PreflightEvaluatedAt}
	}
	return revision
}

type submissions struct{ db *db.Database }

func (s submissions) load(ctx context.Context, w db.Where) ([]*artwork.Submission, error) {
	rows, err := db.Rows[submissionRow](ctx, s.db, selectSubmissions+w.Sql()+" ORDER BY s.id, r.revision_number", w.Args...)
	if err != nil {
		return nil, err
	}
	var found []*artwork.Submission
	for i := range rows {
		if i == 0 || rows[i].Id != rows[i-1].Id {
			found = append(found, rows[i].submission())
		}
		last := found[len(found)-1]
		last.Revisions = append(last.Revisions, rows[i].revision())
	}
	return found, nil
}

func (s submissions) FindById(ctx context.Context, id shared.ArtworkId) (*artwork.Submission, error) {
	var w db.Where
	w.And("s.id = ?", id)
	found, err := s.load(ctx, w)
	if err != nil || len(found) == 0 {
		return nil, err
	}
	return found[0], nil
}

func (s submissions) FindByOwner(ctx context.Context, owner artwork.Owner) ([]*artwork.Submission, error) {
	kind, ref, line := ownerColumns(owner)
	var w db.Where
	w.And("s.owner_kind = ? AND s.owner_ref = ?", kind, ref)
	if line != nil {
		w.And("s.owner_line_index = ?", *line)
	}
	return s.load(ctx, w)
}

func ownerColumns(owner artwork.Owner) (kind, ref string, line *int) {
	switch o := owner.V.(type) {
	case artwork.Draft:
		return o.Shopper.CaseName(), shared.ShopperRef(o.Shopper), nil
	case artwork.OrderLineRef:
		return "OrderLineRef", string(o.OrderId), &o.LineIndex
	default:
		panic(fmt.Sprintf("unknown artwork owner %T", o))
	}
}

func (s submissions) Save(ctx context.Context, sub *artwork.Submission) error {
	return s.saveAll(ctx, sub)
}

func (s submissions) saveAll(ctx context.Context, subs ...*artwork.Submission) error {
	b := &pgx.Batch{}
	for _, sub := range subs {
		queueAll(b, sub)
	}
	return s.db.Tx(ctx, func(tx pgx.Tx) error { return tx.SendBatch(ctx, b).Close() })
}

func queueAll(b *pgx.Batch, sub *artwork.Submission) {
	queueSubmission(b, sub)
	for i := range sub.Revisions {
		queueRevision(b, sub.Id, &sub.Revisions[i])
	}
	b.Queue("DELETE FROM artwork.preflight_checks WHERE artwork_id = $1", sub.Id)
	for _, r := range sub.Revisions {
		if r.Preflight != nil {
			for i, check := range r.Preflight.Checks {
				queueCheck(b, sub.Id, r.RevisionNumber, i, check)
			}
		}
	}
}

func queueSubmission(b *pgx.Batch, sub *artwork.Submission) {
	kind, ref, line := ownerColumns(sub.Owner)
	var note *shared.NonEmptyString
	var approvedBy *shared.EmployeeId
	var approvedAt *shared.Instant
	switch status := sub.Status.V.(type) {
	case artwork.StatusChangesRequested:
		note = &status.Notes
	case artwork.StatusRejected:
		note = &status.Reason
	case artwork.StatusOperatorApproved:
		approvedBy, approvedAt = &status.ApprovedBy, &status.ApprovedAt
	}
	var designId *shared.DesignId
	var snapshotId *shared.DesignSnapshotId
	if studio, ok := sub.Source.V.(artwork.DesignStudio); ok {
		designId, snapshotId = &studio.DesignId, studio.SnapshotId
	}
	b.Queue(`
		INSERT INTO artwork.submissions
		  (id, owner_kind, owner_ref, owner_line_index, component_key, version_index, status, status_note,
		   approved_by, approved_at, source_kind, design_id, design_snapshot_id)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13)
		ON CONFLICT (id) DO UPDATE SET
		  owner_kind = EXCLUDED.owner_kind, owner_ref = EXCLUDED.owner_ref,
		  owner_line_index = EXCLUDED.owner_line_index, component_key = EXCLUDED.component_key,
		  version_index = EXCLUDED.version_index, status = EXCLUDED.status, status_note = EXCLUDED.status_note,
		  approved_by = EXCLUDED.approved_by, approved_at = EXCLUDED.approved_at,
		  source_kind = EXCLUDED.source_kind, design_id = EXCLUDED.design_id,
		  design_snapshot_id = EXCLUDED.design_snapshot_id, updated_at = now()`,
		sub.Id, kind, ref, line, sub.ComponentKey, sub.VersionIndex, sub.Status.CaseName(), note,
		approvedBy, approvedAt, sub.Source.CaseName(), designId, snapshotId)
}

// queueRevision only updates the preflight of a revision that exists: the rest of it never changes.
func queueRevision(b *pgx.Batch, id shared.ArtworkId, r *artwork.Revision) {
	original, specs := r.File.Original, r.ExtractedSpecs
	var key *shared.BlobKey
	var format *shared.FileFormat
	var size *int64
	var sha *shared.Sha256Digest
	if p := r.File.Preview; p != nil {
		key, format, size, sha = &p.Key, &p.Format, shared.Ptr(int64(p.Size)), &p.Sha256
	}
	var evaluatedAt *shared.Instant
	if r.Preflight != nil {
		evaluatedAt = &r.Preflight.EvaluatedAt
	}
	b.Queue(`
		INSERT INTO artwork.revisions
		  (artwork_id, revision_number, file_name, original_key, original_format, original_size, original_sha256,
		   preview_key, preview_format, preview_size, preview_sha256, resolution_dpi, trim_width_mm, trim_height_mm,
		   bleed_mm, color_space, page_count, fonts_embedded, has_unflattened_transparency, preflight_evaluated_at,
		   uploaded_at)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17, $18, $19, $20, $21)
		ON CONFLICT (artwork_id, revision_number) DO UPDATE SET
		  preflight_evaluated_at = EXCLUDED.preflight_evaluated_at`,
		id, r.RevisionNumber, r.File.FileName, original.Key, original.Format, int64(original.Size), original.Sha256,
		key, format, size, sha, specs.ResolutionDpi, specs.TrimSize.Width, specs.TrimSize.Height,
		specs.Bleed, specs.ColorSpace, specs.PageCount, specs.FontsEmbedded, specs.HasUnflattenedTransparency, evaluatedAt,
		r.UploadedAt)
}

func queueCheck(b *pgx.Batch, id shared.ArtworkId, revision, position int, check artwork.PreflightCheckResult) {
	var detail *string
	switch outcome := check.Outcome.V.(type) {
	case artwork.OutcomeWarning:
		detail = &outcome.Detail
	case artwork.OutcomeFailed:
		detail = &outcome.Detail
	}
	b.Queue(`
		INSERT INTO artwork.preflight_checks (artwork_id, revision_number, position, kind, outcome, detail)
		VALUES ($1, $2, $3, $4, $5, $6)`,
		id, revision, position, check.Kind, check.Outcome.CaseName(), detail)
}

func (s submissions) Delete(ctx context.Context, id shared.ArtworkId) error {
	_, err := s.db.Exec(ctx, "DELETE FROM artwork.submissions WHERE id = $1", id)
	return err
}
