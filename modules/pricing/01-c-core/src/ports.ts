import type { Currency, CustomerId, CustomerTier, DiscountCodeId } from '@mpb/shared'
import type {
  AgreementTarget,
  CustomerPriceAgreement,
  DynamicPricingContext,
  Pricelist,
  ProductionCostSheet,
  PromoCode,
} from './models.ts'

export * from './cached-repositories.ts'

/** One active pricelist per currency; saving replaces it. */
export type PricelistRepository = {
  findActive(currency: Currency): Promise<Pricelist | undefined>
  listAll(): Promise<Pricelist[]>
  save(pricelist: Pricelist): Promise<void>
}

/** One agreement per target and currency. */
export type CustomerAgreementRepository = {
  findForCustomer(customerId: CustomerId, currency: Currency): Promise<CustomerPriceAgreement | undefined>
  findForTier(tier: CustomerTier, currency: Currency): Promise<CustomerPriceAgreement | undefined>
  listAll(): Promise<CustomerPriceAgreement[]>
  save(agreement: CustomerPriceAgreement): Promise<void>
  delete(target: AgreementTarget, currency: Currency): Promise<void>
}

export type PromoCodeRepository = {
  /** Ignores case and surrounding blanks. */
  findByCode(code: string): Promise<PromoCode | undefined>
  findById(id: DiscountCodeId): Promise<PromoCode | undefined>
  listAll(): Promise<PromoCode[]>
  /** Replaces any promo with the same id or the same code. */
  save(promo: PromoCode): Promise<void>
  delete(id: DiscountCodeId): Promise<void>
  /** Atomic; unknown ids are ignored. */
  incrementUsage(codeId: DiscountCodeId): Promise<void>
}

/** One cost sheet per currency. */
export type CostSheetRepository = {
  findActive(currency: Currency): Promise<ProductionCostSheet | undefined>
  listAll(): Promise<ProductionCostSheet[]>
  save(sheet: ProductionCostSheet): Promise<void>
}

/** Current shop-floor load, read on every quote; supplied by the composition root (e.g. from manufacturing). */
export type ShopCapacityPort = () => Promise<DynamicPricingContext>

export type PricingRepositories = {
  pricelists: PricelistRepository
  agreements: CustomerAgreementRepository
  promoCodes: PromoCodeRepository
  costSheets: CostSheetRepository
}

/** Pricing master data to start with. */
export type PricingData = {
  pricelists?: readonly Pricelist[]
  agreements?: readonly CustomerPriceAgreement[]
  promoCodes?: readonly PromoCode[]
  costSheets?: readonly ProductionCostSheet[]
}
