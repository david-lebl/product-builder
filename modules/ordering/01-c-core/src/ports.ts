import type { Currency, Shopper } from '@mpb/shared'
import type { Cart } from './cart.ts'
import type { BankAccountConfig, BankAccounts, CourierServiceOption, ShopPickupLocation } from './delivery.ts'
import type { DeliveryOptionId, OrderAccessKey } from './ids.ts'
import type { Order } from './order.ts'
import type { OrderFilter } from './orders.ts'

export * from './cart.ts'
export * from './order.ts'

export type CartRepository = {
  find(owner: Shopper): Promise<Cart | undefined>
  save(cart: Cart): Promise<void>
  delete(owner: Shopper): Promise<void>
}

export type OrderRepository = {
  findById(id: Order['id']): Promise<Order | undefined>
  findByAccessKey(key: OrderAccessKey): Promise<Order | undefined>
  /** Orders matching `filter` (semantics: [[OrderSearch.matches]]), newest first. */
  search(filter: OrderFilter): Promise<Order[]>
  save(order: Order): Promise<void>
}

export type DeliveryCatalogRepository = {
  pickupLocations(): Promise<ShopPickupLocation[]>
  savePickupLocation(loc: ShopPickupLocation): Promise<void>
  deletePickupLocation(id: DeliveryOptionId): Promise<void>
  courierOptions(currency: Currency): Promise<CourierServiceOption[]>
  allCourierOptions(): Promise<CourierServiceOption[]>
  saveCourierOption(opt: CourierServiceOption): Promise<void>
  deleteCourierOption(id: DeliveryOptionId, currency: Currency): Promise<void>
  bankAccount(currency: Currency): Promise<BankAccountConfig | undefined>
  allBankAccounts(): Promise<BankAccounts>
  saveBankAccount(currency: Currency, config: BankAccountConfig): Promise<void>
}

/** The free-text needle: trimmed, lower-cased, `undefined` when blank. */
const needle = (filter: OrderFilter): string | undefined => filter.query?.trim().toLowerCase() || undefined

/** Free text matches (case-insensitive substring) the order number, customer name & e-mail, company name & IČO. */
const matches = (filter: OrderFilter, o: Order): boolean => {
  const c = o.customer
  const q = needle(filter)
  return (
    (filter.statuses.length === 0 || filter.statuses.includes(o.status._tag)) &&
    (filter.paymentStatus === undefined || filter.paymentStatus === o.payment.status) &&
    (filter.customerId === undefined || filter.customerId === c.customerId) &&
    (q === undefined ||
      [o.orderNumber, c.fullName, c.email, c.companyName, c.companyRegNo].some(s => s?.toLowerCase().includes(q)))
  )
}

const newestFirst = (a: Order, b: Order): number => {
  const [x, y] = a.placedAt === b.placedAt ? [a.id, b.id] : [a.placedAt, b.placedAt]
  return x < y ? 1 : x > y ? -1 : 0
}

/** The reference semantics of [[OrderFilter]]. In-memory adapters apply it directly; the PostgreSQL adapter translates
 * it to SQL and must agree with it (checked by the repository contract spec).
 */
export const OrderSearch = {
  needle,
  matches,
  /** In-memory reference implementation of [[OrderRepository.search]]. */
  apply: (filter: OrderFilter, orders: Iterable<Order>): Order[] =>
    [...orders].filter(o => matches(filter, o)).sort(newestFirst),
}
