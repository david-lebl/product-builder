import {
  ComponentKey,
  Dimension2D,
  dec,
  FinishId,
  Instant,
  Money,
  Percentage,
  PrintingMethodId,
  QuoteId,
  TaxRate,
} from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  type ChargeLine,
  CustomerPriceAgreement,
  DynamicPricingContext,
  Pricelist,
  PricingSubject,
  ProductionCostSheet,
  PromoCode,
} from '../src/index.ts'
import {
  analyzeMargin,
  type CalculationInput,
  calculate,
  evaluatePromo,
  speedMultiplierSummary,
} from '../src/pricing-engine.ts'
import { quoteOf } from './support.ts'

const now = Instant.unsafe('2026-03-10T12:00:00Z')

const pricelistJson = {
  id: 'czk-2026',
  version: '2026.1',
  currency: 'CZK',
  entries: [
    {
      id: 'mat-art300',
      target: { _tag: 'MaterialRate', materialId: 'art-300' },
      rate: { _tag: 'PerSheet', rate: '6.00' },
    },
    {
      id: 'mat-banner',
      target: { _tag: 'MaterialRate', materialId: 'frontlit-510' },
      rate: {
        _tag: 'TieredArea',
        tiers: [
          { minArea: '0', ratePerSqM: '400.00' },
          { minArea: '10', ratePerSqM: '300.00' },
        ],
        basis: 'TotalJobArea',
      },
    },
    // Distinct ink rates: 4+W/0 vs 4/1 vs 4/4
    ink('uv-inkjet', '4+W', '0', { _tag: 'PerSqMeter', rate: '150.00' }),
    ink('uv-inkjet', '4', '1', { _tag: 'PerSqMeter', rate: '90.00' }),
    ink('digital', '4', '4', { _tag: 'PerSheet', rate: '4.00' }),
    ink('offset', '4', '4', { _tag: 'PerSheet', rate: '2.00' }),
    {
      id: 'setup-offset',
      target: { _tag: 'PrintingMethodRate', printingMethodId: 'offset' },
      phase: 'OneTimeSetup',
      rate: { _tag: 'FlatFee', amount: '1200.00' },
    },
    finish('scoring', { _tag: 'ByDiscreteParam', rates: { 1: '1.00', 2: '1.80' } }),
    finish('grommets', { _tag: 'ByDiscreteParam', rates: { 250: '60.00', 500: '30.00' }, scaleByArea: true }),
    finish('hem', { _tag: 'PerPerimeterMeter', rate: '20.00' }),
    finish('matte-lam', { _tag: 'PerSheet', rate: '5.00' }, true),
    {
      id: 'ver-change',
      target: { _tag: 'VersionChange' },
      phase: 'OneTimeSetup',
      rate: { _tag: 'PerUnit', rate: '150.00' },
    },
  ],
  volumeCurves: [curve({}, '0.85'), curve({ printingMethodId: 'offset' }, '0.60')],
  speedPolicies: {
    Standard: { speed: 'Standard', baseMultiplier: '1.00', subjectToSurge: false },
    Economy: { speed: 'Economy', baseMultiplier: '0.90', subjectToSurge: false },
    Express: {
      speed: 'Express',
      baseMultiplier: '1.35',
      queueThresholds: [{ minUtilisation: '0.80', additionalMultiplier: '0.20' }],
      subjectToSurge: true,
    },
  },
  minimumOrderNet: '250.00',
  taxPolicy: { defaultRate: '21' },
}
const pricelist = Pricelist.parse(pricelistJson)

