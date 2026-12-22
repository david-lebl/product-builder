import type { Uploader } from '@mpb/artwork-core'
import { CustomerView } from '@mpb/customers-core'
import { AuthSession, type IdentityError, type SessionToken } from '@mpb/identity-core'
import { type AsyncResult, err, ok, Result, type Shopper } from '@mpb/shared'
import type { ShopperSession, SignedIn } from '@mpb/storefront-api'
import { type Answer, type StorefrontFacadeDeps, wrap } from './support.ts'

/** The caller behind a storefront session: the shopper owning cart & drafts, and their session view (with the customer
 * account when signed in).
 */
export type Caller = { shopper: Shopper; session: ShopperSession; customer: CustomerView | undefined }

export type Sessions = ReturnType<typeof createSessions>

/** Whose artwork limits apply to `customer`'s uploads. */
export const uploaderOf = (customer: CustomerView | undefined): Uploader =>
  customer && CustomerView.isActiveB2b(customer) ? 'B2b' : 'Standard'

export function createSessions({ identity, customers, artwork, designs, carts }: StorefrontFacadeDeps) {
  const validSession = async (token: SessionToken): Answer<{ session: AuthSession; shopper: Shopper }> => {
    const session = await wrap('IdentityFailure', identity.validateSession(token))
    if (!session.ok) return session
    const shopper = AuthSession.shopper(session.value)
    return shopper ? ok({ session: session.value, shopper }) : err({ _tag: 'NotAShopperSession' })
  }

  const accountOf = async (session: AuthSession): Answer<CustomerView | undefined> => {
    const id = AuthSession.customerId(session)
    return id === undefined ? ok(undefined) : wrap('CustomerFailure', customers.getById(id))
  }

  const caller = async (token: SessionToken): Answer<Caller> => {
    const valid = await validSession(token)
    if (!valid.ok) return valid
    const { session, shopper } = valid.value
    return Result.map(await accountOf(session), customer => ({ shopper, session: { session, customer }, customer }))
  }

  return {
    caller,

    /** Just the shopper (no customer lookup): enough for cart, draft and design calls. */
    shopper: async (token: SessionToken): Answer<Shopper> => Result.map(await validSession(token), s => s.shopper),

    customer: async (token: SessionToken): Answer<CustomerView> => {
      const c = await caller(token)
      return c.ok ? Result.fromOption(c.value.customer, () => ({ _tag: 'NotACustomerSession' })) : c
    },

    /** Pricing works without a session (walk-in prices); a session only personalises them. */
    optionalCustomer: async (token: SessionToken | undefined): Answer<CustomerView | undefined> =>
      token === undefined ? ok(undefined) : Result.map(await caller(token), c => c.customer),

    /** Replaces the caller's session by the one `signIn` issues. Only customers can sign in here: a staff session is
     * revoked straight away and the caller keeps their session. A guest's cart and drafts move to the customer (the
     * guest cart merges into the customer's; lines in another currency are reported, not kept). The previous session is
     * revoked last, so a failed sign-in leaves the caller's session (and drafts) untouched. An expired previous session
     * is not an error: there is simply nothing to carry over.
     */
    upgrade: async (
      previous: SessionToken,
      signIn: () => AsyncResult<AuthSession, IdentityError>,
    ): Answer<SignedIn> => {
      const before = await identity.validateSession(previous)
      const signedIn = await wrap('IdentityFailure', signIn())
      if (!signedIn.ok) return signedIn
      const session = signedIn.value
      const to = AuthSession.shopper(session)
      if (to?._tag !== 'Customer') {
        await identity.logout(session.token)
        return err({ _tag: 'NotAShopperSession' })
      }
      const customer = await accountOf(session)
      if (!customer.ok) return customer
      const from = before.ok ? AuthSession.shopper(before.value) : undefined
      let droppedCartLines: SignedIn['droppedCartLines'] = []
      if (from?._tag === 'Guest') {
        await artwork.transferDrafts(from, to)
        await designs.transferDesigns(from, to)
        droppedCartLines = await carts.transferCart(from, to)
      }
      await identity.logout(previous)
      return ok({ session: { session, customer: customer.value }, droppedCartLines })
    },
  }
}
