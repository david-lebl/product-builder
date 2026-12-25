import { PresetId } from '@mpb/catalog-core'
import { OrderAccessKey } from '@mpb/ordering-core'
import { absurd, CategoryId } from '@mpb/shared'
import type { CheckoutSource } from '@mpb/storefront-api'

export type AppRoute =
  | { _tag: 'Catalog' }
  | { _tag: 'ProductDetail'; categoryId: CategoryId }
  | { _tag: 'Builder'; categoryId?: CategoryId | undefined; presetId?: PresetId | undefined }
  | { _tag: 'Checkout'; source: CheckoutSource }
  | { _tag: 'Account' }
  /** A guest order, opened by the secret link from its e-mails (`#/order/<key>`). */
  | { _tag: 'OrderLink'; key: OrderAccessKey }

const Catalog: AppRoute = { _tag: 'Catalog' }
const Account: AppRoute = { _tag: 'Account' }
const ProductDetail = (categoryId: CategoryId): AppRoute => ({ _tag: 'ProductDetail', categoryId })
const Builder = (categoryId?: CategoryId, presetId?: PresetId): AppRoute => ({ _tag: 'Builder', categoryId, presetId })
const Checkout = (source: CheckoutSource): AppRoute => ({ _tag: 'Checkout', source })
const OrderLink = (key: OrderAccessKey): AppRoute => ({ _tag: 'OrderLink', key })

function toHash(route: AppRoute): string {
  switch (route._tag) {
    case 'Catalog':
      return '#/catalog'
    case 'ProductDetail':
      return `#/product/${route.categoryId}`
    case 'Builder':
      if (route.categoryId === undefined) return '#/builder'
      return `#/builder/${[route.categoryId, route.presetId].filter(Boolean).join('/')}`
    case 'Checkout':
      return '#/checkout'
    case 'Account':
      return '#/account'
    case 'OrderLink':
      return `#/order/${route.key}`
    default:
      return absurd(route)
  }
}

/** The page a URL hash opens; `undefined` for an unknown one (and `#/checkout`, which needs a source). */
function fromHash(hash: string): AppRoute | undefined {
  const [page, id, second, ...rest] = hash.replace(/^#/, '').split('/').filter(Boolean)
  if (rest.length > 0) return undefined
  if (page === undefined) return Catalog
  if (id === undefined)
    return page === 'catalog' ? Catalog : page === 'builder' ? Builder() : page === 'account' ? Account : undefined
  if (page === 'builder')
    return Builder(CategoryId.unsafe(id), second === undefined ? undefined : PresetId.unsafe(second))
  if (second !== undefined) return undefined
  if (page === 'product') return ProductDetail(CategoryId.unsafe(id))
  if (page === 'order') {
    const key = OrderAccessKey.of(id)
    return key.ok ? OrderLink(key.value) : undefined
  }
  return undefined
}

export const AppRoute = { Catalog, Account, ProductDetail, Builder, Checkout, OrderLink, toHash, fromHash }
