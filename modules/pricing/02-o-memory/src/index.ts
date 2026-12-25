import {
  AgreementTarget,
  type CustomerPriceAgreement,
  createPricingService,
  type Pricelist,
  type PricingService,
  type ProductionCostSheet,
  PromoCode,
} from '@mpb/pricing-core'
import type {
  CostSheetRepository,
  CustomerAgreementRepository,
  PricelistRepository,
  PricingData,
  PricingRepositories,
  PromoCodeRepository,
  ShopCapacityPort,
} from '@mpb/pricing-core/ports'
import type { Currency, EventBus } from '@mpb/shared'

export function createMemoryPricelistRepository(initial: readonly Pricelist[] = []): PricelistRepository {
  const byCurrency = new Map(initial.map(p => [p.currency, p]))
  return {
    findActive: async currency => byCurrency.get(currency),
    listAll: async () => [...byCurrency.values()],
    save: async pricelist => void byCurrency.set(pricelist.currency, pricelist),
  }
}

export function createMemoryCustomerAgreementRepository(
  initial: readonly CustomerPriceAgreement[] = [],
): CustomerAgreementRepository {
  let agreements = initial
  const isFor = (target: AgreementTarget, currency: Currency) => (a: CustomerPriceAgreement) =>
    a.currency === currency && AgreementTarget.equals(a.target, target)
  const without = (target: AgreementTarget, currency: Currency) => {
    const matches = isFor(target, currency)
    return agreements.filter(a => !matches(a))
  }
  return {
    findForCustomer: async (customerId, currency) =>
      agreements.find(isFor(AgreementTarget.customer(customerId), currency)),
    findForTier: async (tier, currency) => agreements.find(isFor(AgreementTarget.tier(tier), currency)),
    listAll: async () => [...agreements],
    save: async agreement => {
      agreements = [...without(agreement.target, agreement.currency), agreement]
    },
    delete: async (target, currency) => {
      agreements = without(target, currency)
    },
  }
}

export function createMemoryPromoCodeRepository(initial: readonly PromoCode[] = []): PromoCodeRepository {
  const byCode = new Map(initial.map(p => [PromoCode.normalize(p.code), p]))
  const findById = (id: PromoCode['id']) => byCode.values().find(p => p.id === id)
  const remove = (id: PromoCode['id']) => {
    const existing = findById(id)
    if (existing) byCode.delete(PromoCode.normalize(existing.code))
  }
  return {
    findByCode: async code => byCode.get(PromoCode.normalize(code)),
    findById: async id => findById(id),
    listAll: async () => [...byCode.values()],
    save: async promo => {
      remove(promo.id)
      byCode.set(PromoCode.normalize(promo.code), promo)
    },
    delete: async id => remove(id),
    incrementUsage: async id => {
      const promo = findById(id)
      if (!promo) return
      const constraints = { ...promo.constraints, currentUses: promo.constraints.currentUses + 1 }
      byCode.set(PromoCode.normalize(promo.code), { ...promo, constraints })
    },
  }
}

export function createMemoryCostSheetRepository(initial: readonly ProductionCostSheet[] = []): CostSheetRepository {
  const byCurrency = new Map(initial.map(s => [s.currency, s]))
  return {
    findActive: async currency => byCurrency.get(currency),
    listAll: async () => [...byCurrency.values()],
    save: async sheet => void byCurrency.set(sheet.currency, sheet),
  }
}

export const createMemoryPricingRepositories = (data: PricingData = {}): PricingRepositories => ({
  pricelists: createMemoryPricelistRepository(data.pricelists),
  agreements: createMemoryCustomerAgreementRepository(data.agreements),
  promoCodes: createMemoryPromoCodeRepository(data.promoCodes),
  costSheets: createMemoryCostSheetRepository(data.costSheets),
})

/** In-memory `PricingService` starting from `data`; `capacity` supplies the shop-floor load on every quote. */
export const createMemoryPricingService = (
  eventBus: EventBus,
  capacity: ShopCapacityPort,
  data?: PricingData,
): PricingService => createPricingService({ ...createMemoryPricingRepositories(data), capacity, eventBus })
