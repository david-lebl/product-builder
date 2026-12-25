import type { IdSequence } from '@mpb/shared'
import type { Database } from './database.ts'

export * from './database.ts'
export * from './migrations.ts'

/** [[IdSequence]] over the `platform.id_sequence` PostgreSQL sequence (restart-safe ids). */
export const postgresIdSequence = (db: Database): IdSequence => ({
  next: async () => {
    const [row] = await db.run(sql => sql<{ n: number }[]>`SELECT nextval('platform.id_sequence') AS n`)
    return row!.n
  },
})
