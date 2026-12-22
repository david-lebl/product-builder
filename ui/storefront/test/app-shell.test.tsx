import { ref } from '@mpb/ui-kit'
import { mount, renderHtml } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AppRoute, StorefrontApp } from '../src/index.ts'
import { expectTranslated, signInJan, storefront } from './support.ts'

describe('StorefrontApp shell', () => {
  it('links the backoffice only when given its address, and notes the demo only in the demo', async () => {
    const { state, i18n } = await storefront()
    const note = i18n.now('footer-static-note')
    expect(note).toMatch(/^Running 100% client-side/)
    const prod = renderHtml(() => <StorefrontApp state={state} adminHref="admin/" />)
    expect(prod).toContain('href="admin/"')
    expect(prod).not.toContain(note)
    const demo = renderHtml(() => <StorefrontApp state={state} adminHref="#/admin" showDemoNote />)
    expect(demo).toContain('href="#/admin"')
    expect(demo).toContain(note)
    const bare = renderHtml(() => <StorefrontApp state={state} />)
    expect(bare).not.toContain('admin/')
    expect(bare).not.toContain('#/admin')
  })

  it('shows the network progress bar only while requests are in flight', async () => {
    const { state, i18n } = await storefront()
    const inFlight = ref(0)
    const page = mount(() => <StorefrontApp state={state} networkActivity={inFlight} />)
    expect(page.find('.mp-net-bar')).toBeUndefined()
    inFlight.set(2)
    expect(page.get('.mp-net-bar').outerHTML).toContain('role="progressbar"')
    expect(page.get('.mp-net-bar').outerHTML).toContain('aria-busy="true"')
    expect(page.html).toContain('Loading…')
    i18n.setLanguage('Cs')
    expect(page.html).toContain('Načítání…')
    expectTranslated(page.html)
    expect(renderHtml(() => <StorefrontApp state={state} />)).not.toContain('mp-net-bar')
  })

  it('opens the mobile menu under the header; its items navigate and close it', async () => {
    const { state } = await storefront()
    const page = mount(() => <StorefrontApp state={state} designStudioHref="editor/index.html" adminHref="admin/" />)
    await page.click('.mp-mobile-only button')
    expect(page.get('.mp-header .mp-mobile-menu').textContent).toContain('Sign In')
    expect(page.find('.mp-mobile-menu a[href="editor/index.html"]')).toBeDefined()
    expect(page.find('.mp-mobile-menu a[href="admin/"]')).toBeDefined()
    await signInJan(state)
    expect(page.get('.mp-mobile-menu').textContent).toContain('Gold')
    await page.clickText('.mp-mobile-menu button', 'My Account')
    expect(state.route()).toEqual(AppRoute.Account)
    expect(page.find('.mp-mobile-menu')).toBeUndefined()
  })
})

describe('CatalogView', () => {
  it('lists all 15 showcase listings in EN and CS', async () => {
    const { state } = await storefront()
    const page = mount(() => <StorefrontApp state={state} />)
    expect(state.listingsRef()).toHaveLength(15)
    for (const { categoryId } of state.listingsRef())
      expect(page.find(`[data-mp-product-card="${categoryId}"]`), categoryId).toBeDefined()
    expect(page.html).toContain('PrintCraft Studio')
    expect(page.html).toContain('Business Cards')
    expect(page.html).toContain('https://images.unsplash.com/photo-1628891439478-c613e85af7d6')
    expect(page.html).toContain('mp-product-img')
    expectTranslated(page.html)
    state.setLanguage('Cs')
    expect(page.html).toContain('Vizitky')
    expect(page.html).toContain('Košík')
    expectTranslated(page.html)
  })

  it("the whole card opens the product; its own buttons are not swallowed by the card's click", async () => {
    const { state } = await storefront()
    const page = mount(() => <StorefrontApp state={state} />)
    await page.click('[data-mp-product-card] .mp-btn-primary')
    expect(state.route()._tag).toBe('Builder')
    await state.openCatalog()
    await page.click('[data-mp-product-card]')
    expect(state.route()._tag).toBe('ProductDetail')
  })

  it('searches and filters by group, and keeps both while other pages are shown', async () => {
    const { state } = await storefront()
    const page = mount(() => <StorefrontApp state={state} />)
    const cards = () => page.all('[data-mp-product-card]').length
    await page.fill('.mp-search-input', 'business')
    const found = cards()
    expect(found).toBeGreaterThan(0)
    expect(found).toBeLessThan(15)
    await page.click('[data-mp-product-card]')
    await state.openCatalog()
    expect(cards()).toBe(found)
    await page.fill('.mp-search-input', 'no such product')
    expect(cards()).toBe(0)
    await page.clickText('button', 'Clear')
    expect(cards()).toBe(15)
    await page.click('[role="group"] .mp-pill')
    expect(cards()).toBeLessThan(15)
  })
})
