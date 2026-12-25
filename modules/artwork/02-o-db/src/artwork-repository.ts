import {
  ArtworkOwner,
  type ArtworkRevision,
  ArtworkSource,
  ArtworkStatus,
  AssetFileMetadata,
  ExtractedFileSpecs,
  PreflightCheckResult,
} from '@mpb/artwork-core'
import type { ArtworkRepository, ArtworkSubmission } from '@mpb/artwork-core/ports'
import type { Database, Sql } from '@mpb/platform-db'
import {
  ArtworkId,
  ComponentKey,
  type DesignId,
  type DesignSnapshotId,
  Instant,
  isNonEmpty,
  Shopper,
} from '@mpb/shared'

type SubmissionRow = {
  id: string
  owner_kind: 'Guest' | 'Customer' | 'OrderLineRef'
  owner_ref: string
  owner_line_index: number | null
  component_key: string
  version_index: number
  status: string
  status_note: string | null
  approved_by: string | null
  approved_at: Date | null
  source_kind: string
  design_id: DesignId | null
  design_snapshot_id: DesignSnapshotId | null
}

type RevisionRow = {
  artwork_id: string
  revision_number: number
  file_name: string
  original_key: string
  original_format: string
  original_size: number
  original_sha256: string
  preview_key: string | null
  preview_format: string | null
  preview_size: number | null
  preview_sha256: string | null
  resolution_dpi: number
  trim_width_mm: string
  trim_height_mm: string
  bleed_mm: string
  color_space: string
  page_count: number
  fonts_embedded: boolean
  has_unflattened_transparency: boolean
  preflight_evaluated_at: Date | null
  uploaded_at: Date
}

type CheckRow = {
  artwork_id: string
  revision_number: number
  kind: string
  outcome: string
  detail: string | null
}

const ownerColumns = (o: ArtworkOwner) =>
  o._tag === 'Draft'
    ? { owner_kind: Shopper.kind(o.shopper), owner_ref: Shopper.ref(o.shopper), owner_line_index: null }
    : { owner_kind: 'OrderLineRef', owner_ref: o.orderId, owner_line_index: o.lineIndex }

const ownerOf = (r: SubmissionRow): ArtworkOwner => {
  switch (r.owner_kind) {
    case 'OrderLineRef':
      return ArtworkOwner.parse({ _tag: 'OrderLineRef', orderId: r.owner_ref, lineIndex: r.owner_line_index })
    case 'Customer':
      return ArtworkOwner.parse({ _tag: 'Draft', shopper: { _tag: 'Customer', customerId: r.owner_ref } })
    case 'Guest':
      return ArtworkOwner.parse({ _tag: 'Draft', shopper: { _tag: 'Guest', guestId: r.owner_ref } })
  }
}

const statusColumns = (s: ArtworkStatus) => ({
  status: s._tag,
  status_note: s._tag === 'ChangesRequested' ? s.notes : s._tag === 'Rejected' ? s.reason : null,
  approved_by: s._tag === 'OperatorApproved' ? s.approvedBy : null,
  approved_at: s._tag === 'OperatorApproved' ? s.approvedAt : null,
})

/** Each case picks the columns it has; the schema checks they are there. */
const statusOf = (r: SubmissionRow): ArtworkStatus =>
  ArtworkStatus.parse({
    _tag: r.status,
    notes: r.status_note,
    reason: r.status_note,
    approvedBy: r.approved_by,
    approvedAt: r.approved_at?.toISOString(),
  })

const sourceOf = (r: SubmissionRow): ArtworkSource =>
  ArtworkSource.parse({
    _tag: r.source_kind,
    designId: r.design_id,
    snapshotId: r.design_snapshot_id ?? undefined,
  })

const fileOf = (r: RevisionRow): AssetFileMetadata =>
  AssetFileMetadata.parse({
    fileName: r.file_name,
    original: { key: r.original_key, format: r.original_format, size: r.original_size, sha256: r.original_sha256 },
    ...(r.preview_key !== null && {
      preview: { key: r.preview_key, format: r.preview_format, size: r.preview_size, sha256: r.preview_sha256 },
    }),
  })

const specsOf = (r: RevisionRow): ExtractedFileSpecs =>
  ExtractedFileSpecs.parse({
    resolutionDpi: r.resolution_dpi,
    trimSize: { width: r.trim_width_mm, height: r.trim_height_mm },
    bleed: r.bleed_mm,
    colorSpace: r.color_space,
    pageCount: r.page_count,
    fontsEmbedded: r.fonts_embedded,
    hasUnflattenedTransparency: r.has_unflattened_transparency,
  })

const checkOf = (r: CheckRow): PreflightCheckResult =>
  PreflightCheckResult.parse({ kind: r.kind, outcome: { _tag: r.outcome, detail: r.detail } })

const submissionOf = (r: SubmissionRow, revisions: readonly ArtworkRevision[]): ArtworkSubmission => {
  if (!isNonEmpty(revisions)) throw new Error(`Artwork '${r.id}' has no revisions`)
  return {
    id: ArtworkId.unsafe(r.id),
    owner: ownerOf(r),
    componentKey: ComponentKey.unsafe(r.component_key),
    versionIndex: r.version_index,
    status: statusOf(r),
    revisions,
    source: sourceOf(r),
  }
}

