import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { checkRoundTrip, golden, goldenFiles, normalize } from '@mpb/golden'
import { Currency } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import * as Ordering from '../src/index.ts'
import { Cart, Order } from '../src/ports.ts'
import { orderTotals } from '../src/totals.ts'

const schemaOf = (file: string): z.ZodType => (Ordering as unknown as Record<string, z.ZodType>)[file.replace('.', '')]!
const json = (x: unknown) => normalize(JSON.parse(JSON.stringify(x)))

describe('ordering golden values', () => {
  it.each(goldenFiles('ordering').filter(f => !f.endsWith('.messages')))('%s round-trips', name => {
    expect(checkRoundTrip(`ordering/${name}`, schemaOf(name)).mismatches).toEqual([])
  })

  it('error messages match', () => {
    for (const { value, message } of golden<{ value: unknown; message: string }[]>('ordering/OrderError.messages'))
      expect(Ordering.OrderError.message(Ordering.OrderError.parse(value))).toBe(message)
  })

  it('totals of the recorded carts and orders are reproduced', () => {
    // Generated samples (`line-1`, `ORD-2025-0001`) have arbitrary totals: only real recordings are checked.
    const carts = z
      .array(Ordering.CartView)
      .parse(golden('ordering/CartView'))
      .filter(c => c.lines.length > 0 && c.lines.every(l => l.lineId !== 'line-1'))
    for (const c of carts) expect(json(Cart.toView(c))).toEqual(json(c))
    const orders = z
      .array(Ordering.OrderView)
      .parse(golden('ordering/OrderView'))
      .filter(o => o.orderNumber !== 'ORD-2025-0001')
    for (const o of orders) expect(json(orderTotals(o.lines, o.delivery, o.appliedPromo))).toEqual(json(o.totals))
    expect([carts.length, orders.length]).toEqual([9, 32])
  })
})

describe('demo data', () => {
  const read = (file: string): unknown =>
    JSON.parse(readFileSync(join(import.meta.dirname, '../../../../apps/runtime/demo-data/src/data', file), 'utf8'))
  const couriers = z.partialRecord(Currency, z.array(Ordering.CourierServiceOption))
  const accounts = z.partialRecord(Currency, Ordering.BankAccountConfig)
  it.each([
    ['orders.json', z.array(Order)],
    ['pickup-locations.json', z.array(Ordering.ShopPickupLocation)],
    ['couriers-by-currency.json', couriers],
    ['bank-accounts.json', accounts],
  ] as [string, z.ZodType][])('%s decodes', (file, schema) => {
    expect(json(schema.parse(read(file)))).toEqual(json(read(file)))
  })
})
