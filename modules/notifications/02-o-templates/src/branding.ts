import type { OrderPage } from '@mpb/notifications-core'

/** Store branding used in e-mails. `storefrontUrl` (the storefront's public base URL) turns on the links to the
 * customer's order; without it mails carry no links.
 */
export type BrandingSettings = { shopName: string; storefrontUrl?: string | undefined }
export const BrandingSettings = {
  default: { shopName: 'PrintCraft Studio' } satisfies BrandingSettings,
  /** The storefront page following the order: *My account*, or a guest order's own page (`#/order/<key>`). */
  orderUrl: ({ storefrontUrl }: BrandingSettings, page: OrderPage): string | undefined => {
    if (storefrontUrl === undefined) return undefined
    const base = storefrontUrl.replace(/\/$/, '')
    return page._tag === 'Account' ? `${base}/#/account` : `${base}/#/order/${page.accessKey}`
  },
}
