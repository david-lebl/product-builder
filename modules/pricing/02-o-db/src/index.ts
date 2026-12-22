import { join } from 'node:path'
import { type Database, migrationSet } from '@mpb/platform-db'
import { createPricingService, type PricingService } from '@mpb/pricing-core'
import {
  createCachedCostSheetRepository,
  createCachedCustomerAgreementRepository,
  createCachedPricelistRepository,
  type PricingData,
  type PricingRepositories,
  type ShopCapacityPort,
} from '@mpb/pricing-core/ports'
import type { EventBus } from '@mpb/shared'
import {
  createPostgresCostSheetRepository,
  createPostgresCustomerAgreementRepository,
  createPostgresPricelistRepository,
} from './document-repositories.ts'
import { createPostgresPromoCodeRepository } from './promo-code-repository.ts'

export * from './document-repositories.ts'
export * from './promo-code-repository.ts'

export const pricingMigrations = migrationSet('pricing', join(import.meta.dirname, '../migrations'), 'V1__pricing.sql')

/** Uncached repositories. */
export const createPostgresPricingRepositories = (db: Database): PricingRepositories => ({
  pricelists: createPostgresPricelistRepository(db),
  agreements: createPostgresCustomerAgreementRepository(db),
  promoCodes: createPostgresPromoCodeRepository(db),
  costSheets: createPostgresCostSheetRepository(db),
})

/** `PricingService` over PostgreSQL; `capacity` supplies the shop-floor load on every quote.
 *
 * Pricelists, agreements and cost sheets are cached in memory and invalidated by the service's own writes (one
 * application instance per database); promo codes are always read from the database.
 */
export function createPostgresPricingService(
  db: Database,
  eventBus: EventBus,
  capacity: ShopCapacityPort,
): PricingService {
  const { pricelists, agreements, promoCodes, costSheets } = createPostgresPricingRepositories(db)
  return createPricingService({
    pricelists: createCachedPricelistRepository(pricelists),
    agreements: createCachedCustomerAgreementRepository(agreements),
    promoCodes,
    costSheets: createCachedCostSheetRepository(costSheets),
    capacity,
    eventBus,
  })
}

/** Writes `data` when no pricelist exists yet; `true` when it did. Run it before the service answers quotes. */
export async function seedPricingIfEmpty(db: Database, data: PricingData): Promise<boolean> {
  const r = createPostgresPricingRepositories(db)
  if ((await r.pricelists.listAll()).length > 0) return false
  for (const p of data.pricelists ?? []) await r.pricelists.save(p)
  for (const a of data.agreements ?? []) await r.agreements.save(a)
  for (const p of data.promoCodes ?? []) await r.promoCodes.save(p)
  for (const s of data.costSheets ?? []) await r.costSheets.save(s)
  return true
}
