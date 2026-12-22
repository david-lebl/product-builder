import { ProductionFile, ProductionOutput } from '@mpb/design-core'
import type { ProductionOutputRepository } from '@mpb/design-core/ports'
import type { Database, Sql } from '@mpb/platform-db'

type OutputRow = {
  id: string
  snapshot_id: string
  order_id: string
  line_index: number
  component_key: string
  artwork_id: string
  profile_id: string
  profile_name: string
  rip_provider: string
  packaging: string
  include_white_underprint: boolean
  status: string
  failure_reason: string | null
  requested_by: string | null
  created_at: Date
  completed_at: Date | null
}

type FileRow = {
  output_id: string
  role: string
  file_name: string
  blob_key: string
  format: string
  size_bytes: number
  sha256: string
}

const fileOf = (r: FileRow): ProductionFile =>
  ProductionFile.parse({
    role: r.role,
    fileName: r.file_name,
    blobKey: r.blob_key,
    format: r.format,
    size: r.size_bytes,
    sha256: r.sha256,
  })

const outputOf = (r: OutputRow, files: readonly FileRow[]): ProductionOutput => ({
  ...ProductionOutput.parse({
    id: r.id,
    snapshotId: r.snapshot_id,
    orderId: r.order_id,
    lineIndex: r.line_index,
    componentKey: r.component_key,
    artworkId: r.artwork_id,
    profileId: r.profile_id,
    profileName: r.profile_name,
    ripProvider: r.rip_provider,
    packaging: r.packaging,
    status: { _tag: r.status, reason: r.failure_reason },
    requestedBy: r.requested_by ?? undefined,
    createdAt: r.created_at.toISOString(),
    completedAt: r.completed_at?.toISOString(),
    includeWhiteUnderprint: r.include_white_underprint,
  }),
  files: files.map(fileOf),
})

const withFiles = async (sql: Sql, rows: readonly OutputRow[]): Promise<ProductionOutput[]> => {
  if (rows.length === 0) return []
  const files = await sql<FileRow[]>`
    SELECT * FROM design.production_output_files WHERE output_id = ANY(${rows.map(r => r.id)}) ORDER BY output_id, role`
  const byOutput = Map.groupBy(files, f => f.output_id)
  return rows.map(r => outputOf(r, byOutput.get(r.id) ?? []))
}

/** Outputs and their files; `started_at` (when rendering began) only serves the recovery of stale jobs. */
export const createPostgresProductionOutputRepository = (db: Database): ProductionOutputRepository => ({
  save: async o => {
    const row = {
      id: o.id,
      snapshot_id: o.snapshotId,
      order_id: o.orderId,
      line_index: o.lineIndex,
      component_key: o.componentKey,
      artwork_id: o.artworkId,
      profile_id: o.profileId,
      profile_name: o.profileName,
      rip_provider: o.ripProvider,
      packaging: o.packaging,
      include_white_underprint: o.includeWhiteUnderprint,
      status: o.status._tag,
      failure_reason: o.status._tag === 'Failed' ? o.status.reason : null,
      requested_by: o.requestedBy ?? null,
      created_at: o.createdAt,
      started_at: o.status._tag === 'Generating' ? new Date() : null,
      completed_at: o.completedAt ?? null,
    }
    const files = o.files.map(f => ({
      output_id: o.id,
      role: f.role,
      file_name: f.fileName,
      blob_key: f.blobKey,
      format: f.format,
      size_bytes: f.size,
      sha256: f.sha256,
    }))
    await db.tx(async sql => {
      await sql`
        INSERT INTO design.production_outputs AS prev ${sql(row)}
        ON CONFLICT (id) DO UPDATE SET
          status = EXCLUDED.status, failure_reason = EXCLUDED.failure_reason, completed_at = EXCLUDED.completed_at,
          started_at = CASE EXCLUDED.status
            WHEN 'Generating' THEN COALESCE(prev.started_at, EXCLUDED.started_at)
            WHEN 'Queued' THEN NULL
            ELSE prev.started_at END`
      await sql`DELETE FROM design.production_output_files WHERE output_id = ${o.id}`
      if (files.length > 0) await sql`INSERT INTO design.production_output_files ${sql(files)}`
    })
  },

  findById: id =>
    db.run(async sql => {
      const rows = await sql<OutputRow[]>`SELECT * FROM design.production_outputs WHERE id = ${id}`
      return (await withFiles(sql, rows))[0]
    }),

  findByOrder: orderId =>
    db.run(async sql => {
      const rows = await sql<OutputRow[]>`
        SELECT * FROM design.production_outputs WHERE order_id = ${orderId} ORDER BY created_at DESC`
      return withFiles(sql, rows)
    }),

  claimQueued: async limit => {
    // SKIP LOCKED lets several workers claim disjoint batches.
    const rows = await db.run(
      sql => sql<OutputRow[]>`
        WITH claimed AS (
          UPDATE design.production_outputs
             SET status = 'Generating', failure_reason = NULL, started_at = ${new Date()}, completed_at = NULL
           WHERE id IN (
             SELECT id FROM design.production_outputs WHERE status = 'Queued'
             ORDER BY created_at, id FOR UPDATE SKIP LOCKED LIMIT ${Math.max(1, limit)})
          RETURNING *)
        SELECT * FROM claimed ORDER BY created_at, id`,
    )
    return rows.map(r => outputOf(r, []))
  },

  requeueStaleGenerating: async olderThan => {
    const requeued = await db.run(
      sql => sql`
        UPDATE design.production_outputs SET status = 'Queued', started_at = NULL
        WHERE status = 'Generating' AND COALESCE(started_at, created_at) < ${olderThan}`,
    )
    return requeued.count
  },
})
