import {
  type CatalogService,
  type CompatibilityRuleset,
  createCatalogService,
  type ProductCatalog,
} from '@mpb/catalog-core'
import type { CatalogRepository } from '@mpb/catalog-core/ports'

/** Mutable in-memory repository starting from the given documents (supports live admin edits). */
export function createMemoryCatalogRepository(
  initialCatalog: ProductCatalog,
  initialRuleset: CompatibilityRuleset,
): CatalogRepository {
  let catalog = initialCatalog
  let ruleset = initialRuleset
  return {
    loadCatalog: async () => catalog,
    loadRuleset: async () => ruleset,
    saveCatalog: async value => {
      catalog = value
    },
    saveRuleset: async value => {
      ruleset = value
    },
  }
}

export const createMemoryCatalogService = (catalog: ProductCatalog, ruleset: CompatibilityRuleset): CatalogService =>
  createCatalogService(createMemoryCatalogRepository(catalog, ruleset))
