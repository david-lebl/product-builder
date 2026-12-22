import {
  CustomerPriceAgreement,
  DynamicPricingContext,
  Pricelist,
  type PriceQuoteCmd,
  PricingSubject,
  ProductionCostSheet,
  PromoCode,
} from '@mpb/pricing-core'
import { CustomerId, createEventBus, DiscountCodeId, dec, Instant, Money, QuoteId, Result } from '@mpb/shared'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryPricingService } from '../src/index.ts'

const now = '2026-03-10T12:00:00.000Z'
beforeEach(() => void vi.useFakeTimers({ toFake: ['Date'], now: new Date(now) }))
afterEach(() => void vi.useRealTimers())

const pricelist = (currency: string) =>
  Pricelist.parse({
    id: `pl-${currency}`,
    version: '1',
    currency,
    entries: [
      { id: 'm', target: { _tag: 'MaterialRate', materialId: 'art-300' }, rate: { _tag: 'PerUnit', rate: '10' } },
    ],
    speedPolicies: {
      Express: {
        speed: 'Express',
        baseMultiplier: '1.5',
        queueThresholds: [{ minUtilisation: '0.8', additionalMultiplier: '0.2' }],
      },
    },
    taxPolicy: { defaultRate: '21' },
  })
const agreement = (target: object, globalDiscount: string) =>
  CustomerPriceAgreement.parse({ target, currency: 'CZK', globalDiscount })
const promo = (code: string, fields: object = {}) =>
  PromoCode.parse({
    id: `dc-${code.toLowerCase()}`,
    code,
    benefit: { _tag: 'PercentageOff', percent: '10' },
    constraints: {},
    isActive: true,
    ...fields,
  })
const subject = (materialId = 'art-300') =>
  PricingSubject.parse({
    categoryId: 'flyers',
    quantity: 10,
    components: ['main', 'cover'].map(key => ({
      key,
      materialId,
      unitsPerProduct: 1,
      totalFlatUnits: 10,
      sheetsUsed: 0,
      guillotineCutsPerSheet: 0,
      areaPerUnitSqM: '0.03',
      perimeterPerUnitM: '0.7',
    })),
  })
const cmd = (fields: Partial<PriceQuoteCmd> = {}): PriceQuoteCmd => ({
  quoteId: QuoteId.unsafe('q-1'),
  subject: subject(),
  currency: 'CZK',
  ...fields,
})

function setup() {
  const eventBus = createEventBus()
  let context = DynamicPricingContext.idle
  const service = createMemoryPricingService(eventBus, async () => context, {
    pricelists: [pricelist('USD'), pricelist('CZK')],
    agreements: [
      agreement({ _tag: 'SpecificCustomer', customerId: 'vip' }, '50'),
      agreement({ _tag: 'TierDefault', tier: 'Gold' }, '20'),
    ],
    promoCodes: [promo('SAVE10', { constraints: { maxUses: 1 } }), promo('OFF', { isActive: false })],
    costSheets: [
      ProductionCostSheet.parse({
        currency: 'CZK',
        entries: [{ target: { _tag: 'MaterialRate', materialId: 'art-300' }, rate: { _tag: 'PerUnit', rate: '4' } }],
      }),
    ],
  })
  return {
    service,
    events: eventBus.subscribe(),
    setContext: (c: DynamicPricingContext) => {
      context = c
    },
  }
}

