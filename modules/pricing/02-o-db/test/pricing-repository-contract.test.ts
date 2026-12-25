import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import type { Database } from '@mpb/platform-db'
import { testDatabase } from '@mpb/platform-db/testing'
import {
  type AgreementTarget,
  CustomerPriceAgreement,
  DynamicPricingContext,
  Pricelist,
  ProductionCostSheet,
  PromoCode,
} from '@mpb/pricing-core'
import {
  createCachedCostSheetRepository,
  createCachedCustomerAgreementRepository,
  createCachedPricelistRepository,
  type PricingRepositories,
} from '@mpb/pricing-core/ports'
import { createMemoryPricingRepositories } from '@mpb/pricing-memory'
import { createEventBus, NonEmptyString, Percentage } from '@mpb/shared'
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import {
  createPostgresPricingRepositories,
  createPostgresPricingService,
  pricingMigrations,
  seedPricingIfEmpty,
} from '../src/index.ts'

const seedJson = (name: string): unknown[] =>
  JSON.parse(readFileSync(join(import.meta.dirname, '../../../../apps/runtime/seed/src/data', `${name}.json`), 'utf8'))
const byId = (lists: unknown[], id: string) => {
  const found = lists.map(x => Pricelist.parse(x)).find(p => p.id === id)
  if (!found) throw new Error(`no seed pricelist ${id}`)
  return found
}
const pricelistCzk = byId(seedJson('pricelists-unit-czk'), 'pl-czk-unit')
const pricelistCzkSheet = byId(seedJson('pricelists-sheet-czk'), 'pl-czk-sheet')
const pricelistUsd = byId(seedJson('pricelists-sheet-czk'), 'pl-usd-standard')
const sampleAgreements = seedJson('agreements').map(x => CustomerPriceAgreement.parse(x))
const samplePromoCodes = seedJson('promo-codes').map(x => PromoCode.parse(x))
const sampleCostSheets = seedJson('cost-sheets').map(x => ProductionCostSheet.parse(x))

/** Comparable JSON: absent equals undefined, decimals compare by value. */
const json = (x: unknown): unknown => JSON.parse(JSON.stringify(x))
/** Agreements by target and currency (their order is up to the adapter). */
const agreementsByKey = (as: readonly CustomerPriceAgreement[]) =>
  Object.fromEntries(as.map(a => [`${a.currency} ${JSON.stringify(a.target)}`, json(a)]))

let test: { db: Database; close(): Promise<void> }
beforeAll(async () => {
  test = await testDatabase([pricingMigrations])
}, 120_000)
afterAll(() => test?.close())
beforeEach(async () => {
  await test.db.sql`TRUNCATE pricing.pricelists, pricing.customer_agreements, pricing.promo_codes, pricing.cost_sheets`
})

/** The decorators the service uses: every write through them must be visible on the next read. */
const cachedPostgres = (): PricingRepositories => {
  const r = createPostgresPricingRepositories(test.db)
  return {
    pricelists: createCachedPricelistRepository(r.pricelists),
    agreements: createCachedCustomerAgreementRepository(r.agreements),
    promoCodes: r.promoCodes,
    costSheets: createCachedCostSheetRepository(r.costSheets),
  }
}

const adapters: [string, () => PricingRepositories][] = [
  ['in-memory', () => createMemoryPricingRepositories()],
  ['postgres', () => createPostgresPricingRepositories(test.db)],
  ['postgres (cached)', cachedPostgres],
]

