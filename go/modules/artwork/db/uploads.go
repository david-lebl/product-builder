package db

import (
	"context"
	"fmt"

	"mpbuilder/modules/artwork"
	"mpbuilder/modules/artwork/internal/core"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

type stagedUploadRow struct {
	Id             artwork.UploadId
	OwnerKind      string
	OwnerRef       string
	Purpose        artwork.UploadPurpose
	FileName       shared.NonEmptyString
	DeclaredSize   int64
	PartSize       *shared.ByteSize // NULL for a direct upload
	State          string
	NextPart       *artwork.PartNumber
	VerifiedFormat *shared.FileFormat
	VerifiedSize   *shared.ByteSize
	VerifiedSha256 *shared.Sha256Digest
	CreatedAt      shared.Instant
	ExpiresAt      shared.Instant
}

const selectUploads = `
	SELECT id, owner_kind, owner_ref, purpose, file_name, declared_size, part_size, state, next_part, verified_format,
	       verified_size, verified_sha256, created_at, expires_at
	FROM artwork.staged_uploads`

func (r *stagedUploadRow) toDomain() core.StagedUpload {
	u := core.StagedUpload{
		Id: r.Id, Purpose: r.Purpose, FileName: r.FileName, DeclaredSize: shared.ByteSize(r.DeclaredSize),
		PartSize: r.PartSize, CreatedAt: r.CreatedAt, ExpiresAt: r.ExpiresAt,
	}
	switch r.OwnerKind {
	case "Staff":
		u.Owner = artwork.ByStaff(shared.EmployeeId(r.OwnerRef))
	case "Customer":
		u.Owner = artwork.ByShopper(shared.CustomerShopper(shared.CustomerId(r.OwnerRef)))
	default:
		u.Owner = artwork.ByShopper(shared.GuestShopper(shared.GuestId(r.OwnerRef)))
	}
	if r.State == "Receiving" {
		u.State = core.Receiving{Next: *r.NextPart}
		return u
	}
	content := shared.VerifiedContent{Format: *r.VerifiedFormat, Size: *r.VerifiedSize, Sha256: *r.VerifiedSha256}
	u.State = core.Received{Content: content}
	if r.State == "Claiming" {
		u.State = core.Claiming{Content: content}
	}
	return u
}

func uploadOwnerColumns(owner artwork.UploadOwner) (kind, ref string) {
	switch o := owner.V.(type) {
	case artwork.ShopperUploads:
		return o.Shopper.CaseName(), shared.ShopperRef(o.Shopper)
	case artwork.StaffUploads:
		return "Staff", string(o.Employee)
	default:
		panic(fmt.Sprintf("unknown upload owner %T", o))
	}
}

// stateColumns are state, next_part, verified_format, verified_size and verified_sha256.
func stateColumns(state core.UploadState) []any {
	verified := func(name string, c shared.VerifiedContent) []any {
		return []any{name, nil, c.Format, int64(c.Size), c.Sha256}
	}
	switch s := state.(type) {
	case core.Receiving:
		return []any{"Receiving", int(s.Next), nil, nil, nil}
	case core.Received:
		return verified("Received", s.Content)
	case core.Claiming:
		return verified("Claiming", s.Content)
	default:
		panic(fmt.Sprintf("unknown upload state %T", s))
	}
}

type stagedUploads struct{ db *db.Database }

func (r stagedUploads) Insert(ctx context.Context, u core.StagedUpload) error {
	kind, ref := uploadOwnerColumns(u.Owner)
	transfer := "ThroughApi"
	if u.PartSize == nil {
		transfer = "Direct"
	}
	args := append([]any{
		u.Id, kind, ref, u.Purpose, u.FileName, int64(u.DeclaredSize), transfer, (*int64)(u.PartSize), u.CreatedAt, u.ExpiresAt,
	}, stateColumns(u.State)...)
	_, err := r.db.Exec(ctx, `
		INSERT INTO artwork.staged_uploads
		  (id, owner_kind, owner_ref, purpose, file_name, declared_size, transfer, part_size, created_at, expires_at,
		   state, next_part, verified_format, verified_size, verified_sha256)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15)`, args...)
	return err
}

func (r stagedUploads) Transition(ctx context.Context, id artwork.UploadId, from, to core.UploadState) (bool, error) {
	args := append(append([]any{id}, stateColumns(from)...), stateColumns(to)...)
	tag, err := r.db.Exec(ctx, `
		UPDATE artwork.staged_uploads
		SET state = $7, next_part = $8, verified_format = $9, verified_size = $10, verified_sha256 = $11
		WHERE id = $1 AND state = $2
		  AND next_part IS NOT DISTINCT FROM $3
		  AND verified_format IS NOT DISTINCT FROM $4
		  AND verified_size IS NOT DISTINCT FROM $5
		  AND verified_sha256 IS NOT DISTINCT FROM $6`, args...)
	return tag.RowsAffected() > 0, err
}

func (r stagedUploads) Find(ctx context.Context, id artwork.UploadId) (*core.StagedUpload, error) {
	row, err := db.Row[stagedUploadRow](ctx, r.db, selectUploads+" WHERE id = $1", id)
	if row == nil || err != nil {
		return nil, err
	}
	return shared.Ptr(row.toDomain()), nil
}

func (r stagedUploads) Remove(ctx context.Context, id artwork.UploadId) (bool, error) {
	tag, err := r.db.Exec(ctx, "DELETE FROM artwork.staged_uploads WHERE id = $1", id)
	return tag.RowsAffected() > 0, err
}

func (r stagedUploads) Expired(ctx context.Context, now shared.Instant) ([]core.StagedUpload, error) {
	rows, err := db.Rows[stagedUploadRow](ctx, r.db, selectUploads+" WHERE expires_at <= $1 ORDER BY expires_at", now)
	if err != nil {
		return nil, err
	}
	uploads := make([]core.StagedUpload, len(rows))
	for i := range rows {
		uploads[i] = rows[i].toDomain()
	}
	return uploads, nil
}

func (r stagedUploads) CountOpen(ctx context.Context, owner artwork.UploadOwner, now shared.Instant) (int, error) {
	kind, ref := uploadOwnerColumns(owner)
	var n int
	err := r.db.QueryRow(ctx, `
		SELECT count(*) FROM artwork.staged_uploads WHERE owner_kind = $1 AND owner_ref = $2 AND expires_at > $3`,
		kind, ref, now).Scan(&n)
	return n, err
}

func (r stagedUploads) TransferOwner(ctx context.Context, from, to artwork.UploadOwner) (int, error) {
	fromKind, fromRef := uploadOwnerColumns(from)
	toKind, toRef := uploadOwnerColumns(to)
	tag, err := r.db.Exec(ctx, `
		UPDATE artwork.staged_uploads SET owner_kind = $3, owner_ref = $4 WHERE owner_kind = $1 AND owner_ref = $2`,
		fromKind, fromRef, toKind, toRef)
	return int(tag.RowsAffected()), err
}
