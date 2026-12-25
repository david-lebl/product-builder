import { CachedValue, type Currency } from '@mpb/shared'
import { AgreementTarget, type CustomerPriceAgreement } from './models.ts'
import type { CostSheetRepository, CustomerAgreementRepository, PricelistRepository } from './ports.ts'

/** Read-through copies of the document-shaped configuration (pricelists, agreements, cost sheets), so a quote doesn't
 * re-read and re-decode it. Each decorator loads its whole (small) set once and drops it on every write through it; the
 * race semantics are [[CachedValue]]'s. Per process: assumes one application instance per database.
 *
 * Promo codes are deliberately not cached, their usage counters change on every redemption.
 */
function cached<K, V>(load: () => Promise<V[]>, keyOf: (value: V) => K) {
  const all = new CachedValue(async () => {
    const values = await load()
    return { values, byKey: new Map(values.map(v => [keyOf(v), v])) }
  })
  return {
    find: async (key: K): Promise<V | undefined> => (await all.get()).byKey.get(key),
    list: async (): Promise<V[]> => (await all.get()).values,
    /** Invalidates even after a failed write: its outcome is unknown. */
    write: (change: Promise<void>): Promise<void> => change.finally(() => all.invalidate()),
  }
}

export function createCachedPricelistRepository(underlying: PricelistRepository): PricelistRepository {
  const cache = cached(underlying.listAll, p => p.currency)
  return {
    findActive: cache.find,
    listAll: cache.list,
    save: pricelist => cache.write(underlying.save(pricelist)),
  }
}

export function createCachedCustomerAgreementRepository(
  underlying: CustomerAgreementRepository,
): CustomerAgreementRepository {
  const key = (target: AgreementTarget, currency: Currency) =>
    `${currency}:${target._tag}:${AgreementTarget.ref(target)}`
  const cache = cached(underlying.listAll, (a: CustomerPriceAgreement) => key(a.target, a.currency))
  return {
    findForCustomer: (customerId, currency) => cache.find(key(AgreementTarget.customer(customerId), currency)),
    findForTier: (tier, currency) => cache.find(key(AgreementTarget.tier(tier), currency)),
    listAll: cache.list,
    save: agreement => cache.write(underlying.save(agreement)),
    delete: (target, currency) => cache.write(underlying.delete(target, currency)),
  }
}

export function createCachedCostSheetRepository(underlying: CostSheetRepository): CostSheetRepository {
  const cache = cached(underlying.listAll, s => s.currency)
  return { findActive: cache.find, listAll: cache.list, save: sheet => cache.write(underlying.save(sheet)) }
}
