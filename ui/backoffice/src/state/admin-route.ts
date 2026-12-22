import { absurd, OrderId } from '@mpb/shared'

/** The screens of the backoffice. */
export type AdminRoute =
  | { _tag: 'Dashboard' }
  | { _tag: 'Orders' }
  | { _tag: 'OrderDetail'; orderId: OrderId }
  | { _tag: 'Catalog' }
  | { _tag: 'Pricing' }
  | { _tag: 'Customers' }
  | { _tag: 'StaffAndSettings' }

const Dashboard: AdminRoute = { _tag: 'Dashboard' }
const Orders: AdminRoute = { _tag: 'Orders' }
const OrderDetail = (orderId: OrderId): AdminRoute => ({ _tag: 'OrderDetail', orderId })
const Catalog: AdminRoute = { _tag: 'Catalog' }
const Pricing: AdminRoute = { _tag: 'Pricing' }
const Customers: AdminRoute = { _tag: 'Customers' }
const StaffAndSettings: AdminRoute = { _tag: 'StaffAndSettings' }

const byPath: Readonly<Record<string, AdminRoute>> = {
  '': Dashboard,
  dashboard: Dashboard,
  orders: Orders,
  catalog: Catalog,
  pricing: Pricing,
  customers: Customers,
  settings: StaffAndSettings,
}

function pathOf(route: AdminRoute): string {
  switch (route._tag) {
    case 'Dashboard':
      return 'dashboard'
    case 'Orders':
      return 'orders'
    case 'OrderDetail':
      return `orders/${route.orderId}`
    case 'Catalog':
      return 'catalog'
    case 'Pricing':
      return 'pricing'
    case 'Customers':
      return 'customers'
    case 'StaffAndSettings':
      return 'settings'
    default:
      return absurd(route)
  }
}

export const AdminRoute = {
  Dashboard,
  Orders,
  OrderDetail,
  Catalog,
  Pricing,
  Customers,
  StaffAndSettings,

  toHash: (route: AdminRoute, prefix = '#/admin'): string => `${prefix.replace(/\/$/, '')}/${pathOf(route)}`,

  /** Parses both prefixed (`#/admin/orders/ord-1`) and standalone (`#/orders/ord-1`) hashes. */
  fromHash(hash: string, options: { requireAdminPrefix?: boolean } = {}): AdminRoute | undefined {
    const segments = hash.replace(/^#/, '').split('/').filter(Boolean)
    const prefixed = segments[0] === 'admin'
    if (options.requireAdminPrefix && !prefixed) return undefined
    const rest = prefixed ? segments.slice(1) : segments
    const [first = '', orderId, ...more] = rest
    if (orderId === undefined) return Object.hasOwn(byPath, first) ? byPath[first] : undefined
    return first === 'orders' && more.length === 0 ? OrderDetail(OrderId.unsafe(orderId)) : undefined
  },
}
