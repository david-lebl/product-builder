import { golden, normalize } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import { SampleCatalog, SamplePricelist, SampleRules, SampleSpeedPolicies } from '../src/index.ts'

const wire = (value: unknown) => normalize(JSON.parse(JSON.stringify(value)))

describe('bootstrap data', () => {
  it('is the catalog and ruleset the Scala stack served', () => {
    expect(wire(SampleCatalog.catalog)).toEqual(normalize(golden<unknown[]>('storefront/facade/getCatalog')[0]))
    expect(wire(SampleRules.ruleset)).toEqual(normalize(golden<unknown[]>('backoffice/facade/getRuleset')[0]))
  })

  it('has every category offered in the showcase', () => {
    const { categories, showcases } = SampleCatalog.catalog
    expect(Object.keys(showcases).sort()).toEqual(Object.keys(categories).sort())
  })

  it('bills CZK per press sheet by default and per area on request', () => {
    const [sheet, unit] = [SamplePricelist.defaultPricelists(), SamplePricelist.defaultPricelists(false)]
    expect(sheet.map(p => p.currency).sort()).toEqual(['CZK', 'USD'])
    expect(sheet).toContain(SamplePricelist.pricelistCzkSheet)
    expect(unit).toContain(SamplePricelist.pricelistCzk)
  })

  it('has speed policies', () => expect(SampleSpeedPolicies.all).not.toHaveLength(0))
})
