import type { z } from 'zod'
import { CustomerId, GuestId } from './ids.ts'
import { tagged, variant } from './schema.ts'

/** Who owns storefront state (cart, draft artwork): the subject of the caller's storefront session. A guest becomes a
 * customer by signing in, at which point the guest's state is claimed by the customer.
 */
const shopper = tagged(variant('Guest', { guestId: GuestId }), variant('Customer', { customerId: CustomerId }))
export type Shopper = z.infer<typeof shopper>
export const Shopper = Object.assign(shopper, {
  Guest: (guestId: GuestId): Shopper => ({ _tag: 'Guest', guestId }),
  Customer: (customerId: CustomerId): Shopper => ({ _tag: 'Customer', customerId }),
  customerIdOpt: (s: Shopper): CustomerId | undefined => (s._tag === 'Customer' ? s.customerId : undefined),
  /** `Guest` or `Customer`: with [[Shopper.ref]], the key persistence adapters index owners by. */
  kind: (s: Shopper): 'Guest' | 'Customer' => s._tag,
  ref: (s: Shopper): string => (s._tag === 'Guest' ? s.guestId : s.customerId),
  equals: (a: Shopper, b: Shopper): boolean => a._tag === b._tag && Shopper.ref(a) === Shopper.ref(b),
})
