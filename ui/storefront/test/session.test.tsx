import { LoginIdentifier, SessionToken } from '@mpb/identity-core'
import { NonEmptyString, Result } from '@mpb/shared'
import { createShowcaseRuntime } from '@mpb/showcase'
import { ShopperSession } from '@mpb/storefront-api'
import { mount } from '@mpb/ui-testkit'
import { describe, expect, it, vi } from 'vitest'
import { AppRoute, StorefrontApp } from '../src/index.ts'
import { expectTranslated, signInJan, storefront } from './support.ts'

describe('sign-in', () => {
  it('works passwordless with an IČO and the static demo inbox', async () => {
    const { storefront: client, otpInbox } = await createShowcaseRuntime()
    const ico = LoginIdentifier.CompanyRegNo(NonEmptyString.unsafe('12345601'))
    const challenge = Result.orThrow(await client.requestCustomerOtp(ico, 'En'))
    const code = await otpInbox.codeFor(challenge.challengeId)
    if (!code) throw new Error('no code in the demo inbox')
    const guest = ShopperSession.token(await client.startSession())
    const { session } = Result.orThrow(await client.verifyOtp(guest, challenge.challengeId, code))
    expect(session.customer?.company?.legalName).toContain('Print Shop Pro')
  })

  it('the dialog sends a code, offers it from the demo inbox and signs in with it', async () => {
    const runtime = await createShowcaseRuntime()
    const { state } = await storefront({
      client: runtime.storefront,
      demoOtpCode: async id => runtime.otpInbox.codeFor(id),
    })
    const page = mount(() => <StorefrontApp state={state} />)
    await page.clickText('header button', 'Sign In')
    await page.fill('.mp-modal input', 'not-an-email')
    await page.clickText('.mp-modal button', 'Send')
    expect(page.get('.mp-modal').textContent).toContain('Error')
    await page.clickText('.mp-modal button', 'IČO')
    await page.click('.mp-modal .mp-btn-lg')
    expect(page.get('.mp-modal').textContent).not.toContain('Error')
    expectTranslated(page.html)
    await page.click('.mp-modal .mp-btn-sm')
    await page.click('.mp-modal .mp-btn-primary')
    expect(state.currentCustomer()?.company?.legalName).toContain('Print Shop Pro')
    expect(page.find('.mp-modal')).toBeUndefined()
    expect(page.get('header').textContent).toContain('Gold')
  })

  it('the dialog signs in with a password and says why it cannot', async () => {
    const { state } = await storefront({ lang: 'Cs' })
    state.authModalOpen.set(true)
    const page = mount(() => <StorefrontApp state={state} />)
    await page.click('.mp-modal .mp-pill')
    await page.fill('.mp-modal input[type="password"]', 'wrong')
    await page.click('.mp-modal .mp-btn-lg')
    expect(state.currentCustomer()).toBeUndefined()
    expect(page.get('.mp-modal').textContent).toContain('Error')
    // A demo account fills the form.
    await page.clickText('.mp-modal .mp-option-card', 'MegaCorp')
    await page.click('.mp-modal .mp-btn-lg')
    expect(state.currentCustomer()?.tier).toBe('Platinum')
    expectTranslated(page.html)
  })
})

describe('sessions', () => {
  it('a reload resumes the saved session with its cart; signing in keeps the cart, signing out drops it', async () => {
    const { storefront: client } = await createShowcaseRuntime()
    const onSessionPersist = vi.fn()
    const { state: first } = await storefront({ client, initialRoute: AppRoute.Builder(), onSessionPersist })
    expect(await first.addDraftToCart(first.configurator.draft())).toBe(true)
    expect(onSessionPersist).toHaveBeenLastCalledWith(first.sessionToken())

    const { state } = await storefront({ client, savedSession: first.sessionToken() })
    expect(state.cart()?.lines).toHaveLength(1)
    const { state: stale } = await storefront({ client, savedSession: SessionToken.unsafe('expired') })
    expect(stale.cart()).toBeUndefined()

    const { session } = await signInJan(state)
    expect(state.cart()?.lines).toHaveLength(1)
    expect(state.cart()?.owner).toEqual({ _tag: 'Customer', customerId: session.customer!.id })
    await state.signOut()
    expect(state.cart()).toBeUndefined()
    expect(state.sessionToken()).not.toBe(ShopperSession.token(session))
  })

  it('refreshing on My Account loads the orders and artworks of the resumed session', async () => {
    const { storefront: client } = await createShowcaseRuntime()
    const { state: before } = await storefront({ client })
    await signInJan(before)
    const { state } = await storefront({
      client,
      initialRoute: AppRoute.Account,
      savedSession: before.sessionToken(),
    })
    await state.settled()
    const orders = state.orders()
    expect(orders).not.toEqual([])
    expect(Object.keys(state.orderArtworks()).sort()).toEqual(orders.map(o => o.id).sort())
    const page = mount(() => <StorefrontApp state={state} />)
    for (const { orderNumber } of orders) expect(page.text).toContain(orderNumber)
    expectTranslated(page.html)
  })
})
