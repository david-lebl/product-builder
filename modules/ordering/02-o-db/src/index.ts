import { join } from 'node:path'
import {
  type BankAccounts,
  type CourierServiceOption,
  createCartService,
  createCheckoutOptionsService,
  createOrderService,
  type OrderingServices,
  type ShopPickupLocation,
} from '@mpb/ordering-core'
import type { CartRepository, DeliveryCatalogRepository, Order, OrderRepository } from '@mpb/ordering-core/ports'
import { type Database, type MigrationSet, migrationSet } from '@mpb/platform-db'
import type { Currency, EventBus } from '@mpb/shared'
import { createPostgresCartRepository } from './cart-repository.ts'
import { createPostgresDeliveryCatalogRepository } from './delivery-repository.ts'
import { createPostgresOrderRepository } from './order-repository.ts'

export { createPostgresCartRepository, createPostgresDeliveryCatalogRepository, createPostgresOrderRepository }

export const orderingMigrations: MigrationSet = migrationSet(
  'ordering',
  join(import.meta.dirname, '../migrations'),
  'V1__ordering.sql',
)

export type OrderingRepositories = {
  readonly carts: CartRepository
  readonly orders: OrderRepository
  readonly delivery: DeliveryCatalogRepository
}

export const createPostgresOrderingRepositories = (db: Database): OrderingRepositories => ({
  carts: createPostgresCartRepository(db),
  orders: createPostgresOrderRepository(db),
  delivery: createPostgresDeliveryCatalogRepository(db),
})

export function createPostgresOrderingServices(db: Database, eventBus: EventBus): OrderingServices {
  const { carts, orders, delivery } = createPostgresOrderingRepositories(db)
  return {
    carts: createCartService({ carts }),
    checkoutOptions: createCheckoutOptionsService({ delivery }),
    orders: createOrderService({ orders, eventBus }),
  }
}

/** Seeds delivery settings and orders on an empty database; `false` when there already are pickup locations. */
export async function seedOrderingIfEmpty(
  db: Database,
  data: {
    readonly pickups: readonly ShopPickupLocation[]
    readonly couriers: readonly CourierServiceOption[]
    readonly bankAccounts: BankAccounts
    readonly orders: readonly Order[]
  },
): Promise<boolean> {
  const { delivery, orders } = createPostgresOrderingRepositories(db)
  if ((await delivery.pickupLocations()).length > 0) return false
  for (const l of data.pickups) await delivery.savePickupLocation(l)
  for (const c of data.couriers) await delivery.saveCourierOption(c)
  for (const [currency, account] of Object.entries(data.bankAccounts))
    if (account) await delivery.saveBankAccount(currency as Currency, account)
  for (const o of data.orders) await orders.save(o)
  return true
}