describe('pricing service', () => {
  it('quotes and publishes QuoteIssued', async () => {
    const { service, events } = setup()
    const q = Result.orThrow(await service.quote(cmd()))
    expect(q.netTotal.toString()).toBe('200')
    expect(q.calculatedAt).toBe(now)
    expect(events.drain()).toEqual([
      {
        _tag: 'QuoteIssued',
        quoteId: 'q-1',
        pricelistId: 'pl-CZK',
        currency: 'CZK',
        netTotal: q.netTotal,
        grossTotal: q.grossTotal,
        occurredAt: now,
      },
    ])
  })

  it("prefers the customer's agreement over the tier's", async () => {
    const { service } = setup()
    const net = async (fields: Partial<PriceQuoteCmd>) =>
      Result.orThrow(await service.quote(cmd(fields))).netTotal.toString()
    expect(await net({ customerId: CustomerId.unsafe('vip'), customerTier: 'Gold' })).toBe('100')
    expect(await net({ customerId: CustomerId.unsafe('other'), customerTier: 'Gold' })).toBe('160')
    expect(await net({ customerTier: 'Gold' })).toBe('160')
    expect(await net({ customerId: CustomerId.unsafe('other') })).toBe('200')
  })

  it('reports a single failure as itself and several as PricingValidationFailed', async () => {
    const { service, events } = setup()
    const missing = (componentKey: string) => ({ _tag: 'MissingMaterialRate', materialId: 'x', componentKey })
    const both = subject('x')
    expect(await service.quote(cmd({ subject: both }))).toEqual({
      ok: false,
      error: { _tag: 'PricingValidationFailed', errors: [missing('main'), missing('cover')] },
    })
    const single = { ...both, components: both.components.slice(0, 1) }
    expect(await service.quote(cmd({ subject: single }))).toEqual({ ok: false, error: missing('main') })
    const noPricelist = { ok: false, error: { _tag: 'PricelistNotFound', currency: 'EUR' } }
    expect(await service.quote(cmd({ currency: 'EUR' }))).toEqual(noPricelist)
    expect(await service.speedMultipliers('EUR')).toEqual(noPricelist)
    expect(await service.quote(cmd({ promoCode: 'nope' }))).toEqual({
      ok: false,
      error: { _tag: 'PromoCodeNotFound', code: 'nope' },
    })
    expect(events.drain()).toEqual([])
  })

  it('evaluates and redeems promo codes', async () => {
    const { service } = setup()
    const evaluate = (code: string) =>
      service.evaluatePromoCode({ code, orderNetTotal: Money.unsafe('99.99'), categoryIds: [], currency: 'CZK' })
    const evaluated = Result.orThrow(await evaluate(' save10 '))
    expect(evaluated.discountNet.toString()).toBe('10')
    expect((await service.quote(cmd({ promoCode: 'save10' }))).ok).toBe(true)
    await service.redeemPromoCode(evaluated.codeId)
    expect(await evaluate('SAVE10')).toEqual({
      ok: false,
      error: { _tag: 'PromoCodeUsageLimitReached', code: 'SAVE10' },
    })
    expect(await evaluate('OFF')).toEqual({ ok: false, error: { _tag: 'PromoCodeInactive', code: 'OFF' } })
  })

  it('analyses margins against the cost sheet of the currency', async () => {
    const { service } = setup()
    const analysis = Result.orThrow(await service.analyzeMargin(cmd()))
    expect(analysis.productionCostNet.toString()).toBe('80')
    expect(analysis.marginPercent.toString()).toBe('150')
    expect(await service.analyzeMargin(cmd({ currency: 'USD' }))).toEqual({
      ok: false,
      error: { _tag: 'PricelistNotFound', currency: 'USD' },
    })
  })

  it('re-reads the shop-floor load for every speed summary', async () => {
    const { service, setContext } = setup()
    const express = async () => Result.orThrow(await service.speedMultipliers('CZK'))[0]!
    expect((await express()).surchargePercent.toString()).toBe('50')
    setContext({ ...DynamicPricingContext.idle, globalUtilisation: dec('0.9') })
    expect((await express()).surchargePercent.toString()).toBe('70')
    expect(Result.orThrow(await service.speedMultipliers('CZK')).map(s => s.speed)).toEqual([
      'Express',
      'Standard',
      'Economy',
    ])
  })

  it('administers promo codes: stamps creation, keeps it on edits, toggles, sorts newest first, deletes', async () => {
    const { service } = setup()
    const created = Result.orThrow(await service.savePromoCode(promo('NEW')))
    expect(created.createdAt).toBe(now)
    vi.setSystemTime(new Date('2026-04-01T00:00:00Z'))
    expect(Result.orThrow(await service.savePromoCode(promo('NEW'))).createdAt).toBe(now)
    const explicit = Instant.unsafe('2026-03-20T00:00:00Z')
    await service.savePromoCode(promo('MID', { createdAt: explicit }))
    expect((await service.listPromoCodes()).map(p => p.code)).toEqual(['MID', 'NEW', 'OFF', 'SAVE10'])

    expect(Result.orThrow(await service.setPromoCodeActive(created.id, false)).isActive).toBe(false)
    expect(await service.setPromoCodeActive(DiscountCodeId.unsafe('gone'), true)).toEqual({
      ok: false,
      error: { _tag: 'PromoCodeNotFound', code: 'gone' },
    })
    await service.deletePromoCode(created.id)
    expect(await service.listPromoCodes()).toHaveLength(3)
  })

  it('administers pricelists, agreements and cost sheets', async () => {
    const { service } = setup()
    expect((await service.listPricelists()).map(p => p.currency)).toEqual(['CZK', 'USD'])
    await service.savePricelist({ ...pricelist('CZK'), entries: [] })
    expect((await service.quote(cmd())).ok).toBe(false)

    const [first] = await service.listAgreements()
    await service.saveAgreement({ ...first!, globalDiscount: undefined })
    expect(await service.listAgreements()).toHaveLength(2)
    await service.deleteAgreement(first!.target, 'CZK')
    expect(await service.listAgreements()).toHaveLength(1)

    await service.saveCostSheet(ProductionCostSheet.parse({ currency: 'USD' }))
    await service.saveCostSheet(ProductionCostSheet.parse({ currency: 'CZK' }))
    expect((await service.listCostSheets()).map(s => s.currency)).toEqual(['CZK', 'USD'])
  })
})
