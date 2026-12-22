import { readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { Sha256 } from '@mpb/shared'
import type { Sql } from 'postgres'

/** A versioned migration set owned by one bounded context: its own PostgreSQL schema with its own history table
 * (`<schema>.schema_migrations`). Scripts are listed explicitly, in order; never edit an applied one, add `V<n+1>__*.sql`.
 */
export type MigrationSet = {
  readonly schema: string
  readonly source: MigrationSource
  readonly scripts: readonly string[]
}

/** Where the script texts are: a directory or, in the bundled server, the texts themselves by file name.
 * `scripts/build-server.ts` inlines directories spelled exactly like [[platformMigrations]]' one.
 */
export type MigrationSource = string | Readonly<Record<string, string>>

export const migrationSet = (schema: string, source: MigrationSource, ...scripts: string[]): MigrationSet => ({
  schema,
  source,
  scripts,
})

/** Platform-owned objects (shared id sequence). */
export const platformMigrations = migrationSet(
  'platform',
  join(import.meta.dirname, '../migrations'),
  'V1__id_sequence.sql',
)

export class MigrationFailed extends Error {}

async function read({ schema, source }: MigrationSet, name: string): Promise<string> {
  if (typeof source === 'string') return readFile(join(source, name), 'utf8')
  const text = source[name]
  if (text === undefined) throw new MigrationFailed(`[${schema}] '${name}' was not bundled`)
  return text
}

const load = (set: MigrationSet) =>
  Promise.all(
    set.scripts.map(async name => {
      const version = /^V(\d+)__.+\.sql$/.exec(name)?.[1]
      if (!version) throw new MigrationFailed(`[${set.schema}] '${name}' is not named V<n>__<description>.sql`)
      const text = await read(set, name)
      return { version: Number(version), name, text, checksum: Sha256.ofText(text) as string }
    }),
  )

/** Applies the pending scripts of every set under an advisory lock (safe with several instances starting at once), and
 * refuses to start when an applied script was changed.
 */
export async function migrate(sql: Sql, sets: readonly MigrationSet[]): Promise<void> {
  for (const set of sets) {
    if (!/^[a-z_][a-z0-9_]*$/.test(set.schema)) throw new MigrationFailed(`illegal schema name '${set.schema}'`)
    const scripts = await load(set)
    const con = await sql.reserve()
    try {
      await con`SELECT pg_advisory_lock(hashtext(${`mpbuilder:${set.schema}`}))`
      try {
        const history = con(`${set.schema}.schema_migrations`)
        await con.unsafe(`CREATE SCHEMA IF NOT EXISTS ${set.schema}`)
        await con.unsafe(`CREATE TABLE IF NOT EXISTS ${set.schema}.schema_migrations (
          version INTEGER PRIMARY KEY, script TEXT NOT NULL, checksum TEXT NOT NULL,
          applied_at TIMESTAMPTZ NOT NULL DEFAULT now())`)
        const rows = await con<{ version: number; checksum: string }[]>`SELECT version, checksum FROM ${history}`
        const applied = new Map(rows.map(r => [r.version, r.checksum]))
        for (const s of scripts.toSorted((a, b) => a.version - b.version)) {
          const known = applied.get(s.version)
          if (known === s.checksum) continue
          if (known !== undefined)
            throw new MigrationFailed(`[${set.schema}] applied migration ${s.name} was modified after it ran`)
          await con`BEGIN`
          try {
            await con.unsafe(s.text)
            await con`INSERT INTO ${history} (version, script, checksum) VALUES (${s.version}, ${s.name}, ${s.checksum})`
            await con`COMMIT`
          } catch (e) {
            await con`ROLLBACK`
            throw new MigrationFailed(`[${set.schema}] ${s.name}: ${(e as Error).message}`, { cause: e })
          }
        }
      } finally {
        await con`SELECT pg_advisory_unlock(hashtext(${`mpbuilder:${set.schema}`}))`
      }
    } finally {
      con.release()
    }
  }
}
