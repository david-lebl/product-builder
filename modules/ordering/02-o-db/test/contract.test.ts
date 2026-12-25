import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import {
  BankAccountConfig,
  type CartLine,
  CourierServiceOption,
  OrderAccessKey,
  type OrderActor,
  type OrderFilter,
  OrderLineId,
  OrderStatus,
  ShopPickupLocation,
} from '@mpb/ordering-core'
import {
  Cart,
  type CartRepository,
  type DeliveryCatalogRepository,
  Order,
  type OrderRepository,
  OrderSearch,
} from '@mpb/ordering-core/ports'
import {
  createMemoryCartRepository,
  createMemoryDeliveryCatalogRepository,
  createMemoryOrderRepository,
} from '@mpb/ordering-memory'
import { testDatabase } from '@mpb/platform-db/testing'
import {
  ArtworkId,
  Currency,
  CustomerId,
  createEventBus,
  DiscountCodeId,
  dec,
  EmployeeId,
  GuestId,
  Instant,
  Money,
  NonEmptyString,
  Quantity,
  Result,
  Shopper,
} from '@mpb/shared'
import { afterAll, describe, expect, it } from 'vitest'
import { z } from 'zod'
import {
  createPostgresOrderingRepositories,
  createPostgresOrderingServices,
  orderingMigrations,
  seedOrderingIfEmpty,
} from '../src/index.ts'

type Repos = { carts: CartRepository; orders: OrderRepository; delivery: DeliveryCatalogRepository }

const demo = (file: string): unknown =>
  JSON.parse(readFileSync(join(import.meta.dirname, '../../../../apps/runtime/demo-data/src/data', file), 'utf8'))
const orders = z.array(Order).parse(demo('orders.json'))
const pickups = z.array(ShopPickupLocation).parse(demo('pickup-locations.json'))
const couriers = z.partialRecord(Currency, z.array(CourierServiceOption)).parse(demo('couriers-by-currency.json'))
const bankAccounts = z.partialRecord(Currency, BankAccountConfig).parse(demo('bank-accounts.json'))
const allCouriers = Object.values(couriers).flat()

/** Decimals compare by value: PostgreSQL keeps the scale, the domain does not. */
const plain = (x: unknown): unknown => (x === undefined ? undefined : JSON.parse(JSON.stringify(x)))
const text = NonEmptyString.unsafe
const staff: OrderActor = { _tag: 'Employee', employeeId: EmployeeId.unsafe('emp-1'), name: text('Admin') }

/** A cart line built from a seeded order line, priced in `currency`. */
const cartLine = (id: string, currency: Currency): CartLine => {
  const { artworkIds: _, specNote: __, productionNote: ___, ...l } = orders[0]!.lines[0]!
  return { ...l, lineId: OrderLineId.unsafe(id), artworkIds: {}, price: { ...l.price, currency } }
}

const closers: (() => Promise<void>)[] = []
afterAll(async () => {
  for (const close of closers) await close()
})
const freshDb = async () => {
  const { db, close } = await testDatabase([orderingMigrations])
  closers.push(close)
  return db
}

const adapters: Record<string, () => Promise<Repos>> = {
  'in-memory': async () => ({
    carts: createMemoryCartRepository(),
    orders: createMemoryOrderRepository(),
    delivery: createMemoryDeliveryCatalogRepository(),
  }),
  postgres: async () => createPostgresOrderingRepositories(await freshDb()),
}

