import { CachedValue } from '@mpb/shared'
import type { ProductCatalog } from './product-catalog.ts'
import type { CompatibilityRuleset } from './rules.ts'

/** Loads and persists the active catalog and compatibility ruleset. */
export type CatalogRepository = {
  loadCatalog(): Promise<ProductCatalog>
  loadRuleset(): Promise<CompatibilityRuleset>
  saveCatalog(catalog: ProductCatalog): Promise<void>
  saveRuleset(ruleset: CompatibilityRuleset): Promise<void>
}

/** Keeps both documents in memory between calls (see [[CachedValue]]); a save through this repository invalidates its
 * copy. Writes that bypass it (another application instance, manual SQL) are not seen until restart.
 */
export function cachedCatalogRepository(underlying: CatalogRepository): CatalogRepository {
  const catalog = new CachedValue(underlying.loadCatalog)
  const ruleset = new CachedValue(underlying.loadRuleset)
  return {
    loadCatalog: () => catalog.get(),
    loadRuleset: () => ruleset.get(),
    saveCatalog: value => underlying.saveCatalog(value).finally(() => catalog.invalidate()),
    saveRuleset: value => underlying.saveRuleset(value).finally(() => ruleset.invalidate()),
  }
}
