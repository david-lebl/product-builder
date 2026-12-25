import type { ConfigureProductCmd } from '@mpb/catalog-core'
import { SampleCompanyRegistry } from '@mpb/demo-data'
import { createLocalFileBlobStorage } from '@mpb/platform-blob'
import { testDatabase } from '@mpb/platform-db/testing'
import { RateModel } from '@mpb/pricing-core'
import { SampleCatalog } from '@mpb/seed'
import { createPostgresServices, migrationSets, type PostgresServices } from '@mpb/server-prod'
import { type ManufacturingSpeed, Money, Quantity } from '@mpb/shared'
import type { PriceMatrix, StorefrontFacade } from '@mpb/storefront-api'
import { describe, expect, it, onTestFinished } from 'vitest'
import { seedDemoDataIfEmpty } from '../src/index.ts'
import { adminEmail, firstPresetCmd, must, staffPassword, tempDir } from './support.ts'

const quantities = [1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000].map(Quantity.unsafe)
const speeds: readonly ManufacturingSpeed[] = ['Economy', 'Standard', 'Express']

async function seeded(): Promise<PostgresServices> {
  const { db, close } = await testDatabase(migrationSets)
  onTestFinished(close)
  const blobs = createLocalFileBlobStorage(await tempDir())
  const services = await createPostgresServices({ db, blobs, companyRegistry: SampleCompanyRegistry.registry })
  await seedDemoDataIfEmpty(services)
  return services
}

type Cell = { quantity: Quantity; speed: ManufacturingSpeed; net: string; gross: string; available: boolean }

/** The reference: every cell priced on its own by `configureAndQuote`, one after the other. */
async function reference(sf: StorefrontFacade, cmd: ConfigureProductCmd, rows: readonly Quantity[]): Promise<Cell[]> {
  const cells: Cell[] = []
  for (const quantity of rows)
    for (const speed of speeds) {
      const one = await must(sf.configureAndQuote({ ...cmd, specs: { ...cmd.specs, quantity } }, 'CZK', speed))
      const { netTotal, grossTotal } = one.pricing.effectiveQuote
      const available = one.speedOptions.find(o => o.speed === speed)!.available
      cells.push({ quantity, speed, net: `${netTotal}`, gross: `${grossTotal}`, available })
    }
  return cells
}
const cellsOf = ({ rows }: PriceMatrix): Cell[] =>
  rows.flatMap(({ quantity, cells }) =>
    cells.map(({ speed, netTotal, grossTotal, available }) => ({
      quantity,
      speed,
      net: `${netTotal}`,
      gross: `${grossTotal}`,
      available,
    })),
  )
const netSum = (m: PriceMatrix): Money =>
  m.rows.flatMap(r => r.cells).reduce((a, c) => Money.add(a, c.netTotal), Money.zero)

describe('price matrix on PostgreSQL', () => {
  it('costs a handful of round trips, none but the quote id once warm, and matches the per-cell reference', async () => {
    const { db, storefront: sf } = await seeded()
    const blocksOf = async <A>(f: () => Promise<A>): Promise<[A, number]> => {
      const before = db.blockCount
      const value = await f()
      return [value, db.blockCount - before]
    }
    const cmd = firstPresetCmd(await sf.getCatalog(), SampleCatalog.flyersId, 'cfg-perf')
    const matrix = await must(sf.quotePriceMatrix(cmd, quantities, 'CZK'))
    const [warm, warmBlocks] = await blocksOf(async () => {
      const runs: PriceMatrix[] = []
      for (let i = 0; i < 10; i++) runs.push(await must(sf.quotePriceMatrix(cmd, quantities, 'CZK')))
      return runs
    })
    const [, defaultTierBlocks] = await blocksOf(() => must(sf.quotePriceMatrix(cmd, [], 'CZK')))

    const rows = matrix.rows.map(r => r.quantity)
    expect(rows.length).toBeGreaterThanOrEqual(5)
    expect(rows).toEqual(rows.toSorted((a, b) => a - b))
    expect(cellsOf(matrix)).toEqual(await reference(sf, cmd, rows))
    for (const run of warm) expect(run).toEqual(matrix)
    expect(warmBlocks).toBeLessThanOrEqual(10)
    expect(defaultTierBlocks).toBeLessThanOrEqual(1)
  }, 300_000)

  it('shows catalog and pricelist edits of an admin to the next storefront request', async () => {
    const { storefront: sf, backoffice: bo } = await seeded()
    const catalog = await sf.getCatalog()
    const flyers = catalog.categories[SampleCatalog.flyersId]!
    const cmd = firstPresetCmd(catalog, flyers.id, 'cfg-perf')
    const before = await must(sf.quotePriceMatrix(cmd, [], 'CZK'))

    const { token } = (await must(bo.loginStaff(adminEmail, staffPassword))).session
    const czk = (await must(bo.listPricelists(token))).find(p => p.currency === 'CZK')!
    const entries = czk.entries.map(e => ({ ...e, rate: RateModel.mapMoney(e.rate, m => Money.mul(m, 2)) }))
    await must(bo.savePricelist(token, { ...czk, entries }))
    const after = await must(sf.quotePriceMatrix(cmd, [], 'CZK'))
    expect(cellsOf(after)).toEqual(
      await reference(
        sf,
        cmd,
        after.rows.map(r => r.quantity),
      ),
    )
    expect(netSum(after).gt(netSum(before))).toBe(true)

    const presets = flyers.presets.toReversed()
    await must(bo.upsertCategory(token, { ...flyers, presets }))
    expect((await sf.getCatalog()).categories[flyers.id]!.presets).toEqual(presets)
  }, 300_000)
})
