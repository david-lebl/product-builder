import { Dimension2D, Quantity } from '@mpb/shared'
import { demoPrintReadyFile } from '@mpb/ui-shared'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AppRoute, missingArtwork, StorefrontApp, type StorefrontState } from '../src/index.ts'
import { expectTranslated, flyersId, Main, openCheckout, storefront, uploadDraft } from './support.ts'

const printReady = demoPrintReadyFile(Main, Dimension2D.A5)
const setQuantity = (state: StorefrontState, quantity: number) =>
  state.configurator.updateSpecs(s => ({ ...s, quantity: Quantity.unsafe(quantity) }))
const addDraft = async (state: StorefrontState) => {
  expect(await state.addDraftToCart(state.configurator.draft())).toBe(true)
  return state.cart()!.lines
}

describe('cart lines re-opened in the configurator', () => {
  it('Edit saves the line in place, "Copy as alternative" adds one with its own artwork (EN & CS)', async () => {
    const { state } = await storefront({ initialRoute: AppRoute.Builder(flyersId) })
    const page = mount(() => <StorefrontApp state={state} />)
    const line = (await addDraft(state))[0]!
    expect(missingArtwork(line)).toEqual([Main])
    state.cartDrawerOpen.set(true)
    for (const text of ['Add artwork', 'Edit', 'Copy as alternative'])
      expect(page.get('.mp-drawer').textContent).toContain(text)
    // Instructions change only through Edit.
    expect(page.find('.mp-drawer .mp-production-note-add')).toBeUndefined()

    // The hash echo of the navigation keeps the line loaded.
    await page.click('.mp-drawer .mp-cart-add-artwork')
    const route = state.route()
    expect(route).toEqual(AppRoute.Builder(flyersId))
    await state.navigate(route, false)
    expect(state.configurator.lineMode()).toEqual({
      _tag: 'Edit',
      editedLineId: line.lineId,
      returnTo: 'CartDrawer',
    })
    expect(state.cartDrawerOpen()).toBe(false)
    await state.settled()
    expect(page.text).toContain('Editing an item in your cart')
    expect(page.text).toContain('Save Changes')
    expect(page.text).not.toContain('Quick Order')
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Upravujete položku v košíku')
    expect(page.text).toContain('Uložit změny')
    expectTranslated(en, page.html)
    state.setLanguage('En')

    const artwork = await uploadDraft(state, printReady)
    setQuantity(state, 1000)
    const edited = await addDraft(state)
    expect(edited).toHaveLength(1)
    expect(edited[0]).toMatchObject({ lineId: line.lineId, runQuantity: 1000, artworkIds: { [Main]: artwork!.id } })
    expect(state.configurator.lineMode()).toBeUndefined()

    await state.copyCartLine(line.lineId)
    expect(state.configurator.lineMode()).toEqual({ _tag: 'Copy', sourceLineId: line.lineId })
    expect(state.configurator.draft().artworks[Main]?.id).toBe(artwork!.id)
    expect(page.text).toContain('Alternative of an item in your cart')
    expect(page.text).toContain('Add to Cart')
    setQuantity(state, 250)
    const lines = await addDraft(state)
    expect(lines).toHaveLength(2)
    expect(lines[0]).toEqual(edited[0])
    expect(lines[1]!.runQuantity).toBe(250)
    expect(lines[1]!.artworkIds[Main]).toBeDefined()
    expect(lines[1]!.artworkIds[Main]).not.toBe(artwork!.id)
  })

  it('a line edited from the checkout summary returns to the same checkout', async () => {
    const { state } = await storefront({ initialRoute: AppRoute.Builder(flyersId) })
    const page = mount(() => <StorefrontApp state={state} />)
    const { lineId } = (await addDraft(state))[0]!
    await state.startCartCheckout()
    const session = openCheckout(state)
    session.fullNameRef.set('Anna Nová')
    await page.click('main .mp-cart-add-artwork')
    expect(state.configurator.lineMode()).toMatchObject({ _tag: 'Edit', returnTo: 'Checkout' })
    await uploadDraft(state, printReady)
    const lines = await addDraft(state)
    expect(state.route()).toEqual(AppRoute.Checkout({ _tag: 'FromCart' }))
    expect(state.checkoutSession()).toBe(session)
    expect(session.fullNameRef()).toBe('Anna Nová')
    expect(missingArtwork(lines.find(l => l.lineId === lineId)!)).toEqual([])
    expectTranslated(page.html)
  })
})
