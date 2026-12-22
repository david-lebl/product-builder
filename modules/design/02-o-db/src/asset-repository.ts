import { DesignAssetRecord } from '@mpb/design-core'
import type { DesignAssetRepository } from '@mpb/design-core/ports'
import type { Database } from '@mpb/platform-db'
import { Shopper } from '@mpb/shared'

type AssetRow = {
  id: string
  sha256: string
  storage_key: string
  file_name: string
  format: string
  pixel_width: number
  pixel_height: number
  size_bytes: number
  created_at: Date
}

const assetOf = (r: AssetRow): DesignAssetRecord =>
  DesignAssetRecord.parse({
    id: r.id,
    sha256: r.sha256,
    storageKey: r.storage_key,
    fileName: r.file_name,
    format: r.format,
    pixelWidth: r.pixel_width,
    pixelHeight: r.pixel_height,
    size: r.size_bytes,
    createdAt: r.created_at.toISOString(),
  })

/** Photo originals plus one `owner_assets` grant per shopper who uploaded them. */
export const createPostgresDesignAssetRepository = (db: Database): DesignAssetRepository => ({
  save: async (a, owner) => {
    const asset = {
      id: a.id,
      sha256: a.sha256,
      storage_key: a.storageKey,
      file_name: a.fileName,
      format: a.format,
      pixel_width: a.pixelWidth,
      pixel_height: a.pixelHeight,
      size_bytes: a.size,
      created_at: a.createdAt,
    }
    const grant = { owner_kind: Shopper.kind(owner), owner_ref: Shopper.ref(owner), asset_id: a.id }
    await db.tx(async sql => {
      await sql`INSERT INTO design.assets ${sql(asset)} ON CONFLICT (id) DO NOTHING`
      await sql`INSERT INTO design.owner_assets ${sql(grant)} ON CONFLICT DO NOTHING`
    })
  },

  findOwnedById: (owner, id) =>
    db.run(async sql => {
      const [row] = await sql<AssetRow[]>`
        SELECT a.* FROM design.assets a JOIN design.owner_assets oa ON oa.asset_id = a.id
        WHERE oa.owner_kind = ${Shopper.kind(owner)} AND oa.owner_ref = ${Shopper.ref(owner)} AND a.id = ${id}`
      return row && assetOf(row)
    }),

  findOwnedBySha256s: async (owner, sha256s) => {
    if (sha256s.length === 0) return []
    const rows = await db.run(
      sql => sql<AssetRow[]>`
        SELECT a.* FROM design.assets a JOIN design.owner_assets oa ON oa.asset_id = a.id
        WHERE oa.owner_kind = ${Shopper.kind(owner)} AND oa.owner_ref = ${Shopper.ref(owner)}
          AND a.sha256 = ANY(${[...sha256s]})`,
    )
    return rows.map(assetOf)
  },

  findByIds: async ids => {
    if (ids.length === 0) return {}
    const rows = await db.run(sql => sql<AssetRow[]>`SELECT * FROM design.assets WHERE id = ANY(${[...ids]})`)
    return Object.fromEntries(rows.map(r => [r.id, assetOf(r)]))
  },

  transferOwner: (from, to) =>
    db.tx(async sql => {
      const grantsOfFrom = sql`owner_kind = ${Shopper.kind(from)} AND owner_ref = ${Shopper.ref(from)}`
      await sql`
        INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id)
        SELECT ${Shopper.kind(to)}, ${Shopper.ref(to)}, asset_id FROM design.owner_assets WHERE ${grantsOfFrom}
        ON CONFLICT DO NOTHING`
      const moved = await sql`DELETE FROM design.owner_assets WHERE ${grantsOfFrom}`
      return moved.count
    }),
})