function ink(printingMethodId: string, frontNotation: string, backNotation: string, rate: object) {
  const target = { _tag: 'InkRate', printingMethodId, inkKey: { frontNotation, backNotation } }
  return { id: `ink-${printingMethodId}-${frontNotation}-${backNotation}`, target, rate }
}
function finish(finishId: string, rate: object, multiplyBySides = false) {
  return { id: `fin-${finishId}`, target: { _tag: 'FinishRate', finishId, multiplyBySides }, rate }
}
function curve(scope: object, multiplierFrom500: string) {
  return {
    scope,
    basis: 'FinishedUnits',
    tiers: [
      { minThreshold: '1', maxThreshold: '499', multiplier: '1.00' },
      { minThreshold: '500', multiplier: multiplierFrom500 },
    ],
  }
}
/** The base pricelist with extra entries / other fields. */
const customised = (extraEntries: object[], fields: object = {}) =>
  Pricelist.parse({ ...pricelistJson, ...fields, entries: [...pricelistJson.entries, ...extraEntries] })

const bannerSubject = (quantity: number, frontNotation: string, backNotation: string) =>
  PricingSubject.parse({
    categoryId: 'banners',
    quantity,
    components: [
      {
        key: 'main',
        materialId: 'frontlit-510',
        printingMethodId: 'uv-inkjet',
        printingProcessKey: 'UVCurableInkjet',
        inkKey: { frontNotation, backNotation },
        unitsPerProduct: 1,
        totalFlatUnits: quantity,
        sheetsUsed: 0,
        guillotineCutsPerSheet: 0,
        areaPerUnitSqM: '1.50',
        perimeterPerUnitM: '5.00',
        finishes: [
          { finishId: 'grommets', finishTypeKey: 'Grommets', discreteParam: 500 },
          { finishId: 'hem', finishTypeKey: 'Hem' },
        ],
      },
    ],
  })

const flyerSubject = (component: object = {}, fields: object = {}) =>
  PricingSubject.parse({
    categoryId: 'flyers',
    quantity: 10,
    ...fields,
    components: [
      {
        key: 'main',
        materialId: 'art-300',
        printingMethodId: 'digital',
        printingProcessKey: 'Digital',
        inkKey: { frontNotation: '4', backNotation: '4' },
        unitsPerProduct: 1,
        totalFlatUnits: 10,
        sheetsUsed: 5,
        guillotineCutsPerSheet: 2,
        areaPerUnitSqM: Dimension2D.areaSqM(Dimension2D.A5).toString(),
        perimeterPerUnitM: Dimension2D.perimeterMeters(Dimension2D.A5).toString(),
        ...component,
      },
    ],
  })

const quote = (subject: PricingSubject, options: Partial<CalculationInput> = {}) =>
  quoteOf({ quoteId: QuoteId.unsafe('q'), subject, pricelist, now, ...options })
const failure = (subject: PricingSubject, options: Partial<CalculationInput> = {}) => {
  const r = calculate({ quoteId: QuoteId.unsafe('q'), subject, pricelist, now, ...options })
  if (r.ok) throw new Error('expected a failure')
  return r.error
}
const amount = (line: ChargeLine | undefined) => line?.total.toFixed(2)
const finishTotal = (lines: readonly ChargeLine[], id: string) =>
  amount(lines.find(l => l.kind._tag === 'FinishCharge' && l.kind.finishId === FinishId.unsafe(id)))

