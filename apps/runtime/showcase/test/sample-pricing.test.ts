import {
  type ComponentSelection,
  ConfigurationId,
  type ConfigureProductCmd,
  type FinishSelection,
  InkConfiguration,
} from '@mpb/catalog-core'
import { createMemoryCatalogService } from '@mpb/catalog-memory'
import { SampleCustomers } from '@mpb/demo-data'
import { DynamicPricingContext } from '@mpb/pricing-core'
import { createMemoryPricingService } from '@mpb/pricing-memory'
import {
  SampleAgreements,
  SampleCatalog,
  SampleCostSheets,
  SamplePricelist,
  SamplePromoCodes,
  SampleRules,
} from '@mpb/seed'
import {
  type CategoryId,
  ComponentKey,
  type Currency,
  createEventBus,
  Dimension2D,
  dec,
  Money,
  Quantity,
  QuoteId,
  TaxRate,
  VersionCount,
} from '@mpb/shared'
import { StorefrontTranslators } from '@mpb/storefront-core'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { configureAndQuote, pricePreset, quotePreset, type Shop } from './pricing-support.ts'
import { defined, must } from './support.ts'

const {
  bannersId,
  businessCardsId,
  coated300gsmId,
  cupsId,
  digitalId,
  flyersId,
  grommetsId,
  gumRopeId,
  matteLaminationId,
  pvc510gId,
  rollUpsId,
  solventInkjetId,
} = SampleCatalog

const createShop = (useSheetCzk = true, capacity: DynamicPricingContext = DynamicPricingContext.idle): Shop => ({
  catalog: createMemoryCatalogService(SampleCatalog.catalog, SampleRules.ruleset),
  pricing: createMemoryPricingService(createEventBus(), async () => capacity, {
    pricelists: SamplePricelist.defaultPricelists(useSheetCzk),
    agreements: SampleAgreements.all,
    promoCodes: SamplePromoCodes.all,
    costSheets: SampleCostSheets.all,
  }),
})

const mainOnly = (
  id: string,
  categoryId: CategoryId,
  component: Omit<ComponentSelection, 'key' | 'inkConfiguration'>,
  [width, height]: [number, number],
  quantity: number,
): ConfigureProductCmd => ({
  configurationId: ConfigurationId.unsafe(id),
  categoryId,
  components: [{ key: ComponentKey.Main, inkConfiguration: InkConfiguration.cmyk4_0, ...component }],
  specs: {
    dimensions: { _tag: 'Flat2D', size: Dimension2D.unsafeMm(width, height) },
    quantity: Quantity.unsafe(quantity),
    versionCount: VersionCount.single,
    deliveryFormat: { _tag: 'CutSingles' },
  },
})
const money = (raw: string) => Money.unsafe(raw)

