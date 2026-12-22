import { CustomerSegment } from '@mpb/shared'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AdminRoute } from '../src/state/index.ts'
import { CatalogManagerView } from '../src/views/catalog-manager-view.tsx'
import { MarginSimulator, makeSimulatorForm } from '../src/views/pricing/margin-simulator.tsx'
import { PricingManagerView } from '../src/views/pricing-manager-view.tsx'
import { expectNoMissingCopy, setupBackoffice } from './harness.ts'

async function openCatalog(email?: string) {
  const { state } = await setupBackoffice(email)
  await state.navigate(AdminRoute.Catalog)
  return { state, page: mount(() => <CatalogManagerView state={state} />) }
}
async function openPricing(email?: string) {
  const { state } = await setupBackoffice(email)
  await state.navigate(AdminRoute.Pricing)
  return { state, page: mount(() => <PricingManagerView state={state} />) }
}

describe('catalog manager', () => {
  it('renders every tab and a detail in EN & CS', async () => {
    const { page, state } = await openCatalog()
    expect(page.html).toContain('Catalog &amp; Capabilities Inspector')
    for (const lang of ['En', 'Cs'] as const) {
      state.setLanguage(lang)
      const tabs = page.all('.mp-tabs:not(.mp-tabs-sm) .mp-tab')
      expect(tabs.length).toBe(6)
      for (const label of tabs.map(tab => tab.firstElementChild!.textContent!)) {
        await page.clickText('.mp-tab', label)
        expect(page.html).toContain('mp-dt-table')
        // The first round leaves its selection, which a second click would undo
        if (lang === 'En') await page.click('.mp-dt-row')
        expect(page.find('.mp-detail-head'), label).toBeDefined()
        expectNoMissingCopy(page.html)
      }
    }
  })

  it('offers no changes without a managing role', async () => {
    const { page } = await openCatalog('prepress@printshop.cz')
    await page.click('.mp-dt-row')
    expect(page.find('.mp-action-menu-wrap')).toBeUndefined()
    expect(page.text).not.toContain('Edit')
  })
})

describe('margin simulator', () => {
  it('shows the chosen selections and a digit-filtered quantity', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.Pricing)
    const categories = Object.values(state.catalog.peek()!.categories)
      .filter(c => c.presets.length > 0)
      .sort((a, b) => (a.id < b.id ? -1 : 1))
    expect(categories.length).toBeGreaterThan(1)
    // A non-default category and its last preset, so a fallback to the first option would be visible
    const category = categories.at(-1)!
    const preset = category.presets.at(-1)!
    const form = makeSimulatorForm()
    form.category.set(category.id)
    form.preset.set(preset.id)
    form.quantity.set('1200')
    form.currency.set('USD')
    form.speed.set('Express')
    form.tier.set('Gold')
    const page = mount(() => <MarginSimulator state={state} form={form} />)
    const { html } = page
    for (const value of [category.id, preset.id, 'USD', 'Express', 'Gold'])
      expect(html).toContain(`value="${value}" selected`)
    for (const value of ['CZK', 'None']) expect(html).not.toContain(`value="${value}" selected`)
    expect(html).toContain('inputmode="numeric"')
    expect(html).not.toContain('type="number"')
  })

  it('shows price, cost and margin, and follows later changes of the inputs', async () => {
    const { page, state } = await openPricing()
    const { categories } = state.catalog.peek()!
    const category = Object.values(categories).find(c => c.id === 'cat-business-cards')!
    await page.fill('select', category.id)
    await page.clickText('button', 'Calculate Margin')
    const first = page.text
    expect(first).toContain('CZK')
    expectNoMissingCopy(page.html)
    await page.fill('input[inputmode=numeric]', '5000')
    expect(page.text).not.toBe(first)
  })
})

describe('pricing manager', () => {
  it('renders every tab in EN & CS', async () => {
    const { page, state } = await openPricing()
    expect(page.text).toContain('Margin Simulator')
    for (const lang of ['En', 'Cs'] as const) {
      state.setLanguage(lang)
      for (const tab of ['simulator', 'promos', 'agreements', 'pricelists', 'costs']) {
        state.pricingFocusTab.set(tab)
        expectNoMissingCopy(page.html)
        if (tab === 'promos') expect(page.text).toContain(lang === 'En' ? 'Lifecycle' : 'Stav kódu')
        if (['promos', 'agreements', 'pricelists'].includes(tab)) expect(page.html).toContain('mp-dt-table')
      }
    }
  })

  it('opens agreements narrowed to a customer from the customer screen', async () => {
    const { state } = await setupBackoffice()
    await state.navigate(AdminRoute.Customers)
    const customer = state.customers.peek().find(c => CustomerSegment.isB2b(c.segment))!
    // The screen may have been visited before
    const page = mount(() => <PricingManagerView state={state} />)
    await state.openCustomerPricing(customer.id)
    expect(state.pricingFocusTab.peek()).toBe('agreements')
    expect(state.pricingFocusCustomerId.peek()).toBe(customer.id)
    expect(page.html).toContain('mp-dt-table')
    expect(page.text).toContain('Filtered for customer')
    await page.clickText('button', '+ ')
    expect(page.html).toContain(`value="${customer.id}" selected`)
    await page.clickText('button', 'Show All Agreements')
    expect(page.text).not.toContain('Filtered for customer')
  })

  it('edits and deletes an agreement from its detail', async () => {
    const { page, state } = await openPricing()
    state.pricingFocusTab.set('agreements')
    const count = state.agreements.peek().length
    await page.click('.mp-dt-row')
    await page.click('.mp-action-menu-wrap > button')
    await page.clickText('.mp-action-menu-item', state.i18n.t('adm-pri-agr-edit'))
    expect(page.html).toContain('Product category discounts')
    await page.click('.mp-action-menu-wrap > button')
    await page.click('.mp-action-menu-item-danger')
    await page.clickText('.mp-modal button', 'Delete')
    expect(state.agreements.peek().length).toBe(count - 1)
    expect(page.find('.mp-detail-head')).toBeUndefined()
  })

  it('creates a promo code', async () => {
    const { page, state } = await openPricing()
    state.pricingFocusTab.set('promos')
    await page.clickText('.mp-dt-controls button', '+ ')
    await page.fill('input[placeholder=SPRING20]', 'spring25')
    await page.clickText('.mp-dt-detail-body button', 'Create Promo Code')
    const promo = state.promoCodes.peek().find(p => p.code === 'SPRING25')
    expect(promo).toMatchObject({ isActive: true, benefit: { _tag: 'PercentageOff' } })
    expect(page.find('.mp-dt-detail-body')).toBeUndefined()
    expect(page.text).toContain('SPRING25')
  })

  it('offers no changes without a managing role', async () => {
    const { page, state } = await openPricing('prepress@printshop.cz')
    state.pricingFocusTab.set('agreements')
    expect(page.text).toContain('Read-Only')
    await page.click('.mp-dt-row')
    expect(page.find('.mp-action-menu-wrap')).toBeUndefined()
  })
})
