import type { Address } from '@mpb/shared'

/** A delivery address saved on the signed-in account, offered as a one-click choice at checkout. */
export type SavedShippingAddress = { address: Address; isDefault: boolean }

/** Which shipping choice the current form state corresponds to. */
export type ShippingChoice = { _tag: 'SameAsBilling' } | { _tag: 'Saved'; index: number } | { _tag: 'Other' }

export const ShippingChoice = {
  /** Derives the active choice from the form: a saved address is active while the shipping fields still match it. */
  of: (
    sameShip: boolean,
    saved: readonly SavedShippingAddress[],
    street: string,
    city: string,
    postal: string,
    country: string,
  ): ShippingChoice => {
    if (sameShip) return { _tag: 'SameAsBilling' }
    const index = saved.findIndex(
      ({ address: a }) =>
        street.trim() === a.street &&
        city.trim() === a.city &&
        postal.trim() === a.postalCode &&
        country.trim().toUpperCase() === a.countryCode.toUpperCase(),
    )
    return index >= 0 ? { _tag: 'Saved', index } : { _tag: 'Other' }
  },
}
