import { checkRoundTrip, golden, goldenFiles } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import type { z } from 'zod'
import * as Pricing from '../src/index.ts'
import { seedJson } from './support.ts'

const types = goldenFiles('pricing').filter(f => !f.endsWith('.messages'))

describe('pricing golden values', () => {
  it.each(types)('%s round-trips', name => {
    const schema = (Pricing as unknown as Record<string, z.ZodType>)[name]
    expect(schema, `no schema named ${name}`).toBeDefined()
    expect(checkRoundTrip(`pricing/${name}`, schema!).mismatches).toEqual([])
  })

  it('error messages match', () => {
    const recorded = golden<{ value: unknown; message: string }[]>('pricing/PricingError.messages')
    for (const { value, message } of recorded)
      expect(Pricing.PricingError.message(Pricing.PricingError.parse(value))).toBe(message)
  })

  it('error messages print every target as Scala does', () => {
    const text = (target: unknown) =>
      Pricing.PricingError.message(Pricing.PricingError.parse({ _tag: 'MissingDiscreteRate', target, paramValue: 1 }))
        .replace('No discrete rate defined for ', '')
        .replace(' with value 1', '')
    expect(text({ _tag: 'InkRate', printingMethodId: 'pm', inkKey: { frontNotation: '4+W', backNotation: '0' } })).toBe(
      'InkRate(pm,InkBillingKey(4+W,0))',
    )
    expect(text({ _tag: 'FinishRate', finishId: 'fin', multiplyBySides: true })).toBe('FinishRate(fin,true)')
    expect(text({ _tag: 'VersionChange' })).toBe('VersionChange')
  })
})

describe('seed data', () => {
  it.each([
    ['pricelists-sheet-czk', Pricing.Pricelist, 2],
    ['pricelists-unit-czk', Pricing.Pricelist, 2],
    ['agreements', Pricing.CustomerPriceAgreement, 20],
    ['promo-codes', Pricing.PromoCode, 21],
    ['cost-sheets', Pricing.ProductionCostSheet, 2],
  ] as const)('%s decodes', (file, schema, count) => {
    const values = seedJson(file).map(v => schema.parse(v))
    expect(values).toHaveLength(count)
  })
})