describe.each(adapters)('pricing repository contract: %s', (_, fresh) => {
  it('pricelists: one active per currency, none for a missing currency', async () => {
    const repo = fresh().pricelists
    expect(await repo.findActive('USD')).toBeUndefined()
    await repo.save(pricelistCzk)
    await repo.save(pricelistCzkSheet)
    await repo.save(pricelistUsd)
    expect(json(await repo.findActive('CZK'))).toEqual(json(pricelistCzkSheet))
    expect(await repo.listAll()).toHaveLength(2)
  })

  it('agreements: upsert by (target, currency), lookup by customer & tier, delete', async () => {
    const repo = fresh().agreements
    for (const a of sampleAgreements) await repo.save(a)
    const all = await repo.listAll()
    expect(all).toHaveLength(sampleAgreements.length)
    expect(agreementsByKey(all)).toEqual(agreementsByKey(sampleAgreements))

    const first = sampleAgreements[0]!
    await repo.save({ ...first, globalDiscount: Percentage.unsafe(42) })
    const again = await repo.listAll()
    expect(again).toHaveLength(all.length)
    expect(again.some(a => a.globalDiscount?.eq(42))).toBe(true)

    const lookup = (t: AgreementTarget, currency: CustomerPriceAgreement['currency']) =>
      t._tag === 'SpecificCustomer' ? repo.findForCustomer(t.customerId, currency) : repo.findForTier(t.tier, currency)
    for (const a of sampleAgreements) expect((await lookup(a.target, a.currency))?.target).toEqual(a.target)

    await repo.delete(first.target, first.currency)
    expect(await repo.listAll()).toHaveLength(all.length - 1)
    expect(await lookup(first.target, first.currency)).toBeUndefined()
  })

  it('promo codes: every benefit kind and constraint round-trips', async () => {
    const restricted = PromoCode.parse({
      id: 'promo-full',
      code: 'B2B-ONLY',
      benefit: { _tag: 'FixedAmountOff', amount: { amount: '250.00', currency: 'CZK' } },
      constraints: {
        validFrom: '2026-05-01T00:00:00Z',
        validUntil: '2026-05-02T00:00:00Z',
        maxUses: 50,
        currentUses: 7,
        minimumOrderNet: '1000',
        allowedCategories: ['cat-cards', 'cat-flyers'],
        allowedSegments: ['Agency', 'Business'],
        allowedCustomerIds: ['cust-1'],
      },
      isActive: false,
      createdAt: '2026-05-01T00:00:00Z',
    })
    const promos = [restricted, ...samplePromoCodes]
    const repo = fresh().promoCodes
    for (const p of promos) await repo.save(p)
    const sortedSets = (p: PromoCode | undefined) =>
      p && {
        ...p,
        constraints: {
          ...p.constraints,
          allowedCategories: p.constraints.allowedCategories.toSorted(),
          allowedSegments: p.constraints.allowedSegments.toSorted(),
          allowedCustomerIds: p.constraints.allowedCustomerIds.toSorted(),
        },
      }
    for (const p of promos) expect(json(sortedSets(await repo.findById(p.id)))).toEqual(json(sortedSets(p)))
  })

  it('promo codes: case-insensitive lookup, atomic usage increment, replace by id or code, delete', async () => {
    const promo = samplePromoCodes[0]!
    const repo = fresh().promoCodes
    for (const p of samplePromoCodes) await repo.save(p)
    expect((await repo.findByCode(`  ${promo.code.toLowerCase()} `))?.id).toBe(promo.id)
    await Promise.all([repo.incrementUsage(promo.id), repo.incrementUsage(promo.id)])
    expect((await repo.findById(promo.id))?.constraints.currentUses).toBe(promo.constraints.currentUses + 2)

    await repo.save({ ...promo, code: NonEmptyString.unsafe('RENAMED-CODE') })
    expect(await repo.findByCode(promo.code)).toBeUndefined()
    expect((await repo.findByCode('renamed-code'))?.id).toBe(promo.id)

    // Another promo taking the same code replaces it.
    const other = samplePromoCodes[1]!
    await repo.save({ ...other, code: NonEmptyString.unsafe('renamed-code') })
    expect(await repo.findById(promo.id)).toBeUndefined()
    await repo.delete(other.id)
    expect(await repo.findById(other.id)).toBeUndefined()
    expect(await repo.listAll()).toHaveLength(samplePromoCodes.length - 2)
  })

  it('cost sheets: one per currency', async () => {
    const repo = fresh().costSheets
    for (const s of [...sampleCostSheets, ...sampleCostSheets]) await repo.save(s)
    expect(json(await repo.findActive('USD'))).toEqual(json(sampleCostSheets.find(s => s.currency === 'USD')))
    expect(await repo.listAll()).toHaveLength(2)
  })
})

describe('pricing over PostgreSQL', () => {
  it('reads cached documents once and again only after a write', async () => {
    const { pricelists } = createPostgresPricingRepositories(test.db)
    await pricelists.save(pricelistCzk)
    const cached = createCachedPricelistRepository(pricelists)
    expect(json(await cached.findActive('CZK'))).toEqual(json(pricelistCzk))
    const before = test.db.blockCount
    for (let i = 0; i < 5; i++) await cached.findActive('CZK')
    expect(test.db.blockCount - before).toBe(0)
    await cached.save(pricelistCzkSheet)
    expect(json(await cached.findActive('CZK'))).toEqual(json(pricelistCzkSheet))
  })

  it('seeds an empty database once and serves it', async () => {
    const data = {
      pricelists: [pricelistCzkSheet, pricelistUsd],
      agreements: sampleAgreements,
      promoCodes: samplePromoCodes,
      costSheets: sampleCostSheets,
    }
    expect(await seedPricingIfEmpty(test.db, data)).toBe(true)
    expect(await seedPricingIfEmpty(test.db, data)).toBe(false)
    const service = createPostgresPricingService(test.db, createEventBus(), async () => DynamicPricingContext.idle)
    expect((await service.listPricelists()).map(p => p.id)).toEqual(['pl-czk-sheet', 'pl-usd-standard'])
    expect(await service.listPromoCodes()).toHaveLength(samplePromoCodes.length)
    expect((await service.speedMultipliers('CZK')).ok).toBe(true)
  })
})
