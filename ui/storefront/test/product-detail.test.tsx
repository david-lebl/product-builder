import type { PresetId, ProductCategory } from '@mpb/catalog-core'
import { type CategoryId, LocalizedString, Money, Quantity } from '@mpb/shared'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { ConfiguratorController, type QuoteStatus } from '@mpb/ui-configurator'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AppRoute, StorefrontApp, type StorefrontState } from '../src/index.ts'
import { eventually, expectTranslated, gate, ready, storefront } from './support.ts'

const firstListing = (state: StorefrontState): ProductCategory =>
  state.catalogRef().categories[state.listingsRef()[0]!.categoryId]!
const withSeveralPresets = (state: StorefrontState): ProductCategory =>
  Object.values(state.catalogRef().categories).find(c => c.enabled && c.presets.length > 1)!

const allOf = <A,>(ids: readonly string[], value: A): Record<string, A> =>
  Object.fromEntries(ids.map(id => [id, value]))

describe('ProductDetailView', () => {
  it('quotes every preset; custom configuration leads, presets are a quick start', async () => {
    const { state } = await storefront()
    const category = firstListing(state)
    const page = mount(() => <StorefrontApp state={state} />)
    await state.openProductDetail(category.id)
    await state.settled()
    expect(category.presets.length).toBeGreaterThan(0)
    expect(Object.keys(state.presetQuotes())).toHaveLength(category.presets.length)
    for (const quote of Object.values(state.presetQuotes()))
      expect(Money.isPositive(ready(quote).pricing.effectiveQuote.grossTotal)).toBe(true)
    const en = page.html
    for (const text of ['Configure your own', 'mp-pd-quick', 'Add to Cart', LocalizedString.text(category.name, 'En')])
      expect(en).toContain(text)
    expect(en).toContain('mp-pd-path-primary')
    expect(en.indexOf('mp-pd-path-primary')).toBeLessThan(en.indexOf('mp-pd-quick'))
    state.setLanguage('Cs')
    expect(page.html).toContain('Vlastní konfigurace')
    expectTranslated(en, page.html)
  })

  it('an unknown product says so', async () => {
    const { state } = await storefront()
    const page = mount(() => <StorefrontApp state={state} />)
    await state.openProductDetail('no-such-product' as CategoryId)
    expect(page.text).toContain('no-such-product')
    expectTranslated(page.html)
  })

  it("never waits for route loads, and a superseded page's late quotes never overwrite the newer one", async () => {
    const held = gate()
    let slowId: CategoryId | undefined
    const hold = (id: CategoryId) => (id === slowId ? held.opened : Promise.resolve())
    const { state } = await storefront({
      wrap: client => ({
        pricePreset: async (...args) => {
          await hold(args[0])
          return client.pricePreset(...args)
        },
        quotePriceMatrix: async (...args) => {
          await hold(args[0].categoryId)
          return client.quotePriceMatrix(...args)
        },
      }),
    })
    const catalog = state.catalogRef()
    const available = (c: ProductCategory) =>
      c.presets.filter(p => ConfiguratorController.isPresetAvailable(p, catalog)).map(p => p.id)
    const [slow, fast] = state
      .listingsRef()
      .map(l => catalog.categories[l.categoryId]!)
      .filter(c => c.enabled && available(c).length > 0)
    slowId = slow!.id

    // The slow product's quotes are held: navigating there still returns, with its presets loading …
    await state.openProductDetail(slow!.id)
    await eventually(() => expect(Object.keys(state.presetQuotes())).not.toEqual([]))
    expect(Object.values(state.presetQuotes()).every(q => q._tag === 'Loading')).toBe(true)
    // … and so does the next navigation, which supersedes the slow page's load.
    await state.openProductDetail(fast!.id)
    await state.settled()
    expect(state.route()).toEqual(AppRoute.ProductDetail(fast!.id))
    const quotes = state.presetQuotes()
    expect(Object.keys(quotes).sort()).toEqual(available(fast!).sort())
    expect(Object.values(quotes).every(q => q._tag === 'Ready')).toBe(true)
    expect(Object.keys(state.presetMatrices()).sort()).toEqual(available(fast!).sort())
    expect(Object.values(state.presetMatrices()).some(m => m._tag === 'Loading')).toBe(false)
    // Releasing the slow product's requests must not bring its quotes back.
    held.open()
    await state.settled()
    expect(state.presetQuotes()).toEqual(quotes)
  })

  it('the quick-start quantity re-prices the preset, flows into the cart and resets on re-entry', async () => {
    const { state } = await storefront()
    const { id, presets } = firstListing(state)
    const preset = presets[0]!
    const quantity = Quantity.unsafe(preset.defaultSpecs.quantity * 4)
    const gross = () => ready(state.presetQuotes()[preset.id]).pricing.effectiveQuote.grossTotal
    await state.openProductDetail(id)
    await state.settled()
    const before = gross()
    const page = mount(() => <StorefrontApp state={state} />)
    await page.fill('.mp-pd-qty-input', String(quantity))
    await state.settled()
    expect(gross().gt(before)).toBe(true)
    expect(page.find('.mp-pd-qty')).toBeDefined()
    expect(page.text).toContain(`${quantity} pcs`)
    // Not a quantity: the field shows the current one again.
    await page.fill('.mp-pd-qty-input', '0')
    expect((page.get('.mp-pd-qty-input') as HTMLInputElement).value).toBe(String(quantity))

    await state.addPresetToCart(id, preset.id)
    expect(state.cart()?.lines.map(l => l.runQuantity)).toContain(quantity)

    // A same-route hashchange echo must not wipe the loaded prices or the quick-start selection.
    const [quotes, matrices] = [state.presetQuotes(), state.presetMatrices()]
    expect(matrices).not.toEqual({})
    await state.navigate(AppRoute.ProductDetail(id), false)
    expect(state.presetQuotes()).toEqual(quotes)
    expect(state.presetMatrices()).toEqual(matrices)
    expect(state.presetQuantities()[preset.id]).toBe(quantity)

    await state.openCatalog()
    await state.openProductDetail(id)
    expect(state.presetQuantities()).toEqual({})
  })

  it('shows skeletons per preset while quotes load and fills each preset independently', async () => {
    const { state } = await storefront()
    const category = withSeveralPresets(state)
    await state.openProductDetail(category.id)
    await state.settled()
    const quotes = state.presetQuotes()
    const ids = Object.keys(quotes)
    const loading: QuoteStatus = { _tag: 'Loading' }
    expect(ids.length).toBeGreaterThan(1)
    const page = mount(() => <StorefrontApp state={state} />)
    state.presetQuotes.set(allOf(ids, loading))
    state.presetMatrices.set(allOf(ids, { _tag: 'Loading' }))
    expect(page.find('.mp-skel-price')).toBeDefined()
    expect(page.find('.mp-skel-matrix')).toBeDefined()
    expect(page.text).toContain('Loading prices…')
    expect(page.text).not.toContain('Calculating...')
    expect(page.find('.mp-pd-price')).toBeUndefined()
    // The first preset's quote arrived: its price renders while the others keep their skeletons.
    const first = category.presets[0]!.id
    state.presetQuotes.update(q => ({ ...q, [first]: quotes[first]! }))
    expect(page.find('.mp-pd-price.mp-num')).toBeDefined()
    expect(page.find('.mp-skel-inline')).toBeDefined()
    // Switching language re-prices the page; hold it on loading again for the Czech check.
    state.setLanguage('Cs')
    await state.settled()
    state.presetQuotes.set(allOf(ids, loading))
    expect(page.text).toContain('Načítám ceny…')
    expectTranslated(page.html)
  })

  it('places the price matrix below the details; a picked cell flows into the cart', async () => {
    const { state } = await storefront()
    const { id, presets } = firstListing(state)
    const page = mount(() => <StorefrontApp state={state} />)
    await state.openProductDetail(id)
    await state.settled()
    expect(page.html).toContain('Quantity &amp; Speed Price Matrix')
    expect(page.html.indexOf('mp-pd-details')).toBeLessThan(page.html.indexOf('mp-price-matrix'))
    expectTranslated(page.html)
    state.setPresetQuantityAndSpeed(id, presets[0]!.id, Quantity.unsafe(1000), 'Economy')
    await state.settled()
    await state.addPresetToCart(id, presets[0]!.id)
    expect(state.cart()?.lines).toMatchObject([{ runQuantity: 1000, speed: 'Economy' }])
    state.setLanguage('Cs')
    expect(page.text).toContain('Cenová matice nákladu a rychlosti')
    expectTranslated(page.html)
  })

  it('selecting a preset switches the buy box, the comparison and the builder link to it', async () => {
    const { state } = await storefront()
    const category = withSeveralPresets(state)
    await state.openProductDetail(category.id)
    await state.settled()
    const page = mount(() => <StorefrontApp state={state} />)
    const second = LocalizedString.text(category.presets[1]!.name, 'En')
    await page.clickText('[role="radio"]', second)
    expect(page.get('[role="radio"][aria-checked="true"]').textContent).toContain(second)
    expect(page.get('.mp-pd-compare-card-active').textContent).toContain(second)
    await page.click('.mp-pd-path-primary')
    expect(state.route()).toEqual(AppRoute.Builder(category.id, category.presets[1]!.id))
  })
})