describe.each(Object.entries(adapters))('ordering repository contract: %s', (_, fresh) => {
  const withOrders = async () => {
    const repo = (await fresh()).orders
    for (const o of orders) await repo.save(o)
    return repo
  }

  it('carts: one per shopper — save, find, overwrite, delete', async () => {
    const repo = (await fresh()).carts
    const customer = Shopper.Customer(CustomerId.unsafe('same-ref'))
    const guest = Shopper.Guest(GuestId.unsafe('same-ref'))
    const cart = Cart.start(customer, cartLine('c1', 'CZK'))
    await repo.save(cart)
    await repo.save(Cart.start(guest, cartLine('g1', 'EUR')))
    expect(plain(await repo.find(customer))).toEqual(plain(cart))
    expect((await repo.find(guest))?.lines[0]?.price.currency).toBe('EUR')
    const more = Result.orThrow(Cart.addLine(cart, cartLine('c2', 'CZK')))
    await repo.save(more)
    expect(plain(await repo.find(customer))).toEqual(plain(more))
    await repo.delete(customer)
    expect(await repo.find(customer)).toBeUndefined()
    expect(await repo.find(guest)).toBeDefined()
  })

  it('carts: lines (with artworks), promo, edits and removals round-trip', async () => {
    const repo = (await fresh()).carts
    const line1: CartLine = {
      ...cartLine('cl-1', 'CZK'),
      artworkIds: { main: ArtworkId.unsafe('art-1') },
      copies: Quantity.unsafe(3),
      weightGrams: dec('12.5'),
      productionNote: 'Logo side first',
    }
    const cart: Cart = {
      owner: Shopper.Guest(GuestId.unsafe('guest-2')),
      lines: [line1, cartLine('cl-2', 'CZK')],
      appliedPromo: {
        codeId: DiscountCodeId.unsafe('promo-1'),
        code: text('SPRING10'),
        discountNet: Money.unsafe('125.50'),
        freeDelivery: true,
      },
    }
    await repo.save(cart)
    expect(plain(await repo.find(cart.owner))).toEqual(plain(cart))
    const edited = Cart.withoutPromo(Result.orThrow(Cart.removeLine(cart, line1.lineId))!)
    await repo.save(edited)
    expect(plain(await repo.find(cart.owner))).toEqual(plain(edited))
  })

  it('orders: promo, staff notes, line edits and cancellation round-trip', async () => {
    const repo = (await fresh()).orders
    const base = orders.find(o => !OrderStatus.isTerminal(o.status) && o.status._tag !== 'OnHold')!
    const t0 = Instant.unsafe('2026-03-02T10:00:00Z')
    const after = (seconds: number) => Instant.plus(t0, seconds * 1000)
    const noted = Order.addNote(
      {
        ...base,
        appliedPromo: {
          codeId: DiscountCodeId.unsafe('promo-2'),
          code: text('VIP'),
          discountNet: Money.unsafe('10'),
          freeDelivery: false,
        },
        lines: base.lines.map(l => ({ ...l, specNote: 'Use matte stock' })),
      },
      EmployeeId.unsafe('emp-2'),
      undefined,
      text('Customer called'),
      t0,
    )
    const order = Order.addNote(noted, EmployeeId.unsafe('emp-1'), text('Admin'), text('Rush it'), after(60))
    await repo.save(order)
    expect(plain(await repo.findById(order.id))).toEqual(plain(order))
    const held = Result.orThrow(Order.putOnHold(order, text('Check stock'), staff, after(90)))
    const cancelled = Result.orThrow(
      Order.transitionTo(held, { _tag: 'Cancelled', reason: text('Duplicate') }, staff, undefined, after(120)),
    )
    await repo.save(cancelled)
    expect(plain(await repo.findById(order.id))).toEqual(plain(cancelled))
  })

  it('sample orders round-trip with full status history, newest first', async () => {
    const repo = await withOrders()
    const newestFirst = orders.toSorted((a, b) => Instant.compare(b.placedAt, a.placedAt))
    expect(plain(await repo.search({ statuses: [] }))).toEqual(plain(newestFirst))
    expect(plain(await repo.findById(orders.at(-1)!.id))).toEqual(plain(orders.at(-1)))
  })

  it('search agrees with the reference OrderFilter semantics', async () => {
    const o = orders.find(x => x.customer.companyName)!
    const { customer: c } = o
    const filter = (f: Partial<OrderFilter>): OrderFilter => ({ statuses: [], ...f })
    const filters = [
      filter({}),
      filter({ statuses: [o.status._tag] }),
      filter({ statuses: ['Completed', 'Cancelled', 'Placed'] }),
      filter({ paymentStatus: o.payment.status }),
      filter({ customerId: orders.find(x => x.customer.customerId)!.customer.customerId }),
      filter({ customerId: CustomerId.unsafe('nobody') }),
      filter({ query: o.orderNumber.slice(-3) }),
      filter({ query: `  ${c.fullName.toUpperCase()}  ` }),
      filter({ query: c.email.split('@').at(-1) }),
      filter({ query: c.companyName!.slice(2).toUpperCase() }),
      filter({ query: c.companyRegNo }),
      filter({ query: '%' }),
      filter({ query: '   ' }),
      filter({ statuses: [o.status._tag], paymentStatus: o.payment.status, query: c.fullName.slice(0, 4) }),
    ]
    const repo = await withOrders()
    const results: string[][] = []
    for (const f of filters) results.push((await repo.search(f)).map(x => x.id))
    expect(results).toEqual(filters.map(f => OrderSearch.apply(f, orders).map(x => x.id)))
    expect(results[7]).toContain(o.id)
    expect(results[13]).toContain(o.id)
    expect([results[5], results[11]]).toEqual([[], []])
  })

  it('status transitions append to the immutable audit trail', async () => {
    const repo = (await fresh()).orders
    const placed = orders.find(o => OrderStatus.allowsCustomerArtworkUpload(o.status))!
    const t0 = Instant.unsafe('2026-03-01T09:00:00Z')
    await repo.save(placed)
    const held = Result.orThrow(Order.putOnHold(placed, text('Waiting for customer'), staff, t0))
    await repo.save(held)
    const back = await repo.findById(placed.id)
    expect(plain(back)).toEqual(plain(held))
    expect(back!.statusHistory).toHaveLength(placed.statusHistory.length + 1)
    expect(back!.statusHistory.at(-1)!.occurredAt).toBe(t0)
  })

  it('orders by customer', async () => {
    const { customerId } = orders.find(o => o.customer.customerId)!.customer
    const mine = await (await withOrders()).search({ statuses: [], customerId })
    const expected = orders.filter(o => o.customer.customerId === customerId).map(o => o.id)
    expect(mine.map(o => o.id).sort()).toEqual(expected.sort())
    expect(mine.length).toBeGreaterThan(0)
  })

  it('guest orders are found by their link key, and only by it', async () => {
    const guest = orders.find(o => o.accessKey)!
    const repo = await withOrders()
    expect(plain(await repo.findByAccessKey(guest.accessKey!))).toEqual(plain(guest))
    expect(await repo.findByAccessKey(OrderAccessKey.unsafe('no-such-order-link-key'))).toBeUndefined()
    expect(orders.filter(o => o.customer.customerId).every(o => !o.accessKey)).toBe(true)
  })

  it('delivery settings: pickup locations, couriers per currency, bank accounts', async () => {
    const repo = (await fresh()).delivery
    for (const l of pickups) await repo.savePickupLocation(l)
    for (const c of allCouriers) await repo.saveCourierOption(c)
    for (const [c, a] of Object.entries(bankAccounts)) await repo.saveBankAccount(c as Currency, a)
    expect(await repo.pickupLocations()).toEqual(pickups)
    const czk = await repo.courierOptions('CZK')
    expect(plain(czk)).toEqual(plain(couriers.CZK))
    expect(plain(await repo.allCourierOptions())).toHaveLength(allCouriers.length)
    expect(await repo.allBankAccounts()).toEqual(bankAccounts)
    expect(await repo.bankAccount('CZK')).toEqual(bankAccounts.CZK)
    expect(await repo.bankAccount('GBP')).toBeUndefined()
    await repo.deletePickupLocation(pickups[0]!.id)
    await repo.deleteCourierOption(czk[0]!.id, 'CZK')
    expect(await repo.pickupLocations()).toEqual(pickups.slice(1))
    expect(await repo.courierOptions('CZK')).toHaveLength(czk.length - 1)
    expect(await repo.courierOptions('USD')).toHaveLength(couriers.USD?.length ?? 0)
  })
})

describe('postgres ordering services', () => {
  it('seeds an empty database once and serves it', async () => {
    const db = await freshDb()
    const data = { pickups, couriers: allCouriers, bankAccounts, orders }
    expect(await seedOrderingIfEmpty(db, data)).toBe(true)
    expect(await seedOrderingIfEmpty(db, data)).toBe(false)
    const services = createPostgresOrderingServices(db, createEventBus())
    expect(await services.orders.listOrders()).toHaveLength(orders.length)
    expect(await services.checkoutOptions.listAllPickupLocations()).toHaveLength(pickups.length)
    expect(await services.carts.getCart(Shopper.Guest(GuestId.unsafe('g')))).toBeUndefined()
  })
})
