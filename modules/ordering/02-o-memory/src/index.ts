import {
  type BankAccountConfig,
  type BankAccounts,
  type CourierServiceOption,
  type CouriersByCurrency,
  createCartService,
  createCheckoutOptionsService,
  createOrderService,
  type OrderingServices,
  type ShopPickupLocation,
} from '@mpb/ordering-core'
import {
  type Cart,
  type CartRepository,
  type DeliveryCatalogRepository,
  type Order,
  type OrderRepository,
  OrderSearch,
} from '@mpb/ordering-core/ports'
import { type Currency, type EventBus, type OrderId, Shopper } from '@mpb/shared'

export function createMemoryCartRepository(): CartRepository {
  const carts = new Map<string, Cart>()
  const key = (owner: Shopper) => `${Shopper.kind(owner)}:${Shopper.ref(owner)}`
  return {
    find: async owner => carts.get(key(owner)),
    save: async cart => {
      carts.set(key(cart.owner), cart)
    },
    delete: async owner => {
      carts.delete(key(owner))
    },
  }
}

export function createMemoryOrderRepository(initial: readonly Order[] = []): OrderRepository {
  const orders = new Map<OrderId, Order>(initial.map(o => [o.id, o]))
  return {
    findById: async id => orders.get(id),
    findByAccessKey: async key => orders.values().find(o => o.accessKey === key),
    search: async filter => OrderSearch.apply(filter, orders.values()),
    save: async order => {
      orders.set(order.id, order)
    },
  }
}

export type DeliveryCatalogData = {
  readonly pickups?: readonly ShopPickupLocation[]
  readonly couriers?: CouriersByCurrency
  readonly bankAccounts?: BankAccounts
}

/** Saving an existing option moves it to the end of its list. */
export function createMemoryDeliveryCatalogRepository(data: DeliveryCatalogData = {}): DeliveryCatalogRepository {
  let pickups = data.pickups ?? []
  const couriers = new Map<Currency, readonly CourierServiceOption[]>(
    Object.entries(data.couriers ?? {}) as [Currency, readonly CourierServiceOption[]][],
  )
  const accounts = new Map<Currency, BankAccountConfig>(
    Object.entries(data.bankAccounts ?? {}) as [Currency, BankAccountConfig][],
  )
  return {
    pickupLocations: async () => [...pickups],
    savePickupLocation: async loc => {
      pickups = [...pickups.filter(l => l.id !== loc.id), loc]
    },
    deletePickupLocation: async id => {
      pickups = pickups.filter(l => l.id !== id)
    },
    courierOptions: async currency => [...(couriers.get(currency) ?? [])],
    allCourierOptions: async () => [...couriers.values()].flat(),
    saveCourierOption: async opt => {
      couriers.set(opt.currency, [...(couriers.get(opt.currency) ?? []).filter(o => o.id !== opt.id), opt])
    },
    deleteCourierOption: async (id, currency) => {
      couriers.set(
        currency,
        (couriers.get(currency) ?? []).filter(o => o.id !== id),
      )
    },
    bankAccount: async currency => accounts.get(currency),
    allBankAccounts: async () => Object.fromEntries(accounts),
    saveBankAccount: async (currency, config) => {
      accounts.set(currency, config)
    },
  }
}

/** The ordering services over in-memory repositories, starting from the given records. */
export function createMemoryOrderingServices(
  eventBus: EventBus,
  data: DeliveryCatalogData & { readonly orders?: readonly Order[] } = {},
): OrderingServices {
  return {
    carts: createCartService({ carts: createMemoryCartRepository() }),
    checkoutOptions: createCheckoutOptionsService({ delivery: createMemoryDeliveryCatalogRepository(data) }),
    orders: createOrderService({ orders: createMemoryOrderRepository(data.orders), eventBus }),
  }
}
