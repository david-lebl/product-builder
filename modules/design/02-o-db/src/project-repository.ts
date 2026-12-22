import { DesignProject, type DesignStatus } from '@mpb/design-core'
import type { DesignRepository } from '@mpb/design-core/ports'
import type { Database } from '@mpb/platform-db'
import { Shopper } from '@mpb/shared'

type ProjectRow = {
  id: string
  name: string
  owner_kind: 'Guest' | 'Customer'
  owner_ref: string
  status: DesignStatus['_tag']
  submitted_artwork_id: string | null
  submitted_at: Date | null
  revision: number
  document: unknown
  created_at: Date
  updated_at: Date
}

const projectOf = (r: ProjectRow): DesignProject =>
  DesignProject.parse({
    id: r.id,
    name: r.name,
    owner:
      r.owner_kind === 'Customer'
        ? { _tag: 'Customer', customerId: r.owner_ref }
        : { _tag: 'Guest', guestId: r.owner_ref },
    document: r.document,
    revision: r.revision,
    status: { _tag: r.status, artworkId: r.submitted_artwork_id, submittedAt: r.submitted_at?.toISOString() },
    createdAt: r.created_at.toISOString(),
    updatedAt: r.updated_at.toISOString(),
  })

export const createPostgresDesignRepository = (db: Database): DesignRepository => ({
  findById: id =>
    db.run(async sql => {
      const [row] = await sql<ProjectRow[]>`SELECT * FROM design.projects WHERE id = ${id}`
      return row && projectOf(row)
    }),

  findByOwner: owner =>
    db.run(async sql => {
      const rows = await sql<ProjectRow[]>`
        SELECT * FROM design.projects
        WHERE owner_kind = ${Shopper.kind(owner)} AND owner_ref = ${Shopper.ref(owner)}
        ORDER BY updated_at DESC`
      return rows.map(projectOf)
    }),

  save: async p => {
    const submitted = p.status._tag === 'Submitted' ? p.status : undefined
    await db.run(sql => {
      const row = {
        id: p.id,
        name: p.name,
        owner_kind: Shopper.kind(p.owner),
        owner_ref: Shopper.ref(p.owner),
        status: p.status._tag,
        submitted_artwork_id: submitted?.artworkId ?? null,
        submitted_at: submitted?.submittedAt ?? null,
        revision: p.revision,
        document: sql.json(p.document as never),
        created_at: p.createdAt,
        updated_at: p.updatedAt,
      }
      return sql`
        INSERT INTO design.projects ${sql(row)}
        ON CONFLICT (id) DO UPDATE SET
          name = EXCLUDED.name, owner_kind = EXCLUDED.owner_kind, owner_ref = EXCLUDED.owner_ref,
          status = EXCLUDED.status, submitted_artwork_id = EXCLUDED.submitted_artwork_id,
          submitted_at = EXCLUDED.submitted_at, revision = EXCLUDED.revision, document = EXCLUDED.document,
          updated_at = EXCLUDED.updated_at`
    })
  },

  delete: async id => {
    await db.run(sql => sql`DELETE FROM design.projects WHERE id = ${id}`)
  },
})
