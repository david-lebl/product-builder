import { golden, normalize } from '@mpb/golden'
import { Instant, QuoteId } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { MarginAnalysis, PriceQuote, PricingSubject } from '../src/index.ts'
import { analyzeMargin, type CalculationInput } from '../src/pricing-engine.ts'
import { quoteOf, seed } from './support.ts'

/** Recomputes quotes recorded from the Scala engine over the seed pricelist: every line must match to the penny. */
const czk = seed.pricelists.find(p => p.currency === 'CZK')!
const recorded = (quoteId: string) =>
  golden<{ quoteId: string; calculatedAt: string }[]>('pricing/PriceQuote').find(q => q.quoteId === quoteId)!
const recompute = (quoteId: string, subject: object, options: Partial<CalculationInput> = {}) =>
  quoteOf({
    quoteId: QuoteId.unsafe(quoteId),
    subject: PricingSubject.parse(subject),
    pricelist: czk,
    now: Instant.unsafe(recorded(quoteId).calculatedAt),
    ...options,
  })
const expectRecorded = (quote: PriceQuote) =>
  expect(normalize(JSON.parse(JSON.stringify(quote)))).toEqual(normalize(recorded(quote.quoteId)))

const component = (fields: object) => ({
  key: 'main',
  stockFormatId: 'fmt-sra3',
  printingMethodId: 'pm-digital',
  printingProcessKey: 'Digital',
  unitsPerProduct: 1,
  guillotineCutsPerSheet: 0,
  areaPerUnitSqM: '0.03108',
  perimeterPerUnitM: '0.716',
  ...fields,
})
const cards = (quantity: number, sheetsUsed: number) => ({
  categoryId: 'cat-business-cards',
  quantity,
  components: [
    component({
      materialId: 'mat-coated-300gsm',
      inkKey: { frontNotation: '4', backNotation: '0' },
      totalFlatUnits: quantity,
      sheetsUsed,
      guillotineCutsPerSheet: 20,
      areaPerUnitSqM: '0.00495',
      perimeterPerUnitM: '0.29',
    }),
  ],
})
const customerAgreement = (customerId: string) =>
  seed.agreements.find(
    a => a.currency === 'CZK' && a.target._tag === 'SpecificCustomer' && a.target.customerId === customerId,
  )
const inkBothSides = { frontNotation: '4', backNotation: '4' }

describe('quotes recorded from the Scala engine', () => {
  it('flyers: press sheets, cutting, volume discount, setup fee', () => {
    const main = component({
      materialId: 'mat-coated-glossy-170gsm',
      inkKey: inkBothSides,
      totalFlatUnits: 500,
      sheetsUsed: 125,
      guillotineCutsPerSheet: 3,
    })
    expectRecorded(recompute('q-1', { categoryId: 'cat-flyers', quantity: 500, components: [main] }))
  })

  it('business cards', () => expectRecorded(recompute('q-4', cards(100, 5))))

  it('booklet: two components, binding, finishes, Economy', () => {
    const inkKey = inkBothSides
    const cover = component({
      key: 'cover',
      materialId: 'mat-coated-300gsm',
      inkKey,
      totalFlatUnits: 100,
      sheetsUsed: 100,
      finishes: [{ finishId: 'fin-matte-lamination', finishTypeKey: 'Lamination' }],
    })
    const body = component({
      key: 'body',
      materialId: 'mat-coated-glossy-130gsm',
      inkKey,
      totalFlatUnits: 600,
      sheetsUsed: 300,
    })
    expectRecorded(
      recompute('q-6', {
        categoryId: 'cat-booklets',
        quantity: 100,
        components: [cover, body],
        bindingKey: 'SaddleStitch',
        speed: 'Economy',
      }),
    )
  })

  it('business cards under a customer agreement (15 % material, 10 % elsewhere)', () =>
    expectRecorded(recompute('q-21', cards(100, 5), { agreement: customerAgreement('cust-print-shop-pro') })))

  it('simulation: agreement, Express, promo code and margin', () => {
    const express = { ...cards(1000, 48), speed: 'Express' }
    const agreement = seed.agreements.find(
      a => a.currency === 'CZK' && a.target._tag === 'TierDefault' && a.globalDiscount?.eq(10),
    )
    expect(agreement).toBeDefined()
    const promo = seed.promoCodes.find(p => p.code === 'SAVE10')
    const quote = recompute('sim-q-preset-bc-basic', express, { agreement, promo })
    expectRecorded(quote)

    const costSheet = seed.costSheets.find(s => s.currency === 'CZK')!
    const margin = analyzeMargin(PricingSubject.parse(express), quote, costSheet)
    const expected = golden<unknown[]>('pricing/MarginAnalysis').map(x => MarginAnalysis.parse(x))
    expect(margin.ok && normalize(margin.value)).toEqual(
      normalize(expected.find(m => m.sellingPriceNet.eq(quote.netTotal))),
    )
  })

  it('recorded quotes are internally consistent', () => {
    for (const raw of golden<{ quoteId: string }[]>('pricing/PriceQuote').filter(q => /^(q-|sim-)/.test(q.quoteId))) {
      const q = PriceQuote.parse(raw)
      expect(q.netTotal.plus(q.tax.taxAmount).eq(q.grossTotal)).toBe(true)
    }
  })
})
