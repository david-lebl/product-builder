import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import { OrderAccessKey, OrderStatus } from '@mpb/ordering-core'
import { NonEmptyString } from '@mpb/shared'
import { OrderAccess } from '@mpb/storefront-api'
import { demoPrintReadyFile } from '@mpb/ui-shared'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AppRoute, OrderArtworkSlot, StorefrontApp, type StorefrontState } from '../src/index.ts'
import { expectTranslated, signInJan, storefront } from './support.ts'

/** Uploads a print-ready file as the next revision of an order's artwork. */
async function reupload(state: StorefrontState, access: OrderAccess, artwork: ArtworkSubmissionView): Promise<void> {
  const { trimSize } = artwork.latestRevision.extractedSpecs
  const slot = OrderArtworkSlot.Revision(access, artwork.id, trimSize, undefined)
  state.orderUploads.zone(slot).pick(demoPrintReadyFile(artwork.componentKey, trimSize))
  await state.settled()
  expect(state.orderUploads.stateOf(slot)._tag).toBe('Done')
}

const onAccount = async () => {
  const { state } = await storefront()
  await signInJan(state)
  await state.openAccount()
  await state.settled()
  return { state, page: mount(() => <StorefrontApp state={state} />) }
}

describe('My Account', () => {
  it('invites guests to sign in', async () => {
    const { state } = await storefront({ initialRoute: AppRoute.Account })
    const page = mount(() => <StorefrontApp state={state} />)
    await page.click('main .mp-btn-primary')
    expect(state.authModalOpen()).toBe(true)
    expectTranslated(page.html)
  })

  it('shows the tier, order progress, saved addresses and payment instructions (EN & CS)', async () => {
    const { state, page } = await onAccount()
    const address = (street: string, city: string, postalCode: string) => ({
      street: NonEmptyString.unsafe(street),
      city: NonEmptyString.unsafe(city),
      postalCode: NonEmptyString.unsafe(postalCode),
      countryCode: NonEmptyString.unsafe('CZ'),
    })
    await state.updateMyAddresses(
      address('Revoluční 22', 'Praha 1', '110 00'),
      [address('Květná 8', 'Brno', '602 00'), address('Nádražní 15', 'Ostrava', '702 00')],
      1,
    )
    const customer = state.currentCustomer()!
    expect(customer.billingAddress.street).toBe('Revoluční 22')
    expect(customer.shippingAddresses).toHaveLength(2)
    expect(customer.defaultShippingIndex).toBe(1)

    const order = state.orders()[0]!
    await state.openPaymentInstructions(order, OrderAccess.Mine(order.id))
    expect(page.get('.mp-modal').textContent).toContain(order.orderNumber)
    expect(page.find('.mp-stepper')).toBeDefined()
    for (const text of ['Gold', 'Revoluční 22', 'Nádražní 15']) expect(page.text).toContain(text)
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Fakturační a doručovací adresy')
    expectTranslated(en, page.html)
    await page.click('.mp-modal .mp-icon-btn')
    expect(page.find('.mp-modal')).toBeUndefined()
  })

  it('edits the addresses in place, keeping the typed input mounted', async () => {
    const { state, page } = await onAccount()
    await page.clickText('main button', state.i18n.now('account-edit-addresses'))
    await page.clickText('main button', state.i18n.now('account-add-delivery'))
    const inputs = () => page.all('main .mp-field-row input.mp-input') as HTMLInputElement[]
    const count = state.currentCustomer()!.shippingAddresses.length + 1
    expect(inputs()).toHaveLength(4 * (count + 1))
    const last = inputs().slice(-4)
    const type = (input: HTMLInputElement, value: string) => {
      input.value = value
      input.dispatchEvent(new Event('input', { bubbles: true }))
    }
    type(last[0]!, 'Nová 1')
    expect(inputs().slice(-4)[0]).toBe(last[0])
    await page.clickText('main button', state.i18n.now('account-save-addresses'))
    expect(page.text).toContain('Please fill in all address fields.')
    type(last[1]!, 'Plzeň')
    type(last[2]!, '301 00')
    const makeDefault = page.all('main button').filter(b => b.textContent === state.i18n.now('account-set-default'))
    makeDefault.at(-1)!.click()
    expectTranslated(page.html)
    await page.clickText('main button', state.i18n.now('account-save-addresses'))
    const { shippingAddresses, defaultShippingIndex } = state.currentCustomer()!
    expect(shippingAddresses.at(-1)).toEqual({
      street: 'Nová 1',
      city: 'Plzeň',
      postalCode: '301 00',
      countryCode: 'CZ',
    })
    expect(defaultShippingIndex).toBe(count - 1)
    expect(page.text).toContain('Nová 1')
  })

  it("re-uploads order artwork in the background and refreshes the order's revisions", async () => {
    const { state } = await onAccount()
    const [order, artwork] = state
      .orders()
      .filter(o => OrderStatus.allowsCustomerArtworkUpload(o.status))
      .flatMap(o => (state.orderArtworks()[o.id] ?? []).map(a => [o, a] as const))[0]!
    await reupload(state, OrderAccess.Mine(order.id), artwork)
    const updated = state.orderArtworks()[order.id]?.find(a => a.id === artwork.id)
    expect(updated?.revisionCount).toBe(artwork.revisionCount + 1)
  })
})

