import { join } from 'node:path'
import { type CatalogService, CompatibilityRuleset, createCatalogService, ProductCatalog } from '@mpb/catalog-core'
import { type CatalogRepository, cachedCatalogRepository } from '@mpb/catalog-core/ports'
import { type Database, migrationSet } from '@mpb/platform-db'
import type { z } from 'zod'

export const catalogMigrations = migrationSet('catalog', join(import.meta.dirname, '../migrations'), 'V1__catalog.sql')

/** Both documents as JSONB, with an append-only history of every published version. */
export function createPostgresCatalogRepository(db: Database): CatalogRepository {
  const load = async <A>(name: string, schema: z.ZodType<A>): Promise<A> => {
    const [row] = await db.run(sql => sql<{ doc: unknown }[]>`SELECT doc FROM catalog.documents WHERE name = ${name}`)
    if (!row) throw new Error(`catalog.documents['${name}'] is missing — run the DB seeder (--seed) first`)
    return schema.parse(row.doc)
  }
  const store = (name: string, version: string, value: ProductCatalog | CompatibilityRuleset): Promise<void> =>
    db.tx(async sql => {
      const doc = sql.json(value as never)
      await sql`
        INSERT INTO catalog.documents (name, version, doc) VALUES (${name}, ${version}, ${doc})
        ON CONFLICT (name) DO UPDATE SET version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()`
      await sql`INSERT INTO catalog.document_history (name, version, doc) VALUES (${name}, ${version}, ${doc})`
    })
  return {
    loadCatalog: () => load('catalog', ProductCatalog),
    loadRuleset: () => load('ruleset', CompatibilityRuleset),
    saveCatalog: catalog => store('catalog', catalog.version, catalog),
    saveRuleset: ruleset => store('ruleset', ruleset.version, ruleset),
  }
}

export const createPostgresCatalogService = (db: Database): CatalogService =>
  createCatalogService(cachedCatalogRepository(createPostgresCatalogRepository(db)))

/** Seeds both documents when the database has none; `true` when it did. */
export async function seedCatalogIfEmpty(
  db: Database,
  catalog: ProductCatalog,
  ruleset: CompatibilityRuleset,
): Promise<boolean> {
  const rows = await db.run(sql => sql`SELECT 1 FROM catalog.documents LIMIT 1`)
  if (rows.length > 0) return false
  const repo = createPostgresCatalogRepository(db)
  await repo.saveCatalog(catalog)
  await repo.saveRuleset(ruleset)
  return true
}
