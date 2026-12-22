import { PartNumber, UploadId, UploadOwner, UploadPurpose } from '@mpb/artwork-core'
import { type StagedUpload, type StagedUploadRepository, StagedUploadState } from '@mpb/artwork-core/ports'
import type { Database } from '@mpb/platform-db'
import { ByteSize, Instant, NonEmptyString, Shopper, VerifiedContent } from '@mpb/shared'

type StagedUploadRow = {
  id: string
  owner_kind: 'Guest' | 'Customer' | 'Staff'
  owner_ref: string
  purpose: string
  file_name: string
  declared_size: number
  /** `null` for a direct upload (the `transfer` column says so too; a `CHECK` keeps them in step). */
  part_size: number | null
  state: 'Receiving' | 'Received' | 'Claiming'
  next_part: number | null
  verified_format: string | null
  verified_size: number | null
  verified_sha256: string | null
  created_at: Date
  expires_at: Date
}

const ownerColumns = (o: UploadOwner) =>
  o._tag === 'Staff'
    ? { owner_kind: 'Staff', owner_ref: o.employee }
    : { owner_kind: Shopper.kind(o.shopper), owner_ref: Shopper.ref(o.shopper) }

const ownerOf = (r: StagedUploadRow): UploadOwner => {
  switch (r.owner_kind) {
    case 'Staff':
      return UploadOwner.parse({ _tag: 'Staff', employee: r.owner_ref })
    case 'Customer':
      return UploadOwner.parse({ _tag: 'Shopper', shopper: { _tag: 'Customer', customerId: r.owner_ref } })
    case 'Guest':
      return UploadOwner.parse({ _tag: 'Shopper', shopper: { _tag: 'Guest', guestId: r.owner_ref } })
  }
}

const stateColumns = (s: StagedUploadState) => {
  const content = s._tag === 'Receiving' ? undefined : s.content
  return {
    state: s._tag,
    next_part: s._tag === 'Receiving' ? s.next : null,
    verified_format: content?.format ?? null,
    verified_size: content?.size ?? null,
    verified_sha256: content?.sha256 ?? null,
  }
}

const stateOf = (r: StagedUploadRow): StagedUploadState => {
  if (r.state === 'Receiving') return StagedUploadState.Receiving(PartNumber.parse(r.next_part))
  const content = VerifiedContent.parse({
    format: r.verified_format,
    size: r.verified_size,
    sha256: r.verified_sha256,
  })
  return StagedUploadState[r.state](content)
}

const toDomain = (r: StagedUploadRow): StagedUpload => ({
  id: UploadId.unsafe(r.id),
  owner: ownerOf(r),
  purpose: UploadPurpose.parse(r.purpose),
  fileName: NonEmptyString.unsafe(r.file_name),
  declaredSize: ByteSize.bytes(r.declared_size),
  transfer: r.part_size === null ? { _tag: 'Direct' } : { _tag: 'ThroughApi', partSize: ByteSize.bytes(r.part_size) },
  state: stateOf(r),
  createdAt: Instant.fromDate(r.created_at),
  expiresAt: Instant.fromDate(r.expires_at),
})

/** Rows are inserted once; state changes are single compare-and-set `UPDATE`s that never touch the immutable columns,
 * and `remove` is a single `DELETE` — so of two concurrent requests only one wins, and a removed upload is never written
 * back.
 */
export const createPostgresStagedUploadRepository = (db: Database): StagedUploadRepository => ({
  insert: async u => {
    const row = {
      id: u.id,
      ...ownerColumns(u.owner),
      purpose: u.purpose,
      file_name: u.fileName,
      declared_size: u.declaredSize,
      transfer: u.transfer._tag,
      part_size: u.transfer._tag === 'ThroughApi' ? u.transfer.partSize : null,
      ...stateColumns(u.state),
      created_at: u.createdAt,
      expires_at: u.expiresAt,
    }
    await db.run(sql => sql`INSERT INTO artwork.staged_uploads ${sql(row)}`)
  },

  find: async id => {
    const [row] = await db.run(sql => sql<StagedUploadRow[]>`SELECT * FROM artwork.staged_uploads WHERE id = ${id}`)
    return row && toDomain(row)
  },

  transition: async (id, from, to) => {
    const f = stateColumns(from)
    const updated = await db.run(
      sql => sql`
        UPDATE artwork.staged_uploads SET ${sql(stateColumns(to))}
        WHERE id = ${id} AND state = ${f.state}
          AND next_part IS NOT DISTINCT FROM ${f.next_part}::int
          AND verified_format IS NOT DISTINCT FROM ${f.verified_format}::text
          AND verified_size IS NOT DISTINCT FROM ${f.verified_size}::bigint
          AND verified_sha256 IS NOT DISTINCT FROM ${f.verified_sha256}::text`,
    )
    return updated.count > 0
  },

  remove: async id => (await db.run(sql => sql`DELETE FROM artwork.staged_uploads WHERE id = ${id}`)).count > 0,

  expired: async now => {
    const rows = await db.run(
      sql => sql<StagedUploadRow[]>`
        SELECT * FROM artwork.staged_uploads WHERE expires_at <= ${now} ORDER BY expires_at`,
    )
    return rows.map(toDomain)
  },

  countOpen: async (owner, now) => {
    const o = ownerColumns(owner)
    const [row] = await db.run(
      sql => sql<{ open: number }[]>`
        SELECT count(*) AS open FROM artwork.staged_uploads
        WHERE owner_kind = ${o.owner_kind} AND owner_ref = ${o.owner_ref} AND expires_at > ${now}`,
    )
    return row!.open
  },

  transferOwner: async (from, to) => {
    const f = ownerColumns(from)
    const moved = await db.run(
      sql => sql`
        UPDATE artwork.staged_uploads SET ${sql(ownerColumns(to))}
        WHERE owner_kind = ${f.owner_kind} AND owner_ref = ${f.owner_ref}`,
    )
    return moved.count
  },
})