describe('pricing engine', () => {
  it('prices TieredArea by the total job area (10 × 1.5 m² reaches the 10 m² tier) and 4+W/0 apart from 4/1', () => {
    const white = quote(bannerSubject(10, '4+W', '0'))
    const plain = quote(bannerSubject(10, '4', '1'))

    expect(amount(white.componentQuotes[0]!.materialLine)).toBe('4500.00') // 15 m² @ 300
    expect(amount(white.componentQuotes[0]!.inkLine)).toBe('2250.00') // 15 m² @ 150
    expect(amount(plain.componentQuotes[0]!.inkLine)).toBe('1350.00') // 15 m² @ 90
    expect(finishTotal(white.componentQuotes[0]!.finishLines, 'grommets')).toBe('450.00') // 15 m² @ 30
    expect(finishTotal(white.componentQuotes[0]!.finishLines, 'hem')).toBe('1000.00') // 50 m @ 20
    expect(white.netTotal.minus(plain.netTotal).toFixed(2)).toBe('900.00')
    expect(white.tax.taxAmount.eq(TaxRate.taxOnNet(TaxRate.czStandard, white.netTotal))).toBe(true)
    expect(white.grossTotal.eq(white.netTotal.plus(white.tax.taxAmount))).toBe(true)
  })

  it('discounts every variable rate model by an agreement and leaves setup fees alone', () => {
    const agreement = CustomerPriceAgreement.parse({
      target: { _tag: 'SpecificCustomer', customerId: 'cust-vip' },
      currency: 'CZK',
      globalDiscount: '10',
    })
    const base = quote(bannerSubject(10, '4+W', '0'))
    const vip = quote(bannerSubject(10, '4+W', '0'), { agreement })
    expect(amount(vip.componentQuotes[0]!.materialLine)).toBe('4050.00') // 300 → 270
    expect(finishTotal(vip.componentQuotes[0]!.finishLines, 'grommets')).toBe('405.00') // 30 → 27
    expect(vip.netTotal.lt(base.netTotal)).toBe(true)

    const offset = flyerSubject({ printingMethodId: 'offset' })
    expect(amount(quote(offset, { agreement }).setupFees[0])).toBe('1200.00')
    // An agreement in another currency doesn't apply.
    expect(quote(offset, { agreement: { ...agreement, currency: 'EUR' } }).netTotal.eq(quote(offset).netTotal)).toBe(
      true,
    )
  })

  it('applies agreement precedence: fixed rate > material or finish % > category % > global %', () => {
    const terms = {
      target: { _tag: 'TierDefault', tier: 'Gold' },
      currency: 'CZK',
      globalDiscount: '10',
      categoryDiscounts: { flyers: '20' },
      materialDiscounts: { 'art-300': '50' },
      finishDiscounts: { 'matte-lam': '40' },
      minimumOrderOverride: '1',
      customVolumeCurves: [curve({}, '0.10')],
    }
    const subject = flyerSubject({ finishes: [{ finishId: 'matte-lam', finishTypeKey: 'Lamination' }] })
    const unitPrices = (agreementJson: object) => {
      const q = quote(subject, { agreement: CustomerPriceAgreement.parse(agreementJson) })
      const c = q.componentQuotes[0]!
      return [c.materialLine, c.inkLine, c.finishLines[0]].map(l => l?.unitPrice.toFixed(2))
    }
    expect(unitPrices(terms)).toEqual(['3.00', '3.20', '3.00'])
    expect(unitPrices({ ...terms, fixedMaterialRates: { 'art-300': { _tag: 'PerSheet', rate: '5.55' } } })).toEqual([
      '5.55',
      '3.20',
      '3.00',
    ])
    expect(unitPrices({ ...terms, materialDiscounts: {}, finishDiscounts: {} })).toEqual(['4.80', '3.20', '4.00'])
    expect(unitPrices({ ...terms, categoryDiscounts: {}, materialDiscounts: {} })).toEqual(['5.40', '3.60', '3.00'])

    const agreement = CustomerPriceAgreement.parse(terms)
    expect(quote(subject, { agreement }).minimumAdjustment).toBeUndefined()
    const large = flyerSubject({}, { quantity: 500 })
    expect(quote(large, { agreement }).volumeMultiplier.toString()).toBe('0.1')
  })

  it('differentiates Offset and Digital by scoped volume curves and adds a setup fee per extra version', () => {
    const run = (method: string) =>
      quote(
        flyerSubject(
          {
            stockFormatId: 'sra3',
            printingMethodId: method,
            totalFlatUnits: 500,
            sheetsUsed: 125,
            guillotineCutsPerSheet: 3,
            finishes: [
              { finishId: 'scoring', finishTypeKey: 'Scoring', discreteParam: 2 },
              { finishId: 'matte-lam', finishTypeKey: 'Lamination', sideMultiplier: 2 },
            ],
          },
          { quantity: 500, versionCount: 5 },
        ),
      )
    const digital = run('digital')
    const offset = run('offset')
    expect(digital.volumeMultiplier.eq('0.85')).toBe(true)
    expect(offset.volumeMultiplier.eq('0.60')).toBe(true)
    // 4 extra versions × 150
    expect(digital.setupFees).toHaveLength(1)
    expect(digital.setupFees[0]!.kind).toEqual({ _tag: 'VersionChangeCharge', extraVersions: 4 })
    expect(amount(digital.setupFees[0])).toBe('600.00')
    const plates = offset.setupFees.find(
      l =>
        l.kind._tag === 'SetupFee' &&
        l.kind.target._tag === 'PrintingMethodRate' &&
        l.kind.target.printingMethodId === PrintingMethodId.unsafe('offset'),
    )
    expect(amount(plates)).toBe('1200.00')
    // 125 sheets × 2 sides × 5
    expect(finishTotal(digital.componentQuotes[0]!.finishLines, 'matte-lam')).toBe('1250.00')
    // 2 creases: 500 × 1.80
    expect(finishTotal(digital.componentQuotes[0]!.finishLines, 'scoring')).toBe('900.00')
  })

  const busy: DynamicPricingContext = {
    globalUtilisation: dec('0.90'), // +0.20
    busyPeriods: [{ name: 'Christmas', additionalMultiplier: dec('0.80') }],
    expressMultiplierCap: dec('1.80'), // 1.35 + 0.20 + 0.80 = 2.35, capped
  }
  const save10 = PromoCode.parse({
    id: 'save10',
    code: 'SAVE10',
    benefit: { _tag: 'PercentageOff', percent: '10' },
    constraints: { validUntil: '2026-03-10T13:00:00Z' },
    isActive: true,
  })
  const withConstraints = (constraints: object) =>
    PromoCode.parse({ ...JSON.parse(JSON.stringify(save10)), constraints })

  it('caps the Express surge, applies the minimum order floor, then the promo code', () => {
    const express = flyerSubject({}, { speed: 'Express' })
    const q = quote(express, { context: busy, promo: save10 })
    expect(q.speedAdjustment?.kind).toMatchObject({ _tag: 'SpeedAdjustment', speed: 'Express' })
    expect(
      q.speedAdjustment?.kind._tag === 'SpeedAdjustment' && q.speedAdjustment.kind.effectiveMultiplier.eq('1.8'),
    ).toBe(true)
    // 5 × (6 + 4) = 50, × 1.80 = 90, floor 250, promo −25
    expect(amount(q.speedAdjustment)).toBe('40.00')
    expect(amount(q.minimumAdjustment)).toBe('160.00')
    expect(amount(q.promoDiscount)).toBe('-25.00')
    expect(q.netTotal.toFixed(2)).toBe('225.00')

    const expired = withConstraints({ validUntil: '2026-03-10T11:59:00Z' })
    expect(failure(express, { context: busy, promo: expired })).toEqual([{ _tag: 'PromoCodeExpired', code: 'SAVE10' }])
  })

  it('summarises speed multipliers', () => {
    const summary = (speed: 'Express' | 'Standard' | 'Economy', context = busy) => {
      const s = speedMultiplierSummary(speed, pricelist, context)
      return [s.baseMultiplier, s.effectiveMultiplier, s.surchargePercent].map(String)
    }
    expect(summary('Express')).toEqual(['1.35', '1.8', '80'])
    expect(summary('Express', DynamicPricingContext.idle)).toEqual(['1.35', '1.35', '35'])
    expect(summary('Economy')).toEqual(['0.9', '0.9', '-10'])
    const none = Pricelist.parse({ ...pricelistJson, speedPolicies: {} })
    expect(speedMultiplierSummary('Express', none, busy).effectiveMultiplier.eq(1)).toBe(true)
  })

  it('detects below-cost and low-margin selling prices', () => {
    const subject = bannerSubject(10, '4', '1')
    const q = quote(subject)
    const sheet = (rate: string) =>
      ProductionCostSheet.parse({
        currency: 'CZK',
        entries: [
          {
            target: { _tag: 'MaterialRate', materialId: 'frontlit-510' },
            rate: { _tag: 'PerSqMeter', rate },
          },
        ],
        overheadFactor: '1.10',
      })
    const loss = analyzeMargin(subject, q, sheet('500.00'))
    if (!loss.ok) throw new Error('expected an analysis')
    // 15 m² × 500 × 1.1 = 8250 vs 7300
    expect(loss.value.isBelowCost).toBe(true)
    expect(loss.value.marginNet.toFixed(2)).toBe('-950.00')
    expect(loss.value.warnings).toMatchObject([{ _tag: 'BelowProductionCost' }])

    // 15 × 400 × 1.1 = 6600 → margin 700 = 10.61 %
    const low = analyzeMargin(subject, q, sheet('400.00'))
    expect(low.ok && low.value.marginPercent.toFixed(2)).toBe('10.61')
    expect(low.ok && low.value.warnings).toMatchObject([{ _tag: 'LowMargin' }])
    const accepted = analyzeMargin(subject, q, sheet('400.00'), Percentage.unsafe(5))
    expect(accepted.ok && accepted.value.warnings).toEqual([])

    expect(analyzeMargin(subject, q, { ...sheet('1'), currency: 'EUR' })).toEqual({
      ok: false,
      error: { _tag: 'CurrencyMismatch', expected: 'CZK', actual: 'EUR' },
    })
  })

  it('prefers the most specific scope and the exact stock format', () => {
    const material = (scope: object, rate: string, stockFormatId?: string) => ({
      id: `m-${rate}`,
      target: { _tag: 'MaterialRate', materialId: 'art-300', stockFormatId },
      scope,
      rate: { _tag: 'PerSheet', rate },
    })
    const unit = (list: Pricelist, component: object = {}) =>
      quote(flyerSubject(component), { pricelist: list }).componentQuotes[0]!.materialLine.unitPrice.toString()
    const byCategory = material({ categoryId: 'flyers' }, '7')
    const byMethod = material({ printingMethodId: 'digital' }, '8')
    const byBoth = material({ categoryId: 'flyers', printingMethodId: 'digital' }, '9')
    const elsewhere = material({ categoryId: 'banners', printingMethodId: 'digital' }, '99')
    expect(unit(customised([byCategory, elsewhere]))).toBe('7')
    expect(unit(customised([byMethod, byCategory]))).toBe('8')
    expect(unit(customised([byMethod, byBoth, byCategory]))).toBe('9')
    const sheet = customised([byBoth, material({}, '3', 'sra3')])
    expect(unit(sheet, { stockFormatId: 'sra3' })).toBe('3')
    expect(unit(sheet, { stockFormatId: 'b2' })).toBe('9')
  })

  it('charges order-level rates and deduplicated setup fees in a stable order', () => {
    const flat = (id: string, target: object, amount: string, phase = 'VariableDiscountable') => ({
      id,
      target,
      phase,
      rate: { _tag: 'FlatFee', amount },
    })
    const list = customised([
      { id: 'cat', target: { _tag: 'CategoryRate', categoryId: 'flyers' }, rate: { _tag: 'PerUnit', rate: '0.125' } },
      flat('proc', { _tag: 'PrintingProcessRate', processKey: 'Digital' }, '11'),
      flat('fold', { _tag: 'FoldRate', foldKey: 'Half' }, '12'),
      flat('bind', { _tag: 'BindingRate', bindingKey: 'Glue' }, '13'),
      flat('s-type', { _tag: 'FinishTypeRate', finishTypeKey: 'Lamination' }, '21', 'OneTimeSetup'),
      flat('s-score-type', { _tag: 'FinishTypeRate', finishTypeKey: 'Scoring' }, '22', 'OneTimeSetup'),
      flat('s-score', { _tag: 'FinishRate', finishId: 'scoring' }, '23', 'OneTimeSetup'),
      flat('s-method', { _tag: 'PrintingMethodRate', printingMethodId: 'digital' }, '24', 'OneTimeSetup'),
      flat('s-fold', { _tag: 'FoldRate', foldKey: 'Half' }, '25', 'OneTimeSetup'),
      flat('s-bind', { _tag: 'BindingRate', bindingKey: 'Glue' }, '26', 'OneTimeSetup'),
      { id: 'cut', target: { _tag: 'GuillotineCutting' }, rate: { _tag: 'PerUnit', rate: '0.125' } },
    ])
    const finishes = [
      { finishId: 'gloss-lam', finishTypeKey: 'Lamination' },
      { finishId: 'matte-lam', finishTypeKey: 'Lamination' },
      { finishId: 'scoring', finishTypeKey: 'Scoring', discreteParam: 1 },
    ]
    const one = flyerSubject({ finishes }, { foldKey: 'Half', bindingKey: 'Glue' })
    const subject = { ...one, components: [one.components[0]!, { ...one.components[0]!, key: ComponentKey.Cover }] }
    const q = quote(subject, { pricelist: list })
    expect(q.orderCharges.map(l => [l.kind._tag, amount(l)])).toEqual([
      ['PrintingProcessCharge', '11.00'],
      ['CategoryCharge', '1.25'], // unit price shown 0.13, total from the exact rate
      ['FoldCharge', '12.00'],
      ['BindingCharge', '13.00'],
    ])
    expect(q.orderCharges[1]!.unitPrice.toString()).toBe('0.13')
    expect(q.setupFees.map(amount)).toEqual(['23.00', '21.00', '24.00', '25.00', '26.00'])
    // 2 cuts × 0.125 = 0.25 per sheet × 5
    expect(amount(q.componentQuotes[0]!.cuttingLine)).toBe('1.25')
  })

  it('picks volume curves by specificity, then press sheets > area > units, skipping empty metrics', () => {
    const flatCurve = (basis: string, multiplier: string, scope: object = {}) => ({
      scope,
      basis,
      tiers: [{ minThreshold: '0', multiplier }],
    })
    const multiplier = (curves: object[], component: object = {}) =>
      quote(flyerSubject(component), {
        pricelist: customised([], { volumeCurves: curves }),
      }).volumeMultiplier.toString()
    const units = flatCurve('FinishedUnits', '0.9')
    const area = flatCurve('TotalAreaSqM', '0.8')
    const sheets = flatCurve('TotalPressSheets', '0.7')
    expect(multiplier([units, area, sheets])).toBe('0.7')
    expect(multiplier([units, area, sheets], { sheetsUsed: 0 })).toBe('0.8')
    expect(multiplier([units, sheets, flatCurve('FinishedUnits', '0.6', { categoryId: 'flyers' })])).toBe('0.6')
    expect(multiplier([flatCurve('FinishedUnits', '0.6', { categoryId: 'banners' })])).toBe('1')
    expect(multiplier([])).toBe('1')
  })

  it('accumulates the failures of every component', () => {
    const list = customised([
      finish('spool', { _tag: 'PerLinearMeter', rate: '3' }),
      {
        id: 'tiny',
        target: { _tag: 'MaterialRate', materialId: 'tiny' },
        rate: { _tag: 'TieredArea', tiers: [{ minArea: '1000', ratePerSqM: '1' }] },
      },
    ])
    const finishes = [
      { finishId: 'scoring', finishTypeKey: 'Scoring' },
      { finishId: 'scoring', finishTypeKey: 'Scoring', discreteParam: 9 },
      { finishId: 'spool', finishTypeKey: 'Spool' },
    ]
    const a = flyerSubject({ materialId: 'unknown', finishes }).components[0]!
    const b = flyerSubject({ materialId: 'tiny' }).components[0]!
    const errors = failure({ ...flyerSubject(), components: [a, b] }, { pricelist: list })
    expect(errors.map(e => e._tag)).toEqual([
      'MissingMaterialRate',
      'MissingDiscreteParam',
      'MissingDiscreteRate',
      'MissingLinearLength',
      'NoMatchingAreaTier',
    ])
  })

  it('charges per linear metre and by minimum billable area', () => {
    const list = customised([
      finish('spool', { _tag: 'PerLinearMeter', rate: '3' }),
      {
        id: 'vinyl',
        target: { _tag: 'MaterialRate', materialId: 'vinyl' },
        rate: { _tag: 'PerSqMeter', rate: '100', minBillableArea: '1' },
      },
    ])
    const c = quote(
      flyerSubject({
        materialId: 'vinyl',
        finishes: [{ finishId: 'spool', finishTypeKey: 'Spool', linearMeters: '1.5' }],
      }),
      { pricelist: list },
    ).componentQuotes[0]!
    expect(amount(c.materialLine)).toBe('100.00') // 0.3108 m² billed as 1 m²
    expect(amount(c.finishLines[0])).toBe('45.00') // 1.5 m × 10 × 3
  })

  it('reports every violated promo constraint', () => {
    const promo = {
      ...withConstraints({
        validFrom: '2026-03-11T00:00:00Z',
        maxUses: 1,
        currentUses: 1,
        minimumOrderNet: '1000',
        allowedCategories: ['posters'],
        allowedSegments: ['Agency'],
        allowedCustomerIds: ['cust-1'],
      }),
      isActive: false,
    }
    const r = evaluatePromo(promo, [flyerSubject().categoryId], Money.unsafe(10), 'CZK', { now })
    expect(!r.ok && r.error.map(e => ('reason' in e ? e.reason : e._tag))).toEqual([
      'PromoCodeInactive',
      'PromoCodeExpired',
      'PromoCodeUsageLimitReached',
      'Order net total below minimum',
      "Categories 'flyers' not eligible",
      'Customer segment not eligible',
      'Customer not eligible',
    ])
  })

  it('evaluates fixed-amount and free-delivery promos', () => {
    const evaluate = (benefit: object, net: number) =>
      evaluatePromo(
        PromoCode.parse({ id: 'p', code: 'P', benefit, constraints: {}, isActive: true }),
        [],
        Money.unsafe(net),
        'CZK',
        { now },
      )
    const fixed = (currency: string) => ({ _tag: 'FixedAmountOff', amount: { amount: '100', currency } })
    const capped = evaluate(fixed('CZK'), 60)
    expect(capped.ok && capped.value.discountNet.toString()).toBe('60')
    expect(evaluate(fixed('EUR'), 60)).toEqual({
      ok: false,
      error: [{ _tag: 'CurrencyMismatch', expected: 'CZK', actual: 'EUR' }],
    })
    const free = evaluate({ _tag: 'FreeDelivery' }, 60)
    expect(free.ok && free.value.freeDelivery && free.value.discountNet.isZero()).toBe(true)
  })

  it('knows the lifecycle status of a promo code', () => {
    const status = (constraints: object, isActive = true) =>
      PromoCode.lifecycleStatus({ ...withConstraints(constraints), isActive }, now)
    expect(status({})).toBe('Active')
    expect(status({}, false)).toBe('Inactive')
    expect(status({ validUntil: '2026-03-10T11:59:59Z' })).toBe('Expired')
    expect(status({ maxUses: 2, currentUses: 2 })).toBe('Exhausted')
  })
})