describe('guest order link', () => {
  const key = OrderAccessKey.unsafe('demo-guest-order-0901')
  const onLink = async () => {
    const { state } = await storefront({ initialRoute: AppRoute.OrderLink(key) })
    await state.settled()
    return { state, page: mount(() => <StorefrontApp state={state} />) }
  }
  const loaded = (state: StorefrontState) => {
    const linked = state.linkedOrder()
    if (linked._tag !== 'Loaded') throw new Error(`linked order not loaded: ${linked._tag}`)
    return linked
  }

  it('opens the order without signing in and re-uploads its artwork there; a wrong key opens nothing', async () => {
    const { state, page } = await onLink()
    const { order, artworks } = loaded(state)
    expect(order.orderNumber).toBe('ORD-2026-0901')
    expect(state.authSession()).toBeUndefined()
    for (const text of ['Order ORD-2026-0901', 'Private order link', order.customer.email])
      expect(page.text).toContain(text)
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Objednávka ORD-2026-0901')
    expect(page.text).toContain('Soukromý odkaz na objednávku')
    expectTranslated(en, page.html)

    const artwork = artworks[0]!
    await reupload(state, OrderAccess.Link(key), artwork)
    const updated = loaded(state).artworks.find(a => a.id === artwork.id)
    expect(updated?.revisionCount).toBe(artwork.revisionCount + 1)

    await state.navigate(AppRoute.OrderLink(OrderAccessKey.unsafe('not-a-real-order-key')))
    await state.settled()
    expect(state.linkedOrder()._tag).toBe('NotFound')
    expect(page.text).toContain('Tento odkaz na objednávku není platný')
    expect(page.text).not.toContain('ORD-2026-0901')
  })

  it('lets a customer sign in and link the order to their account, which retires the link', async () => {
    const { state, page } = await onLink()
    expect(page.text).toContain('Have an existing account?')
    expect(page.text).toContain('Sign in to link order')
    await signInJan(state)
    await state.settled()
    for (const text of ['Link to your account', 'Link to my account', 'jan@printshoppro.cz'])
      expect(page.text).toContain(text)
    expectTranslated(page.html)

    await page.click('.mp-order-link-claim-btn')
    await state.settled()
    expect(state.route()).toEqual(AppRoute.Account)
    expect(state.orders().map(o => o.orderNumber)).toContain('ORD-2026-0901')
    expect(state.toast.message()).toContain('ORD-2026-0901')
    await state.navigate(AppRoute.OrderLink(key))
    await state.settled()
    expect(state.linkedOrder()._tag).toBe('NotFound')
  })
})
