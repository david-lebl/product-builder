import { CartView } from '@mpb/ordering-core'
import { Money } from '@mpb/shared'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it } from 'vitest'
import { AppRoute, ShippingChoice, StorefrontApp } from '../src/index.ts'
import { checkoutOfDraft, eventually, expectTranslated, openCheckout, signInJan, storefront } from './support.ts'

const onBuilder = () => storefront({ initialRoute: AppRoute.Builder() })

describe('cart drawer & checkout', () => {
  it('pins the checkout button in the drawer footer; the mobile dock expands and echoes errors', async () => {
    const { state } = await storefront()
    const category = Object.values(state.catalogRef().categories).find(c => c.enabled && c.presets.length > 0)!
    const page = mount(() => <StorefrontApp state={state} />)
    await state.addPresetToCart(category.id, category.presets[0]!.id)
    for (const part of ['grabber', 'header', 'body', 'footer']) expect(page.find(`.mp-drawer-${part}`)).toBeDefined()
    expect(page.get('.mp-drawer-footer').textContent).toContain('Proceed to Checkout')
    expect(page.html.indexOf('mp-drawer-body')).toBeLessThan(page.html.indexOf('mp-drawer-footer'))
    expectTranslated(page.html)
    state.setLanguage('Cs')
    expect(page.get('.mp-drawer-footer').textContent).toContain('Přejít k pokladně')
    expectTranslated(page.html)
    state.setLanguage('En')

    await page.click('.mp-drawer-cta')
    expect(page.find('.mp-split-aside.mp-dock-aside')).toBeDefined()
    expect(page.get('.mp-dock-bar .mp-dock-cta').textContent).toBe('Place Order')
    expect(page.find('.mp-dock-sheet')).toBeUndefined()
    expectTranslated(page.html)
    await page.click('.mp-dock-toggle')
    expect(page.find('.mp-dock-sheet')).toBeDefined()
    expect(page.find('.mp-dock-backdrop')).toBeDefined()
    // A validation error collapses the dock and is echoed right above its bar.
    await page.click('.mp-dock-cta')
    expect(page.find('.mp-dock-error')).toBeDefined()
    expect(page.find('.mp-dock-sheet')).toBeUndefined()
    state.setLanguage('Cs')
    expect(page.get('.mp-dock-cta').textContent).toBe('Odeslat objednávku')
    expectTranslated(page.html)
  })

  it('steps copies, applies and removes a promo code, and empties the cart in the drawer', async () => {
    const { state } = await onBuilder()
    const page = mount(() => <StorefrontApp state={state} />)
    await state.addDraftToCart(state.configurator.draft())
    await page.clickText('.mp-drawer button', '+')
    expect(state.cart()?.lines[0]?.copies).toBe(2)
    await page.clickText('.mp-drawer .mp-pill', 'SAVE10')
    expect(page.get('.mp-drawer').textContent).toContain('−')
    expect(CartView.appliedPromoCode(state.cart()!)).toBe('SAVE10')
    // The line's own "Remove" comes first.
    page
      .all('.mp-drawer button')
      .findLast(b => b.textContent === 'Remove')
      ?.click()
    await eventually(() => expect(state.cart()?.appliedPromo).toBeUndefined())
    await page.fill('.mp-drawer .mp-input', 'NOPE')
    await page.clickText('.mp-drawer button', 'Apply')
    expect(state.cartError()).toBeDefined()
    expect(page.get('.mp-drawer').textContent).toContain(state.cartError())
    await page.clickText('.mp-drawer button', 'Clear')
    expect(state.cart()).toBeUndefined()
    expect(page.get('.mp-drawer').textContent).toContain('empty')
    expectTranslated(page.html)
  })

  it('SAVE10, a bank transfer with its QR code, and the order in the account history', async () => {
    const { state } = await onBuilder()
    await signInJan(state)
    const page = mount(() => <StorefrontApp state={state} />)
    await state.addDraftToCart(state.configurator.draft())
    const full = state.cart()!
    expect(full.lines).toHaveLength(1)
    await state.applyCartPromo('SAVE10')
    const reduced = state.cart()!
    expect(CartView.appliedPromoCode(reduced)).toBe('SAVE10')
    expect(Money.isPositive(reduced.promoDiscountNet)).toBe(true)
    expect(reduced.netTotal.lt(full.netTotal)).toBe(true)

    await state.startCartCheckout()
    const session = openCheckout(state)
    session.selectedPay.set('BankTransferQR')
    await session.submitOrder()
    const { order, paymentInstructions } = session.confirmationRef()!
    if (paymentInstructions._tag !== 'BankTransferQR') throw new Error(paymentInstructions._tag)
    expect(paymentInstructions.iban).toMatch(/^CZ/)
    expect(page.text).toContain(paymentInstructions.iban)
    expect(page.find('main svg')).toBeDefined()
    expect(state.cart()).toBeUndefined()
    expectTranslated(page.html)

    await page.clickText('main button', 'My Orders')
    await state.settled()
    expect(state.orders().map(o => o.orderNumber)).toContain(order.orderNumber)
    expect(page.text).toContain(order.orderNumber)
    expectTranslated(page.html)
  })

  it('offers guests to sign in and fills contact & billing from the account (EN & CS)', async () => {
    const { state } = await onBuilder()
    const session = await checkoutOfDraft(state)
    expect([session.fullNameRef(), session.emailRef()]).toEqual(['', ''])
    const page = mount(() => <StorefrontApp state={state} />)
    expect(page.text).toContain('Already have an account?')
    state.setLanguage('Cs')
    expect(page.text).toContain('Už u nás máte účet?')
    expectTranslated(page.html)
    state.setLanguage('En')

    await signInJan(state)
    await state.settled()
    expect(state.checkoutSession()).toBe(session)
    expect(session.emailRef()).toBe('jan@printshoppro.cz')
    expect(session.icoRef()).toBe('12345601')
    for (const field of [session.fullNameRef, session.billStreetRef, session.billCityRef]) expect(field()).not.toBe('')
    expect(page.text).not.toContain('Already have an account?')
    expect(page.text).toContain('details filled from your account')
    expectTranslated(page.html)
  })

  it('company buyers: ARES fills company & billing from the IČO, invalid ids are caught before submit', async () => {
    const { state } = await onBuilder()
    const session = await checkoutOfDraft(state)
    const page = mount(() => <StorefrontApp state={state} />)
    expect(page.text).not.toContain('Load from ARES')
    await page.clickText('.mp-seg button', 'Company')
    expect(page.text).toContain('Load from ARES')
    expect(page.text).toContain('Buying as')
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Načíst z ARES')
    expect(page.text).toContain('Nakupuji jako')
    expectTranslated(en, page.html)
    state.setLanguage('En')

    // Typing a complete, valid IČO looks the company up by itself.
    const ico = '.mp-lookup-field input'
    await page.fill(ico, '2899112')
    expect(session.companyLookup.status()._tag).toBe('Idle')
    await page.fill(ico, '28991125')
    expect(session.companyLookup.status()._tag).toBe('Found')
    expect(session.companyRef()).toBe('Atelier Nova s.r.o.')
    expect(session.dicRef()).toBe('CZ28991125')
    expect([session.billStreetRef(), session.billCityRef()]).toEqual(['Korunní 2569/108', 'Praha 10'])
    expect(page.text).toContain('filled in from ARES')

    // A wrong check digit is reported immediately, and submit is blocked client-side.
    await page.fill(ico, '28991126')
    expect(session.companyLookup.status()._tag).toBe('Failed')
    session.fullNameRef.set('Tereza Králová')
    session.emailRef.set('tereza@ateliernova.cz')
    await session.submitOrder()
    expect(session.errorRef()).toContain('Invalid IČO')
    expect(session.confirmationRef()).toBeUndefined()
  })

  it("prefills the cart's promo code, applies a new one to cart & preview and removes a cleared one", async () => {
    const { state } = await onBuilder()
    const session = await checkoutOfDraft(state)
    const page = mount(() => <StorefrontApp state={state} />)
    expect(page.text).toContain('Promo Code')
    expect(Money.isZero(session.previewRef()!.promoDiscountNet)).toBe(true)
    session.promoOverride.set('SAVE10')
    await session.applyPromo()
    expect(Money.isPositive(session.previewRef()!.promoDiscountNet)).toBe(true)
    expect(CartView.appliedPromoCode(state.cart()!)).toBe('SAVE10')

    await state.startCartCheckout()
    const again = openCheckout(state)
    expect(again.promoOverride()).toBe('SAVE10')
    again.promoOverride.set('')
    await again.applyPromo()
    expect(CartView.appliedPromoCode(state.cart()!)).toBeUndefined()
    expect(Money.isZero(again.previewRef()!.promoDiscountNet)).toBe(true)
  })

  it("offers saved delivery addresses as a one-click picker, starting with the account's default (EN & CS)", async () => {
    const { state } = await onBuilder()
    await signInJan(state)
    const session = await checkoutOfDraft(state)
    const courier = session.optionsRef()!.deliveryOptions.find(o => o.available && !o.isPickup)!
    session.selectedDeliv.set(courier)
    const saved = session.savedShipRef()
    expect(saved.map(s => [s.address.street, s.isDefault])).toEqual([
      ['Průmyslová 45, Sklad B', true],
      ['Vinohradská 10', false],
    ])
    const choice = () =>
      ShippingChoice.of(
        session.sameShipRef(),
        saved,
        session.shipStreetRef(),
        session.shipCityRef(),
        session.shipPostalRef(),
        session.shipCountryRef(),
      )
    expect(choice()).toEqual({ _tag: 'Saved', index: 0 })

    const page = mount(() => <StorefrontApp state={state} />)
    const active = () => page.get('.mp-option-card-active.mp-ship-choice').textContent
    for (const text of ['Ship to', 'Different address', 'Vinohradská 10']) expect(page.text).toContain(text)
    expect(active()).toContain('Průmyslová 45, Sklad B')
    const en = page.html
    state.setLanguage('Cs')
    expect(page.text).toContain('Doručit na')
    expect(page.text).toContain('Jiná adresa')
    expectTranslated(en, page.html)
    state.setLanguage('En')

    await page.clickText('.mp-ship-choice', 'Vinohradská 10')
    expect(session.sameShipRef()).toBe(false)
    expect([session.shipCityRef(), session.shipPostalRef(), session.shipCountryRef()]).toEqual(['Praha', '12000', 'CZ'])
    expect(choice()).toEqual({ _tag: 'Saved', index: 1 })
    expect(active()).toContain('Vinohradská 10')
    // "Different address" clears the fields for a one-off address.
    await page.clickText('.mp-ship-choice', 'Different address')
    expect([session.sameShipRef(), session.shipStreetRef()]).toEqual([false, ''])
    expect(choice()).toEqual({ _tag: 'Other' })
    await page.click('.mp-ship-choice')
    expect(choice()).toEqual({ _tag: 'SameAsBilling' })
  })

  it('a quick order says that it leaves the cart alone, and a guest can follow the placed order', async () => {
    const { state } = await onBuilder()
    await state.startQuickOrder(state.configurator.draft())
    const session = openCheckout(state)
    const page = mount(() => <StorefrontApp state={state} />)
    expect(session.source._tag).toBe('QuickSingleLine')
    expect(page.text).toContain(state.i18n.now('checkout-quick-banner'))
    expect(page.find('main .mp-cart-add-artwork')).toBeUndefined()
    for (const [placeholder, value] of [
      ['Jan Novák', 'Anna Nová'],
      ['jan@example.com', 'anna@example.com'],
      ['Vodičkova 12', 'Dlouhá 1'],
      ['Praha', 'Brno'],
      ['11000', '60200'],
    ] as const)
      await page.fill(`main input[placeholder="${placeholder}"]`, value)
    await page.click('.mp-dock-aside .mp-btn-lg')
    expect(session.errorRef()).toBeUndefined()
    expect(session.confirmationRef()?.order.customer.fullName).toBe('Anna Nová')
    expect(page.find('.mp-order-link-claim')).toBeDefined()
    await page.clickText('main button', state.i18n.now('confirm-btn-order-link'))
    await state.settled()
    expect(state.linkedOrder()._tag).toBe('Loaded')
    expectTranslated(page.html)
  })
})
