import { DesignSnapshot } from '@mpb/design-core'
import type { DesignSnapshotRepository } from '@mpb/design-core/ports'
import type { Database } from '@mpb/platform-db'

type SnapshotRow = {
  id: string
  design_id: string
  source_revision: number
  name: string
  document: unknown
  order_id: string
  line_index: number
  component_key: string
  artwork_id: string
  created_at: Date
}

const snapshotOf = (r: SnapshotRow): DesignSnapshot =>
  DesignSnapshot.parse({
    id: r.id,
    designId: r.design_id,
    sourceRevision: r.source_revision,
    name: r.name,
    document: r.document,
    orderId: r.order_id,
    lineIndex: r.line_index,
    componentKey: r.component_key,
    artworkId: r.artwork_id,
    createdAt: r.created_at.toISOString(),
  })

export const createPostgresDesignSnapshotRepository = (db: Database): DesignSnapshotRepository => ({
  insert: async s => {
    await db.run(sql => {
      const row = {
        id: s.id,
        design_id: s.designId,
        source_revision: s.sourceRevision,
        name: s.name,
        document: sql.json(s.document as never),
        order_id: s.orderId,
        line_index: s.lineIndex,
        component_key: s.componentKey,
        artwork_id: s.artworkId,
        created_at: s.createdAt,
      }
      return sql`INSERT INTO design.snapshots ${sql(row)}`
    })
  },

  findById: id =>
    db.run(async sql => {
      const [row] = await sql<SnapshotRow[]>`SELECT * FROM design.snapshots WHERE id = ${id}`
      return row && snapshotOf(row)
    }),

  findByOrder: orderId =>
    db.run(async sql => {
      const rows = await sql<SnapshotRow[]>`
        SELECT * FROM design.snapshots WHERE order_id = ${orderId} ORDER BY line_index, created_at`
      return rows.map(snapshotOf)
    }),
})
