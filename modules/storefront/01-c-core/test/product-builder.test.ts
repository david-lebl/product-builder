import { ConfigureProductCmd } from '@mpb/catalog-core'
import { type HttpExchange, httpExchanges, normalize } from '@mpb/golden'
import { SampleCatalog } from '@mpb/seed'
import { type CategoryId, type Currency, dec, Money, Quantity, Result } from '@mpb/shared'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { describe, expect, it } from 'vitest'
import { productBuilder } from './support.ts'

/** Without what differs between runs: quote ids and times. */
const stable = (value: unknown): unknown =>
  normalize(
    JSON.parse(JSON.stringify(value, (key, v) => (key === 'quoteId' || key === 'calculatedAt' ? undefined : v))),
  )

type Args<M extends keyof StorefrontFacade> = Parameters<StorefrontFacade[M]>

describe('product builder', () => {
  const { storefront } = productBuilder()
  /** The recorded anonymous calls of one builder route. */
  const recorded = (route: string): HttpExchange[] =>
    httpExchanges('storefront').filter(
      x => x.path.endsWith(route) && !x.requestHeaders.Authorization && 'cmd' in Object(x.requestBody),
    )
  const expectRecorded = (answer: Result<unknown, unknown>, x: HttpExchange) => {
    const body = x.responseBody as { error?: unknown }
    expect(stable(answer.ok ? answer.value : answer.error)).toEqual(stable(answer.ok ? body : body.error))
    expect(answer.ok).toBe(x.status === 200)
  }

  it.each(recorded('/builder/quote').map(x => [x.name, x] as const))('quotes like the recorded %s', async (_, x) => {
    const b = x.requestBody as Record<string, unknown>
    const cmd = ConfigureProductCmd.parse(b.cmd)
    const rest = [b.currency, b.speed, undefined, b.promoCode, b.lang] as unknown as [
      Currency,
      Args<'configureAndQuote'>[2],
    ]
    expectRecorded(await storefront.configureAndQuote(cmd, ...rest), x)
  })

  it.each(recorded('/builder/price-matrix').map(x => [x.name, x] as const))('compares like %s', async (_, x) => {
    const b = x.requestBody as { cmd: unknown; quantities: Quantity[]; currency: Currency; promoCode?: string }
    const cmd = ConfigureProductCmd.parse(b.cmd)
    expectRecorded(await storefront.quotePriceMatrix(cmd, b.quantities, b.currency, undefined, b.promoCode), x)
  })

  const flyers = SampleCatalog.catalog.categories['cat-flyers']!
  const preset = flyers.presets[0]!

  it('sorts and deduplicates the quantities of a price matrix and caps it at 12 tiers', async () => {
    const { deps, storefront } = productBuilder()
    const cmd = recorded('/builder/price-matrix')[0]!.requestBody as { cmd: unknown }
    const quantities = [300, 100, 300, ...Array.from({ length: 14 }, (_, i) => 1000 + i)].map(Quantity.unsafe)
    const matrix = Result.orThrow(
      await storefront.quotePriceMatrix(ConfigureProductCmd.parse(cmd.cmd), quantities, 'CZK'),
    )
    expect(matrix.rows.map(r => r.quantity)).toEqual([100, 300, ...Array.from({ length: 10 }, (_, i) => 1000 + i)])
    expect(matrix.rows[0]!.savingsVsSmallestPercent).toBeUndefined()
    // One id for the whole matrix.
    expect(await deps.idSequence.next()).toBe(2)
  })

  it('converts the CZK pricelist for a EUR quote', async () => {
    const quote = async (currency: Currency) =>
      Result.orThrow(await storefront.pricePreset(flyers.id, preset.id, currency)).pricing.effectiveQuote
    const [czk, eur] = [await quote('CZK'), await quote('EUR')]
    expect([czk.currency, eur.currency]).toEqual(['CZK', 'EUR'])
    expect(eur.netTotal.eq(Money.rounded(czk.netTotal.dividedBy(25)))).toBe(true)
    expect(eur.grossTotal.eq(eur.netTotal.plus(eur.tax.taxAmount))).toBe(true)
  })

  it('names the unknown preset', async () => {
    const answer = await storefront.pricePreset(flyers.id, 'preset-missing' as typeof preset.id, 'CZK')
    expect(answer).toEqual({
      ok: false,
      error: { _tag: 'PresetNotFound', categoryId: 'cat-flyers', presetId: 'preset-missing' },
    })
  })

  it('lists enabled showcases of enabled categories by their sort order', async () => {
    const { catalog } = SampleCatalog
    const [first, second, ...others] = Object.values(catalog.showcases).sort((a, b) => a.sortOrder - b.sortOrder)
    const hidden = {
      ...catalog,
      showcases: { ...catalog.showcases, [first!.categoryId]: { ...first!, enabled: false } },
      categories: {
        ...catalog.categories,
        [second!.categoryId]: { ...catalog.categories[second!.categoryId as CategoryId]!, enabled: false },
      },
    }
    const real = productBuilder().deps.catalog
    const { storefront } = productBuilder({ catalog: { ...real, getCatalog: async () => hidden } })
    expect((await storefront.listShowcaseListings()).map(s => s.categoryId)).toEqual(others.map(s => s.categoryId))
  })

  it('looks up exchange rates', async () => {
    expect(Result.orThrow(await storefront.getExchangeRate('CZK', 'EUR')).rate.eq(dec('0.04'))).toBe(true)
  })
})