describe('re-pricing', () => {
  it("prices only the changed preset again; the configurator's matrix reloads for a new catalog, not for a speed", async () => {
    const priced: PresetId[] = []
    let matrices = 0
    const counting = (client: StorefrontFacade): Partial<StorefrontFacade> => ({
      pricePreset: (...args) => {
        priced.push(args[1])
        return client.pricePreset(...args)
      },
      quotePriceMatrix: (...args) => {
        matrices++
        return client.quotePriceMatrix(...args)
      },
    })
    const { state } = await storefront({ wrap: counting })
    const category = withSeveralPresets(state)
    const first = category.presets[0]!
    await state.openProductDetail(category.id)
    await state.settled()
    priced.length = 0
    state.setPresetQuantity(category.id, first.id, Quantity.unsafe(first.defaultSpecs.quantity * 2))
    await state.settled()
    expect(priced).toEqual([first.id])

    await state.openBuilder()
    await state.settled()
    matrices = 0
    state.configurator.openPriceMatrix()
    await state.settled()
    expect(matrices).toBe(1)
    state.configurator.updateSpeed('Express')
    await state.settled()
    expect(matrices).toBe(1)
    state.configurator.updateCatalog(state.catalogRef())
    await state.settled()
    expect(matrices).toBe(2)
  })
})
