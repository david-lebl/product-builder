import { AgreementTarget, CustomerPriceAgreement, type RateModel } from '@mpb/pricing-core'
import { SampleAgreements } from '@mpb/seed'
import { dec, deepEqual, Money, Result, SquareMeters } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { AgreementDraft, FixedRateRow } from '../src/pricing/agreement-draft.ts'
import { AgreementJson } from '../src/pricing/agreement-json.ts'

const sample = SampleAgreements.all

describe('agreement draft', () => {
  it('round-trips every sample agreement', () => {
    for (const a of sample) {
      const r = AgreementDraft.toAgreement(AgreementDraft.from(a))
      expect(r.ok && deepEqual(r.value, a)).toBe(true)
    }
  })

  it('builds category, material, finish discounts and fixed rates', () => {
    const draft = AgreementDraft.make({
      targetKind: 'Customer',
      customerId: 'cust-mega-corp',
      currency: 'USD',
      globalDiscount: '7,5',
      minimumOrder: '250',
      discounts: {
        Category: [{ key: 'business-cards', percent: '20' }],
        Material: [{ key: 'mat-coated-300', percent: '12.5' }],
        Finish: [{ key: 'fin-matte-lam', percent: '30' }],
      },
      fixedMaterialRates: [{ materialId: 'mat-vinyl', kind: 'PerSqMeter', amount: '4.20' }],
    })
    const expected = CustomerPriceAgreement.parse({
      target: { _tag: 'SpecificCustomer', customerId: 'cust-mega-corp' },
      currency: 'USD',
      globalDiscount: '7.5',
      minimumOrderOverride: '250',
      categoryDiscounts: { 'business-cards': '20' },
      materialDiscounts: { 'mat-coated-300': '12.5' },
      finishDiscounts: { 'fin-matte-lam': '30' },
      fixedMaterialRates: { 'mat-vinyl': { _tag: 'PerSqMeter', rate: '4.2' } },
    })
    expect(deepEqual(Result.orThrow(AgreementDraft.toAgreement(draft)), expected)).toBe(true)
  })

  it('reports every problem at once', () => {
    const r = AgreementDraft.toAgreement(
      AgreementDraft.make({
        targetKind: 'Customer',
        globalDiscount: '120',
        minimumOrder: 'abc',
        discounts: {
          Category: [
            { key: 'flyers', percent: '10' },
            { key: 'flyers', percent: '5' },
            { key: '', percent: '3' },
          ],
          Material: [],
          Finish: [],
        },
        fixedMaterialRates: [{ materialId: 'mat-a', kind: 'PerSheet', amount: '-1' }],
      }),
    )
    expect(r.ok ? [] : r.error.map(i => i.en)).toEqual([
      'Select a customer for the agreement.',
      'Global discount: discount must be between 0 and 100 %.',
      "Minimum order: 'abc' is not a number.",
      'Category discount row 3: select an item.',
      "Category discount: 'flyers' is listed more than once.",
      "Fixed rate 'mat-a': amount must not be negative.",
    ])
  })

  it('preserves advanced rate models', () => {
    const material = 'mat-coated'
    const tiered: RateModel = {
      _tag: 'TieredArea',
      tiers: [{ minArea: SquareMeters.unsafe(0), ratePerSqM: Money.unsafe(10) }],
      basis: 'TotalJobArea',
    }
    const agreement = CustomerPriceAgreement.make(AgreementTarget.tier('Silver'), 'CZK', {
      fixedMaterialRates: { 'mat-vinyl': tiered },
    })
    const draft = AgreementDraft.from(agreement)
    expect(draft.fixedMaterialRates[0]?.kind).toBe('Advanced')
    expect(deepEqual(Result.orThrow(AgreementDraft.toAgreement(draft)), agreement)).toBe(true)
    // A minimum billable area has no form field either
    const withMinimum = { _tag: 'PerSqMeter', rate: Money.unsafe(3), minBillableArea: SquareMeters.unsafe(1) } as const
    expect(FixedRateRow.from(material, withMinimum).kind).toBe('Advanced')
  })

  it('accepts both decimal separators', () => {
    expect(AgreementDraft.parseDecimal(' 1,25 ')?.eq(dec('1.25'))).toBe(true)
    expect(AgreementDraft.parseDecimal('1.2.3')).toBeUndefined()
    expect(AgreementDraft.parseDecimal('')).toBeUndefined()
  })
})

describe('agreement JSON mode', () => {
  it('round-trips every sample agreement and validates values', () => {
    for (const a of sample) {
      const r = AgreementJson.decode(AgreementJson.encode(a))
      expect(r.ok && deepEqual(r.value, a)).toBe(true)
    }
    const pretty = AgreementJson.encode(sample.find(a => a.customVolumeCurves !== undefined)!)
    expect(pretty).toContain('\n  "globalDiscount": "15"')
    const tooMuch = AgreementJson.decode(pretty.replace('"globalDiscount": "15"', '"globalDiscount": "140"'))
    expect(tooMuch).toEqual({ ok: false, error: 'globalDiscount: Percentage must be between 0 and 100, got 140' })
    expect(AgreementJson.decode('{ not json').ok).toBe(false)
    expect(AgreementJson.decode('')).toEqual({ ok: false, error: 'JSON is empty' })
  })
})