describe('sample pricing', () => {
  afterEach(() => void vi.useRealTimers())

  it('prices every preset of all 15 categories in USD, CZK per area and CZK per press sheet', async () => {
    const priceAll = async (currency: Currency, useSheetCzk: boolean) => {
      const shop = createShop(useSheetCzk)
      const quotes = []
      for (const category of Object.values(SampleCatalog.catalog.categories))
        for (const preset of category.presets)
          quotes.push((await pricePreset(shop, category.id, preset.id, { currency })).quote)
      return quotes
    }
    const usd = await priceAll('USD', false)
    const czk = [await priceAll('CZK', false), await priceAll('CZK', true)]

    expect(usd.length).toBeGreaterThanOrEqual(20)
    for (const { netTotal, grossTotal, tax } of usd) {
      expect(netTotal.gt(0)).toBe(true)
      expect(tax.taxAmount.isZero()).toBe(true)
      expect(grossTotal).toEqual(netTotal)
    }
    for (const quotes of czk) {
      expect(quotes).toHaveLength(usd.length)
      for (const { netTotal, grossTotal, tax } of quotes) {
        expect(netTotal.gt(0)).toBe(true)
        expect(tax.rate).toEqual(TaxRate.czStandard)
        expect(grossTotal.gt(netTotal)).toBe(true)
      }
    }
  })

  it('bills press sheets, guillotine cuts, setup, double-sided lamination and VAT with the CZK sheet pricelist', async () => {
    const shop = createShop()
    const cards = (id: string, finishes: FinishSelection[] = []) =>
      mainOnly(
        id,
        businessCardsId,
        { materialId: coated300gsmId, printingMethodId: digitalId, finishes },
        [85, 55],
        100,
      )
    const { quote } = await configureAndQuote(shop, cards('cfg-bc-100'), 'q-basic')
    const component = defined(quote.componentQuotes[0])
    // 85×55 mm + 3 mm bleed with 2 mm gutters on SRA3 (320×450 mm): 21 per sheet, so 100 cards take 5 sheets.
    expect(component.sheetsUsed).toBe(5)
    expect(component.materialLine.total).toEqual(money('70.00')) // 5 sheets × 14
    expect(component.inkLine?.total).toEqual(money('10.00')) // 5 sheets × 2 (4/0)
    expect(component.cuttingLine?.total).toEqual(money('10.00')) // 20 cuts × 0.10 × 5 sheets
    expect(quote.setupFees.map(f => f.total)).toContainEqual(money('200.00'))
    expect(quote.netTotal).toEqual(money('290.00'))
    expect(quote.tax.taxAmount).toEqual(money('60.90'))
    expect(quote.grossTotal).toEqual(money('350.90'))

    const lamination = async (requestedSide: 'Front' | 'Both') => {
      const cmd = cards(`cfg-bc-${requestedSide}`, [{ finishId: matteLaminationId, requestedSide }])
      return (await configureAndQuote(shop, cmd, `q-${requestedSide}`)).quote.componentQuotes[0]?.finishLines[0]?.total
    }
    expect(await lamination('Front')).toEqual(money('30.00')) // 5 sheets × 6
    expect(await lamination('Both')).toEqual(money('60.00')) // twice the single-sided price
  })

  it('prices a PVC banner by total job area, grommet spacing and running metres of gum rope', async () => {
    const shop = createShop()
    const banner = async (size: [number, number], quantity: number, spacingMm: number, ropeMeters: number) => {
      const id = `ban-${size[0]}-${quantity}-${spacingMm}`
      const cmd = mainOnly(
        `cfg-${id}`,
        bannersId,
        {
          materialId: pvc510gId,
          printingMethodId: solventInkjetId,
          finishes: [
            { finishId: grommetsId, params: { _tag: 'Grommets', spacingMm } },
            { finishId: gumRopeId, params: { _tag: 'LinearLength', lengthMeters: dec(ropeMeters) } },
          ],
        },
        size,
        quantity,
      )
      const component = defined((await configureAndQuote(shop, cmd, `q-${id}`)).quote.componentQuotes[0])
      const finish = (finishId: string, finishTypeKey: string) =>
        defined(
          component.finishLines.find(
            ({ kind }) =>
              kind._tag === 'FinishCharge' && kind.finishId === finishId && kind.finishTypeKey === finishTypeKey,
          ),
        ).total
      return {
        material: component.materialLine,
        rope: finish(gumRopeId, 'RopeAccessory'),
        grommets: finish(grommetsId, 'Grommets'),
      }
    }
    const small500 = await banner([1000, 1000], 1, 500, 4)
    const small300 = await banner([1000, 1000], 1, 300, 4)
    const large = await banner([4000, 1500], 2, 500, 6)

    expect(small500.material.unitPrice).toEqual(money('555.00')) // 1 m²: the first tier
    expect(large.material.unitPrice).toEqual(money('355.00')) // 4 × 1.5 m × 2 = 12 m²: the tier from 10 m²
    expect(large.material.total).toEqual(money('4260.00'))
    expect(small500.grommets).toEqual(money('40.00'))
    expect(small300.grommets).toEqual(money('60.00')) // denser grommets cost more per m²
    expect(small500.rope).toEqual(money('72.00')) // 4 m × 18
  })

  it('bills a roll-up graphic per m² and its unprinted stand per unit, and UV ink on cups per unit', async () => {
    const shop = createShop()
    const economy = (await pricePreset(shop, rollUpsId, 'preset-rollup-economy-85x200')).quote
    const premium = (await pricePreset(shop, rollUpsId, 'preset-rollup-premium-100x200')).quote
    const mug = (await pricePreset(shop, cupsId, 'preset-cup-travel-uv')).quote

    const main = defined(economy.componentQuotes.find(c => c.key === ComponentKey.Main))
    const stand = defined(economy.componentQuotes.find(c => c.key === ComponentKey.Stand))
    expect(main.materialLine.total).toEqual(money('399.50')) // 0.85 × 2 m × 235
    expect(main.inkLine).toBeDefined()
    expect(stand.materialLine.total).toEqual(money('590.00'))
    expect(stand.inkLine).toBeUndefined()
    expect(premium.netTotal.gt(economy.netTotal)).toBe(true)
    // The category-scoped UV rate: 28 per unit × 20.
    expect(mug.componentQuotes[0]?.inkLine).toMatchObject({ unitPrice: money('28.00'), total: money('560.00') })
  })

  it('applies customer agreements, promo code conditions, the express surge and the margin analysis', async () => {
    vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-06-01T10:00:00Z') })
    const shop = createShop(true, {
      ...DynamicPricingContext.idle,
      globalUtilisation: dec('0.75'),
      busyPeriods: [{ name: 'Pre-Christmas', additionalMultiplier: dec('0.10') }],
    })
    const premium = 'preset-bc-premium'
    const cards = async (options: Parameters<typeof pricePreset>[3] = {}) =>
      (await pricePreset(shop, businessCardsId, premium, options)).quote
    const refused = async (
      options: Parameters<typeof pricePreset>[3],
      preset = premium,
      categoryId = businessCardsId,
    ) => !(await quotePreset(shop, categoryId, preset, options)).ok

    const walkIn = await pricePreset(shop, businessCardsId, premium)
    const walkInNet = walkIn.quote.netTotal
    const megaCorp = await cards({
      customerId: SampleCustomers.megaCorpId,
      customerTier: 'Platinum',
      customerSegment: 'Agency',
    })
    expect(megaCorp.netTotal.lt(walkInNet)).toBe(true)

    expect((await cards({ promoCode: 'SAVE10' })).netTotal.lt(walkInNet)).toBe(true)
    expect((await cards({ promoCode: 'FLAT100' })).promoDiscount?.total).toEqual(money('-100.00'))
    expect(await refused({ promoCode: 'FLAT100' }, 'preset-bc-basic')).toBe(true) // below the minimum order
    expect((await cards({ promoCode: 'CARDS10' })).promoDiscount).toBeDefined()
    expect(await refused({ promoCode: 'CARDS10' }, 'preset-flyers-standard', flyersId)).toBe(true)
    const vip = await cards({ promoCode: 'VIP25', customerId: SampleCustomers.printShopProId })
    expect(vip.promoDiscount).toBeDefined()
    expect(await refused({ promoCode: 'VIP25', customerId: SampleCustomers.localPrintId })).toBe(true)
    // Expired, not valid yet, used up, switched off.
    for (const promoCode of ['OLDCODE', 'UPCOMING', 'USED100', 'DISABLED'])
      expect(await refused({ promoCode }), promoCode).toBe(true)

    const express = await cards({ speed: 'Express' })
    // 1.35 base + 0.10 (over 50 % used) + 0.15 (over 70 %) + 0.10 busy period
    expect(express.speedAdjustment?.kind).toEqual({
      _tag: 'SpeedAdjustment',
      speed: 'Express',
      effectiveMultiplier: dec('1.70'),
    })
    expect(express.netTotal.gt(walkInNet)).toBe(true)

    const margin = await must(
      shop.pricing.analyzeMargin({
        quoteId: QuoteId.unsafe('q-margin'),
        subject: StorefrontTranslators.toPricingSubject(walkIn.configuration.product, 'Standard'),
        currency: 'CZK',
      }),
    )
    expect(margin.isBelowCost).toBe(false)
    expect(margin.marginNet.gt(0)).toBe(true)
  })
})
