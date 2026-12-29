package db

import (
	"cmp"
	"context"
	"fmt"
	"slices"

	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/design"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

type outputRow struct {
	Id                     design.ProductionOutputId
	SnapshotId             shared.DesignSnapshotId
	OrderId                shared.OrderId
	LineIndex              int
	ComponentKey           shared.ComponentKey
	ArtworkId              shared.ArtworkId
	ProfileId              design.ProductionProfileId
	ProfileName            string
	RipProvider            design.RipProvider
	Packaging              design.OutputPackaging
	IncludeWhiteUnderprint bool
	Status                 string
	FailureReason          *string
	RequestedBy            *shared.EmployeeId
	CreatedAt              shared.Instant
	CompletedAt            *shared.Instant
}

const outputColumns = `
	id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id, profile_name, rip_provider, packaging,
	include_white_underprint, status, failure_reason, requested_by, created_at, completed_at`

func (r outputRow) toDomain(files []design.ProductionFile) (*design.ProductionOutput, error) {
	var status design.ProductionOutputStatusCase
	switch r.Status {
	case "Queued":
		status = design.Queued{}
	case "Generating":
		status = design.Generating{}
	case "Ready":
		status = design.Ready{}
	case "Failed":
		status = design.Failed{Reason: *r.FailureReason} // guaranteed by a check constraint
	default:
		return nil, fmt.Errorf("production output %s has the unknown status '%s'", r.Id, r.Status)
	}
	return &design.ProductionOutput{
		Id:                     r.Id,
		SnapshotId:             r.SnapshotId,
		OrderId:                r.OrderId,
		LineIndex:              r.LineIndex,
		ComponentKey:           r.ComponentKey,
		ArtworkId:              r.ArtworkId,
		ProfileId:              r.ProfileId,
		ProfileName:            r.ProfileName,
		RipProvider:            r.RipProvider,
		Packaging:              r.Packaging,
		Status:                 wire.Of(status),
		Files:                  files,
		RequestedBy:            r.RequestedBy,
		CreatedAt:              r.CreatedAt,
		CompletedAt:            r.CompletedAt,
		IncludeWhiteUnderprint: r.IncludeWhiteUnderprint,
	}, nil
}

type fileRow struct {
	OutputId design.ProductionOutputId
	Role     design.ProductionFileRole
	FileName shared.NonEmptyString
	BlobKey  shared.BlobKey
	Format   shared.FileFormat
	Size     shared.ByteSize `db:"size_bytes"`
	Sha256   shared.Sha256Digest
}

type outputs struct{ db *db.Database }

func (r outputs) Save(ctx context.Context, o *design.ProductionOutput) error {
	var failureReason *string
	if f, ok := o.Status.V.(design.Failed); ok {
		failureReason = &f.Reason
	}
	var startedAt *shared.Instant
	if _, ok := o.Status.V.(design.Generating); ok {
		startedAt = shared.Ptr(shared.Now(ctx))
	}
	return r.db.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `
			INSERT INTO design.production_outputs AS stored
			  (id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id, profile_name, rip_provider,
			   packaging, include_white_underprint, status, failure_reason, requested_by, created_at, started_at, completed_at)
			VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17)
			ON CONFLICT (id) DO UPDATE SET
			  status = EXCLUDED.status,
			  failure_reason = EXCLUDED.failure_reason,
			  started_at = CASE EXCLUDED.status
			                 WHEN 'Queued' THEN NULL
			                 ELSE COALESCE(stored.started_at, EXCLUDED.started_at)
			               END,
			  completed_at = EXCLUDED.completed_at`,
			o.Id, o.SnapshotId, o.OrderId, o.LineIndex, o.ComponentKey, o.ArtworkId, o.ProfileId, o.ProfileName,
			o.RipProvider, o.Packaging, o.IncludeWhiteUnderprint, o.Status.CaseName(), failureReason, o.RequestedBy,
			o.CreatedAt, startedAt, o.CompletedAt); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, "DELETE FROM design.production_output_files WHERE output_id = $1", o.Id); err != nil {
			return err
		}
		for _, f := range o.Files {
			if _, err := tx.Exec(ctx, `
				INSERT INTO design.production_output_files (output_id, role, file_name, blob_key, format, size_bytes, sha256)
				VALUES ($1, $2, $3, $4, $5, $6, $7)`,
				o.Id, f.Role, f.FileName, f.BlobKey, f.Format, f.Size, f.Sha256); err != nil {
				return err
			}
		}
		return nil
	})
}

