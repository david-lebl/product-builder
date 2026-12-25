import type { ProductDimensions } from '@mpb/catalog-core'
import { Dimension2D, PositiveMm, Quantity } from '@mpb/shared'
import { PriceMatrixView } from '@mpb/ui-shared'
import { mount, renderHtml } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AppRoute, StorefrontApp, storefrontI18n } from '../src/index.ts'
import { expectTranslated, flyersId, ready, signInJan, storefront } from './support.ts'

const onBuilder = async () => {
  const shop = await storefront({ initialRoute: AppRoute.Builder() })
  await shop.state.settled()
  return { ...shop, page: mount(() => <StorefrontApp state={shop.state} />) }
}

describe('builder page', () => {
  it('unlocks B2B dual pricing after a B2B sign-in', async () => {
    const { state, page } = await onBuilder()
    const { configurator } = state
    expect(ready(configurator.quoteStatus()).pricing.savingsNet).toBeUndefined()
    await signInJan(state)
    await state.settled()
    const { savingsNet, walkInBaseQuote, effectiveQuote } = ready(configurator.quoteStatus()).pricing
    expect(savingsNet?.gt(0)).toBe(true)
    expect(effectiveQuote.netTotal.lt(walkInBaseQuote!.netTotal)).toBe(true)
    expect(page.get('header').textContent).toContain('Print Shop Pro')
    expect(page.text).toContain('Instructions for production (optional)')
    expectTranslated(page.html)
  })

  it('switches the live price between CZK and EUR without touching the storefront currency', async () => {
    const { state, page } = await onBuilder()
    const czk = ready(state.configurator.quoteStatus()).pricing.effectiveQuote
    expect(czk.currency).toBe('CZK')
    for (const text of ['Live Price Summary', 'CZK', 'EUR']) expect(page.text).toContain(text)
    expect(page.text).not.toContain('USD')
    state.configurator.setDisplayCurrency('EUR')
    await state.settled()
    const eur = ready(state.configurator.quoteStatus()).pricing.effectiveQuote
    expect(eur.currency).toBe('EUR')
    expect(eur.netTotal.lt(czk.netTotal)).toBe(true)
    expect(page.text).toContain('€')
    expect(state.currency()).toBe('CZK')
    expectTranslated(page.html)
  })

  it('shows a price skeleton while the quote is calculating', async () => {
    const { state, page } = await onBuilder()
    state.configurator.quoteStatus.set({ _tag: 'Loading' })
    expect(page.find('.mp-skel-price')).toBeDefined()
    expect(page.find('.mp-skel-btn')).toBeDefined()
    expect(page.text).toContain('Calculating quote')
  })

  it('numeric inputs filter keystrokes; values off the presets highlight the Custom pill', async () => {
    const { state } = await storefront({ initialRoute: AppRoute.Builder(flyersId) })
    const page = mount(() => <StorefrontApp state={state} />)
    const flat = (size: Dimension2D): ProductDimensions => ({ _tag: 'Flat2D', size })
    const specs = (size: Dimension2D, quantity: number) =>
      state.configurator.updateSpecs(s => ({ ...s, dimensions: flat(size), quantity: Quantity.unsafe(quantity) }))
    specs(Dimension2D.A5, 100)
    // Text inputs with a keystroke filter, not `type="number"` (which scrolls away values and shows spinners).
    expect(page.find('input[type="number"]')).toBeUndefined()
    expect(page.find('input[inputmode="numeric"]')).toBeDefined()
    expect(page.find('input[inputmode="decimal"]')).toBeDefined()
    expect(page.html).not.toContain('>Custom</span>')

    specs({ width: PositiveMm.unsafe(120), height: PositiveMm.unsafe(77) }, 333)
    for (const value of ['333', '120', '77']) expect(page.html).toContain(`value="${value}"`)
    expect(page.find('.mp-pill-active')).toBeDefined()
    expect(page.text).toContain('Custom')
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Vlastní')
    expectTranslated(en, page.html)
    await state.settled()
    expect(ready(state.configurator.quoteStatus()).pricing.effectiveQuote.quantity).toBe(333)
  })

  it('opens the quantity & speed price matrix as a popup and applies a picked cell', async () => {
    const { state, page } = await onBuilder()
    expect(page.get('.mp-matrix-trigger').textContent).toContain('Compare volume prices')
    expect(page.find('.mp-price-matrix')).toBeUndefined()
    await page.click('.mp-matrix-trigger')
    await state.settled()
    expect(page.find('.mp-matrix-modal.mp-price-matrix')).toBeDefined()
    expect(page.text).toContain('Quantity & Speed Price Matrix')
    expect(page.find('.mp-matrix-cell-active')).toBeDefined()
    const matrix = state.configurator.priceMatrix()
    if (matrix._tag !== 'Ready') throw new Error(matrix._tag)
    expect(matrix.matrix.rows).not.toEqual([])
    expect(matrix.matrix.speeds).toHaveLength(3)
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Cenová matice nákladu a rychlosti')
    expectTranslated(en, page.html)

    state.configurator.selectQuantityAndSpeed(Quantity.unsafe(1000), 'Economy')
    await state.settled()
    expect(state.configurator.priceMatrixOpen()).toBe(false)
    expect(state.configurator.draft()).toMatchObject({ specs: { quantity: 1000 }, speed: 'Economy' })
    expect(ready(state.configurator.quoteStatus()).pricing.effectiveQuote.quantity).toBe(1000)
  })

  it('searches materials in the combo box, in EN and CS', async () => {
    const { state, page } = await onBuilder()
    expect(page.find('.mp-combo-trigger')).toBeDefined()
    expect(page.find('.mp-combo-panel')).toBeUndefined()
    state.configurator.materialPicker.openAt(0)
    state.configurator.materialPicker.query.set('gloss')
    expect(page.find('.mp-combo-panel .mp-combo-option')).toBeDefined()
    expect(page.find('.mp-combo-mark')).toBeDefined()
    expect(page.text).toContain('materials')
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('materiálů')
    expectTranslated(en, page.html)
    state.configurator.materialPicker.close()
    expect(page.find('.mp-combo-panel')).toBeUndefined()
  })
})

describe('PriceMatrixView', () => {
  it('renders a grid-shaped skeleton with a polite live label while it loads', () => {
    const html = renderHtml(() => (
      <PriceMatrixView
        status={{ _tag: 'Loading' }}
        selectedQuantity={Quantity.unsafe(100)}
        selectedSpeed="Standard"
        i18n={storefrontI18n('En')}
        lang="En"
        subtitle=""
        onSelect={() => {}}
      />
    ))
    expect(html).toContain('mp-skel-matrix')
    expect(html).toContain('aria-live="polite"')
    expect(html).toContain('Calculating volume tiers')
    expect(html).not.toContain('mp-matrix-cell-btn')
    expect(html.match(/mp-skel-cell/g)!.length % 3, 'a column per speed').toBe(0)
  })
})
