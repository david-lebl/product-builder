package db

import (
	"context"

	"github.com/jackc/pgx/v5"

	"mpbuilder/modules/design"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
)

type assetRow struct {
	Id          design.AssetId
	Sha256      shared.Sha256Digest
	StorageKey  shared.BlobKey
	FileName    shared.NonEmptyString
	Format      shared.FileFormat
	PixelWidth  int
	PixelHeight int
	Size        shared.ByteSize `db:"size_bytes"`
	CreatedAt   shared.Instant
}

const (
	selectAssets = `
		SELECT a.id, a.sha256, a.storage_key, a.file_name, a.format, a.pixel_width, a.pixel_height, a.size_bytes, a.created_at
		FROM design.assets a`
	selectOwnedAssets = selectAssets + `
		JOIN design.owner_assets o ON o.asset_id = a.id
		WHERE o.owner_kind = $1 AND o.owner_ref = $2`
)

type assets struct{ db *db.Database }

func (r assets) Save(ctx context.Context, a *design.AssetRecord, owner shared.Shopper) error {
	return r.db.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `
			INSERT INTO design.assets
			  (id, sha256, storage_key, file_name, format, pixel_width, pixel_height, size_bytes, created_at)
			VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
			ON CONFLICT (id) DO NOTHING`,
			a.Id, a.Sha256, a.StorageKey, a.FileName, a.Format, a.PixelWidth, a.PixelHeight, a.Size, a.CreatedAt); err != nil {
			return err
		}
		_, err := tx.Exec(ctx, `
			INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id) VALUES ($1, $2, $3)
			ON CONFLICT (owner_kind, owner_ref, asset_id) DO NOTHING`,
			owner.CaseName(), shared.ShopperRef(owner), a.Id)
		return err
	})
}

func (r assets) FindOwnedById(ctx context.Context, owner shared.Shopper, id design.AssetId) (*design.AssetRecord, error) {
	row, err := db.Row[assetRow](ctx, r.db, selectOwnedAssets+" AND a.id = $3", owner.CaseName(), shared.ShopperRef(owner), id)
	return (*design.AssetRecord)(row), err
}

func (r assets) FindOwnedBySha256s(ctx context.Context, owner shared.Shopper, sha256s []shared.Sha256Digest) ([]design.AssetRecord, error) {
	rows, err := db.Rows[assetRow](ctx, r.db, selectOwnedAssets+" AND a.sha256 = ANY($3)",
		owner.CaseName(), shared.ShopperRef(owner), sha256s)
	return records(rows), err
}

func (r assets) FindByIds(ctx context.Context, ids []design.AssetId) ([]design.AssetRecord, error) {
	if len(ids) == 0 {
		return nil, nil
	}
	rows, err := db.Rows[assetRow](ctx, r.db, selectAssets+" WHERE a.id = ANY($1)", ids)
	return records(rows), err
}

func records(rows []assetRow) []design.AssetRecord {
	out := make([]design.AssetRecord, len(rows))
	for i, row := range rows {
		out[i] = design.AssetRecord(row)
	}
	return out
}

// TransferOwner is one statement, so a photo granted to from at the same time is either moved or kept.
func (r assets) TransferOwner(ctx context.Context, from, to shared.Shopper) (int, error) {
	moved, err := db.Scalar[int](ctx, r.db, `
		WITH moved AS (
		  DELETE FROM design.owner_assets WHERE owner_kind = $1 AND owner_ref = $2 RETURNING asset_id
		), granted AS (
		  INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id)
		  SELECT $3, $4, asset_id FROM moved
		  ON CONFLICT (owner_kind, owner_ref, asset_id) DO NOTHING
		)
		SELECT count(*) FROM moved`,
		from.CaseName(), shared.ShopperRef(from), to.CaseName(), shared.ShopperRef(to))
	if err != nil {
		return 0, err
	}
	return *moved, nil
}