/** Submissions, their revisions and preflight checks as three relational tables. */
export function createPostgresArtworkRepository(db: Database): ArtworkRepository {
  const withRevisions = async (sql: Sql, rows: readonly SubmissionRow[]): Promise<ArtworkSubmission[]> => {
    if (rows.length === 0) return []
    const ids = rows.map(r => r.id)
    const revisions = await sql<RevisionRow[]>`
      SELECT * FROM artwork.revisions WHERE artwork_id = ANY(${ids}) ORDER BY artwork_id, revision_number`
    const checks = await sql<CheckRow[]>`
      SELECT * FROM artwork.preflight_checks WHERE artwork_id = ANY(${ids})
      ORDER BY artwork_id, revision_number, position`
    const checksBy = Map.groupBy(checks, c => `${c.artwork_id} ${c.revision_number}`)
    const revisionsBy = Map.groupBy(revisions, r => r.artwork_id)
    const revisionOf = (r: RevisionRow): ArtworkRevision => ({
      revisionNumber: r.revision_number,
      file: fileOf(r),
      extractedSpecs: specsOf(r),
      ...(r.preflight_evaluated_at && {
        preflight: {
          checks: (checksBy.get(`${r.artwork_id} ${r.revision_number}`) ?? []).map(checkOf),
          evaluatedAt: Instant.fromDate(r.preflight_evaluated_at),
        },
      }),
      uploadedAt: Instant.fromDate(r.uploaded_at),
    })
    return rows.map(r => submissionOf(r, (revisionsBy.get(r.id) ?? []).map(revisionOf)))
  }

  return {
    findById: id =>
      db.run(async sql => {
        const rows = await sql<SubmissionRow[]>`SELECT * FROM artwork.submissions WHERE id = ${id}`
        return (await withRevisions(sql, rows))[0]
      }),

    findByOwner: owner =>
      db.run(async sql => {
        const o = ownerColumns(owner)
        const rows = await sql<SubmissionRow[]>`
          SELECT * FROM artwork.submissions
          WHERE owner_kind = ${o.owner_kind} AND owner_ref = ${o.owner_ref}
            AND owner_line_index IS NOT DISTINCT FROM ${o.owner_line_index}::int
          ORDER BY id`
        return withRevisions(sql, rows)
      }),

    save: s =>
      db.tx(async sql => {
        const row = {
          id: s.id,
          ...ownerColumns(s.owner),
          component_key: s.componentKey,
          version_index: s.versionIndex,
          ...statusColumns(s.status),
          source_kind: s.source._tag,
          design_id: s.source._tag === 'DesignStudio' ? s.source.designId : null,
          design_snapshot_id: s.source._tag === 'DesignStudio' ? (s.source.snapshotId ?? null) : null,
        }
        await sql`
          INSERT INTO artwork.submissions ${sql(row)}
          ON CONFLICT (id) DO UPDATE SET
            owner_kind = EXCLUDED.owner_kind, owner_ref = EXCLUDED.owner_ref,
            owner_line_index = EXCLUDED.owner_line_index, component_key = EXCLUDED.component_key,
            version_index = EXCLUDED.version_index, status = EXCLUDED.status, status_note = EXCLUDED.status_note,
            approved_by = EXCLUDED.approved_by, approved_at = EXCLUDED.approved_at, source_kind = EXCLUDED.source_kind,
            design_id = EXCLUDED.design_id, design_snapshot_id = EXCLUDED.design_snapshot_id, updated_at = now()`

        const revisions = s.revisions.map(r => ({
          artwork_id: s.id,
          revision_number: r.revisionNumber,
          file_name: r.file.fileName,
          original_key: r.file.original.key,
          original_format: r.file.original.format,
          original_size: r.file.original.size,
          original_sha256: r.file.original.sha256,
          preview_key: r.file.preview?.key ?? null,
          preview_format: r.file.preview?.format ?? null,
          preview_size: r.file.preview?.size ?? null,
          preview_sha256: r.file.preview?.sha256 ?? null,
          resolution_dpi: r.extractedSpecs.resolutionDpi,
          trim_width_mm: r.extractedSpecs.trimSize.width.toString(),
          trim_height_mm: r.extractedSpecs.trimSize.height.toString(),
          bleed_mm: r.extractedSpecs.bleed.toString(),
          color_space: r.extractedSpecs.colorSpace,
          page_count: r.extractedSpecs.pageCount,
          fonts_embedded: r.extractedSpecs.fontsEmbedded,
          has_unflattened_transparency: r.extractedSpecs.hasUnflattenedTransparency,
          preflight_evaluated_at: r.preflight?.evaluatedAt ?? null,
          uploaded_at: r.uploadedAt,
        }))
        // Revisions are immutable apart from a (re-)evaluated preflight report.
        await sql`
          INSERT INTO artwork.revisions ${sql(revisions)}
          ON CONFLICT (artwork_id, revision_number)
          DO UPDATE SET preflight_evaluated_at = EXCLUDED.preflight_evaluated_at`

        await sql`DELETE FROM artwork.preflight_checks WHERE artwork_id = ${s.id}`
        const checks = s.revisions.flatMap(r =>
          (r.preflight?.checks ?? []).map(({ kind, outcome }, position) => ({
            artwork_id: s.id,
            revision_number: r.revisionNumber,
            position,
            kind,
            outcome: outcome._tag,
            detail: outcome._tag === 'Passed' ? null : outcome.detail,
          })),
        )
        if (checks.length > 0) await sql`INSERT INTO artwork.preflight_checks ${sql(checks)}`
      }),

    delete: async id => {
      await db.run(sql => sql`DELETE FROM artwork.submissions WHERE id = ${id}`)
    },
  }
}
