import { BankAccountConfig, type BankAccounts, CourierServiceOption, ShopPickupLocation } from '@mpb/ordering-core'
import type { DeliveryCatalogRepository } from '@mpb/ordering-core/ports'
import type { Database } from '@mpb/platform-db'
import { col, jsonb, type Row } from './rows.ts'

type PickupRow = { id: string; name: unknown; address: unknown; opening_hours: unknown; is_active: boolean }
type CourierRow = {
  id: string
  name: unknown
  estimated_delivery: unknown
  fee_net: string
  currency: string
  tax_rate: string
  free_shipping_threshold_net: string | null
  max_weight_grams: string | null
  is_active: boolean
}
type BankRow = { currency: string; iban: string; bic: string | null; account_holder: string }

const pickup = (r: PickupRow): ShopPickupLocation =>
  ShopPickupLocation.parse({
    id: r.id,
    name: r.name,
    address: r.address,
    openingHours: r.opening_hours ?? undefined,
    isActive: r.is_active,
  })
const courier = (r: CourierRow): CourierServiceOption =>
  CourierServiceOption.parse({
    id: r.id,
    name: r.name,
    estimatedDelivery: r.estimated_delivery,
    feeNet: r.fee_net,
    currency: r.currency,
    taxRate: r.tax_rate,
    freeShippingThresholdNet: r.free_shipping_threshold_net ?? undefined,
    maxWeightGrams: r.max_weight_grams ?? undefined,
    isActive: r.is_active,
  })
const bankAccount = (r: BankRow): BankAccountConfig =>
  BankAccountConfig.parse({ iban: r.iban, bic: r.bic ?? undefined, accountHolder: r.account_holder })

export const createPostgresDeliveryCatalogRepository = (db: Database): DeliveryCatalogRepository => ({
  pickupLocations: () =>
    db.run(async sql =>
      (await sql<PickupRow[]>`SELECT * FROM ordering.pickup_locations ORDER BY position`).map(pickup),
    ),
  savePickupLocation: loc =>
    db.run(async sql => {
      const row: Row = {
        id: loc.id,
        name: jsonb(sql, loc.name),
        address: jsonb(sql, loc.address),
        opening_hours: loc.openingHours ? jsonb(sql, loc.openingHours) : null,
        is_active: loc.isActive,
      }
      await sql`
        INSERT INTO ordering.pickup_locations ${sql(row)}
        ON CONFLICT (id) DO UPDATE SET ${sql(row)}, updated_at = now()`
    }),
  deletePickupLocation: id =>
    db.run(async sql => {
      await sql`DELETE FROM ordering.pickup_locations WHERE id = ${id}`
    }),

  courierOptions: currency =>
    db.run(async sql =>
      (
        await sql<CourierRow[]>`SELECT * FROM ordering.courier_options WHERE currency = ${currency} ORDER BY position`
      ).map(courier),
    ),
  allCourierOptions: () =>
    db.run(async sql =>
      (await sql<CourierRow[]>`SELECT * FROM ordering.courier_options ORDER BY currency, position`).map(courier),
    ),
  saveCourierOption: o =>
    db.run(async sql => {
      const row: Row = {
        currency: o.currency,
        id: o.id,
        name: jsonb(sql, o.name),
        estimated_delivery: jsonb(sql, o.estimatedDelivery),
        fee_net: col(o.feeNet),
        tax_rate: col(o.taxRate),
        free_shipping_threshold_net: col(o.freeShippingThresholdNet),
        max_weight_grams: col(o.maxWeightGrams),
        is_active: o.isActive,
      }
      await sql`
        INSERT INTO ordering.courier_options ${sql(row)}
        ON CONFLICT (currency, id) DO UPDATE SET ${sql(row)}, updated_at = now()`
    }),
  deleteCourierOption: (id, currency) =>
    db.run(async sql => {
      await sql`DELETE FROM ordering.courier_options WHERE currency = ${currency} AND id = ${id}`
    }),

  bankAccount: currency =>
    db.run(async sql => {
      const [row] = await sql<BankRow[]>`SELECT * FROM ordering.bank_accounts WHERE currency = ${currency}`
      return row && bankAccount(row)
    }),
  allBankAccounts: () =>
    db.run(async sql => {
      const rows = await sql<BankRow[]>`SELECT * FROM ordering.bank_accounts ORDER BY currency`
      return Object.fromEntries(rows.map(r => [r.currency, bankAccount(r)])) as BankAccounts
    }),
  saveBankAccount: (currency, config) =>
    db.run(async sql => {
      const row: Row = {
        currency,
        iban: config.iban,
        bic: col(config.bic),
        account_holder: config.accountHolder,
      }
      await sql`
        INSERT INTO ordering.bank_accounts ${sql(row)}
        ON CONFLICT (currency) DO UPDATE SET ${sql(row)}, updated_at = now()`
    }),
})
