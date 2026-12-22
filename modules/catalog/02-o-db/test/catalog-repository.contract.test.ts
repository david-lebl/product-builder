import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { CompatibilityRuleset, ProductCatalog } from '@mpb/catalog-core'
import { type CatalogRepository, cachedCatalogRepository } from '@mpb/catalog-core/ports'
import { createMemoryCatalogRepository } from '@mpb/catalog-memory'
import type { Database } from '@mpb/platform-db'
import { testDatabase } from '@mpb/platform-db/testing'
import { deepEqual, Version } from '@mpb/shared'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { catalogMigrations, createPostgresCatalogRepository, seedCatalogIfEmpty } from '../src/index.ts'

const seed = (name: string): unknown =>
  JSON.parse(readFileSync(join(import.meta.dirname, `../../../../apps/runtime/seed/src/data/${name}.json`), 'utf8'))
const catalog = ProductCatalog.parse(seed('catalog'))
const ruleset = CompatibilityRuleset.parse(seed('ruleset'))

const contract = (fresh: () => CatalogRepository) => {
  it('seeded catalog & ruleset load back losslessly', async () => {
    const repo = fresh()
    expect(deepEqual(await repo.loadCatalog(), catalog)).toBe(true)
    expect(deepEqual(await repo.loadRuleset(), ruleset)).toBe(true)
  })

  it('saving a new catalog version replaces the active document', async () => {
    const repo = fresh()
    const next = { ...(await repo.loadCatalog()), version: Version.unsafe('contract-2'), showcases: {} }
    await repo.saveCatalog(next)
    expect(deepEqual(await repo.loadCatalog(), next)).toBe(true)
    const rules = await repo.loadRuleset()
    await repo.saveRuleset({ ...rules, rules: rules.rules.slice(0, 1) })
    expect((await repo.loadRuleset()).rules).toHaveLength(1)
  })
}

describe('catalog repository contract: in-memory', () => {
  contract(() => createMemoryCatalogRepository(catalog, ruleset))
})

describe('catalog repository contract: postgres', () => {
  let test: { db: Database; close(): Promise<void> }
  let db: Database
  beforeEach(async () => {
    test = await testDatabase([catalogMigrations])
    db = test.db
    expect(await seedCatalogIfEmpty(db, catalog, ruleset)).toBe(true)
  })
  afterEach(() => test.close())

  describe('direct', () => contract(() => createPostgresCatalogRepository(db)))
  /** The decorator the service uses: its own saves must be visible on the next load. */
  describe('cached', () => contract(() => cachedCatalogRepository(createPostgresCatalogRepository(db))))

  it('cached catalog is loaded once and re-read only after a save', async () => {
    const repo = cachedCatalogRepository(createPostgresCatalogRepository(db))
    await repo.loadCatalog()
    const before = db.blockCount
    for (let i = 0; i < 5; i++) await repo.loadCatalog()
    expect(db.blockCount - before).toBe(0)
    const next = { ...catalog, version: Version.unsafe('cached-2') }
    await repo.saveCatalog(next)
    expect(deepEqual(await repo.loadCatalog(), next)).toBe(true)
  })

  it('keeps an append-only version history and seeds only once', async () => {
    expect(await seedCatalogIfEmpty(db, catalog, ruleset)).toBe(false)
    await createPostgresCatalogRepository(db).saveCatalog({ ...catalog, version: Version.unsafe('v-next') })
    const history = await db.run(
      sql => sql<{ version: string }[]>`
        SELECT version FROM catalog.document_history WHERE name = 'catalog' ORDER BY id`,
    )
    expect(history.map(h => h.version)).toEqual([catalog.version, 'v-next'])
  })

  it('a missing document is a defect that names the seeder', async () => {
    await db.run(sql => sql`DELETE FROM catalog.documents`)
    await expect(createPostgresCatalogRepository(db).loadCatalog()).rejects.toThrow("catalog.documents['catalog']")
  })
})