func (r outputs) FindById(ctx context.Context, id design.ProductionOutputId) (*design.ProductionOutput, error) {
	found, err := r.find(ctx, "WHERE id = $1", id)
	if err != nil || len(found) == 0 {
		return nil, err
	}
	return found[0], nil
}

func (r outputs) FindByOrder(ctx context.Context, orderId shared.OrderId) ([]*design.ProductionOutput, error) {
	return r.find(ctx, `WHERE order_id = $1 ORDER BY created_at DESC, id COLLATE "C" DESC`, orderId)
}

// find reads the files after the outputs, so a Ready output always has its files: both are stored in one transaction.
func (r outputs) find(ctx context.Context, where string, args ...any) ([]*design.ProductionOutput, error) {
	rows, err := db.Rows[outputRow](ctx, r.db, "SELECT "+outputColumns+" FROM design.production_outputs "+where, args...)
	if err != nil || len(rows) == 0 {
		return nil, err
	}
	ids := make([]design.ProductionOutputId, len(rows))
	for i, row := range rows {
		ids[i] = row.Id
	}
	fileRows, err := db.Rows[fileRow](ctx, r.db, `
		SELECT output_id, role, file_name, blob_key, format, size_bytes, sha256
		FROM design.production_output_files WHERE output_id = ANY($1) ORDER BY output_id, role`, ids)
	if err != nil {
		return nil, err
	}
	files := map[design.ProductionOutputId][]design.ProductionFile{}
	for _, f := range fileRows {
		files[f.OutputId] = append(files[f.OutputId], design.ProductionFile{
			Role: f.Role, FileName: f.FileName, BlobKey: f.BlobKey, Format: f.Format, Size: f.Size, Sha256: f.Sha256,
		})
	}
	found := make([]*design.ProductionOutput, len(rows))
	for i, row := range rows {
		if found[i], err = row.toDomain(files[row.Id]); err != nil {
			return nil, err
		}
	}
	return found, nil
}

func (r outputs) ClaimQueued(ctx context.Context, limit int) ([]*design.ProductionOutput, error) {
	rows, err := db.Rows[outputRow](ctx, r.db, `
		UPDATE design.production_outputs
		SET status = 'Generating', failure_reason = NULL, started_at = $2, completed_at = NULL
		WHERE id IN (
		  SELECT id FROM design.production_outputs
		  WHERE status = 'Queued'
		  ORDER BY created_at, id
		  FOR UPDATE SKIP LOCKED
		  LIMIT $1
		)
		RETURNING `+outputColumns, limit, shared.Now(ctx))
	if err != nil {
		return nil, err
	}
	claimed := make([]*design.ProductionOutput, len(rows))
	for i, row := range rows {
		if claimed[i], err = row.toDomain(nil); err != nil {
			return nil, err
		}
	}
	// RETURNING has no order of its own.
	slices.SortFunc(claimed, func(a, b *design.ProductionOutput) int {
		return cmp.Or(a.CreatedAt.Compare(b.CreatedAt), cmp.Compare(a.Id, b.Id))
	})
	return claimed, nil
}

func (r outputs) RequeueStaleGenerating(ctx context.Context, olderThan shared.Instant) (int, error) {
	tag, err := r.db.Exec(ctx, `
		UPDATE design.production_outputs SET status = 'Queued', started_at = NULL
		WHERE status = 'Generating' AND COALESCE(started_at, created_at) < $1`, olderThan)
	return int(tag.RowsAffected()), err
}
