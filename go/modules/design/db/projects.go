package db

import (
	"context"
	"fmt"

	"github.com/jackc/pgx/v5/pgconn"

	"mpbuilder/modules/design"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
	"mpbuilder/wire"
)

type projectRow struct {
	Id                 shared.DesignId
	Name               string
	OwnerKind          string
	OwnerRef           string
	Status             string
	SubmittedArtworkId *shared.ArtworkId
	SubmittedAt        *shared.Instant
	Revision           int64
	Document           design.Document
	CreatedAt          shared.Instant
	UpdatedAt          shared.Instant
}

const selectProjects = `
	SELECT id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, revision, document, created_at,
	       updated_at
	FROM design.projects`

func (r projectRow) toDomain() (*design.Project, error) {
	p := &design.Project{
		Id: r.Id, Name: r.Name, Document: r.Document, Revision: r.Revision, CreatedAt: r.CreatedAt, UpdatedAt: r.UpdatedAt,
	}
	switch r.OwnerKind {
	case "Guest":
		p.Owner = shared.GuestShopper(shared.GuestId(r.OwnerRef))
	case "Customer":
		p.Owner = shared.CustomerShopper(shared.CustomerId(r.OwnerRef))
	default:
		return nil, fmt.Errorf("design %s has the unknown owner kind '%s'", r.Id, r.OwnerKind)
	}
	switch r.Status {
	case "Draft":
		p.Status = wire.Of[design.StatusCase](design.Draft{})
	case "Submitted":
		// A check constraint guarantees both columns.
		p.Status = wire.Of[design.StatusCase](design.Submitted{ArtworkId: *r.SubmittedArtworkId, SubmittedAt: *r.SubmittedAt})
	case "Archived":
		p.Status = wire.Of[design.StatusCase](design.Archived{})
	default:
		return nil, fmt.Errorf("design %s has the unknown status '%s'", r.Id, r.Status)
	}
	return p, nil
}

func submission(s design.Status) (*shared.ArtworkId, *shared.Instant) {
	if v, ok := s.V.(design.Submitted); ok {
		return &v.ArtworkId, &v.SubmittedAt
	}
	return nil, nil
}

type projects struct{ db *db.Database }

func (r projects) FindById(ctx context.Context, id shared.DesignId) (*design.Project, error) {
	row, err := db.Row[projectRow](ctx, r.db, selectProjects+" WHERE id = $1", id)
	if row == nil || err != nil {
		return nil, err
	}
	return row.toDomain()
}

func (r projects) FindByOwner(ctx context.Context, owner shared.Shopper) ([]*design.Project, error) {
	rows, err := db.Rows[projectRow](ctx, r.db, selectProjects+`
		WHERE owner_kind = $1 AND owner_ref = $2 ORDER BY updated_at DESC, id COLLATE "C" DESC`,
		owner.CaseName(), shared.ShopperRef(owner))
	if err != nil {
		return nil, err
	}
	found := make([]*design.Project, len(rows))
	for i, row := range rows {
		if found[i], err = row.toDomain(); err != nil {
			return nil, err
		}
	}
	return found, nil
}

func (r projects) Insert(ctx context.Context, p *design.Project) (bool, error) {
	artworkId, submittedAt := submission(p.Status)
	return changed(r.db.Exec(ctx, `
		INSERT INTO design.projects
		  (id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, revision, document, created_at,
		   updated_at)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
		ON CONFLICT (id) DO NOTHING`,
		p.Id, p.Name, p.Owner.CaseName(), shared.ShopperRef(p.Owner), p.Status.CaseName(), artworkId, submittedAt,
		p.Revision, p.Document, p.CreatedAt, p.UpdatedAt))
}

func (r projects) Replace(ctx context.Context, old, next *design.Project) (bool, error) {
	artworkId, submittedAt := submission(next.Status)
	return changed(r.db.Exec(ctx, `
		UPDATE design.projects
		SET name = $4, owner_kind = $5, owner_ref = $6, status = $7, submitted_artwork_id = $8, submitted_at = $9,
		    revision = $10, document = $11, updated_at = $12
		WHERE id = $1 AND revision = $2 AND status = $3`,
		old.Id, old.Revision, old.Status.CaseName(), next.Name, next.Owner.CaseName(), shared.ShopperRef(next.Owner),
		next.Status.CaseName(), artworkId, submittedAt, next.Revision, next.Document, next.UpdatedAt))
}

func (r projects) Delete(ctx context.Context, old *design.Project) (bool, error) {
	return changed(r.db.Exec(ctx, "DELETE FROM design.projects WHERE id = $1 AND revision = $2 AND status = $3",
		old.Id, old.Revision, old.Status.CaseName()))
}

func changed(tag pgconn.CommandTag, err error) (bool, error) { return tag.RowsAffected() > 0, err }

func (r projects) TransferOwner(ctx context.Context, from, to shared.Shopper, now shared.Instant) (int, error) {
	tag, err := r.db.Exec(ctx, `
		UPDATE design.projects
		SET owner_kind = $3, owner_ref = $4, revision = revision + 1, updated_at = $5
		WHERE owner_kind = $1 AND owner_ref = $2`,
		from.CaseName(), shared.ShopperRef(from), to.CaseName(), shared.ShopperRef(to), now)
	return int(tag.RowsAffected()), err
}

type snapshotRow struct {
	Id             shared.DesignSnapshotId
	DesignId       shared.DesignId
	SourceRevision int64
	Name           string
	Document       design.Document
	OrderId        shared.OrderId
	LineIndex      int
	ComponentKey   shared.ComponentKey
	ArtworkId      shared.ArtworkId
	CreatedAt      shared.Instant
}

const selectSnapshots = `
	SELECT id, design_id, source_revision, name, document, order_id, line_index, component_key, artwork_id, created_at
	FROM design.snapshots`

type snapshots struct{ db *db.Database }

func (r snapshots) Insert(ctx context.Context, s *design.Snapshot) error {
	_, err := r.db.Exec(ctx, `
		INSERT INTO design.snapshots
		  (id, design_id, source_revision, name, document, order_id, line_index, component_key, artwork_id, created_at)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)`,
		s.Id, s.DesignId, s.SourceRevision, s.Name, s.Document, s.OrderId, s.LineIndex, s.ComponentKey, s.ArtworkId, s.CreatedAt)
	return err
}

func (r snapshots) FindById(ctx context.Context, id shared.DesignSnapshotId) (*design.Snapshot, error) {
	row, err := db.Row[snapshotRow](ctx, r.db, selectSnapshots+" WHERE id = $1", id)
	return (*design.Snapshot)(row), err
}

func (r snapshots) FindByOrder(ctx context.Context, orderId shared.OrderId) ([]*design.Snapshot, error) {
	rows, err := db.Rows[snapshotRow](ctx, r.db, selectSnapshots+`
		WHERE order_id = $1 ORDER BY line_index, created_at, id COLLATE "C"`, orderId)
	found := make([]*design.Snapshot, len(rows))
	for i := range rows {
		found[i] = (*design.Snapshot)(&rows[i])
	}
	return found, err
}
