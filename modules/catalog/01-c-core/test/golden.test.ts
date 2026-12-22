import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { checkRoundTrip, golden, goldenFiles, normalize } from '@mpb/golden'
import { Result } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import type { z } from 'zod'
import { configure } from '../src/configuration-engine.ts'
import * as Catalog from '../src/index.ts'

const { CatalogError, CompatibilityRuleset, ConfigurationResult, ProductCatalog } = Catalog
const schemas = Catalog as unknown as Record<string, z.ZodType>
const types = goldenFiles('catalog').filter(f => !f.endsWith('.messages'))
const seed = (name: string): unknown =>
  JSON.parse(readFileSync(join(import.meta.dirname, `../../../../apps/runtime/seed/src/data/${name}.json`), 'utf8'))
const json = (value: unknown) => normalize(JSON.parse(JSON.stringify(value)))

describe('catalog golden values', () => {
  it.each(types)('%s round-trips', name => {
    expect(checkRoundTrip(`catalog/${name}`, schemas[name]!).mismatches).toEqual([])
  })

  it('error messages match', () => {
    for (const { value, message } of golden<{ value: unknown; message: string }[]>('catalog/CatalogError.messages'))
      expect(CatalogError.message(CatalogError.parse(value))).toBe(message)
  })

  it('the seed catalog and ruleset decode losslessly', () => {
    const catalog = seed('catalog')
    const ruleset = seed('ruleset')
    expect(json(ProductCatalog.parse(catalog))).toEqual(normalize(catalog))
    expect(json(CompatibilityRuleset.parse(ruleset))).toEqual(normalize(ruleset))
  })

  it('configuring the recorded selections again gives the recorded products (geometry, imposition, weight)', () => {
    const catalog = ProductCatalog.parse(seed('catalog'))
    const ruleset = CompatibilityRuleset.parse(seed('ruleset'))
    const recorded = golden<unknown[]>('catalog/ConfigurationResult')
      .map(r => ConfigurationResult.parse(r))
      .filter(r => r.product.catalogVersion === catalog.version)
    expect(recorded).toHaveLength(5)
    for (const expected of recorded) {
      const { product } = expected
      const again = configure(
        {
          configurationId: product.id,
          categoryId: product.categoryId,
          components: product.components.map(c => ({
            key: c.key,
            materialId: c.material.id,
            printingMethodId: c.print?.printingMethod.id,
            inkConfiguration: c.print?.ink,
            finishes: c.finishes.map(f => ({
              finishId: f.finish.id,
              requestedSide: f.appliedSide,
              params: f.params,
            })),
          })),
          specs: product.specs,
        },
        catalog,
        ruleset,
      )
      expect(json(Result.orThrow(again))).toEqual(json(expected))
    }
  })
})
