import type {
  AsyncResult,
  Case,
  CategoryId,
  Currency,
  CustomerId,
  CustomerSegment,
  CustomerTier,
  DiscountCodeId,
  Instant,
  Money,
  Percentage,
  PricelistId,
  QuoteId,
} from '@mpb/shared'
import type { PricingError } from './errors.ts'
import type {
  AgreementTarget,
  CustomerPriceAgreement,
  MarginAnalysis,
  Pricelist,
  PriceQuote,
  PricingSubject,
  ProductionCostSheet,
  PromoCode,
  PromoEvaluation,
  SpeedMultiplierSummary,
} from './models.ts'

/** Published after every successful quote. */
export type QuoteIssued = {
  readonly _tag: 'QuoteIssued'
  readonly quoteId: QuoteId
  readonly pricelistId: PricelistId
  readonly currency: Currency
  readonly netTotal: Money
  readonly grossTotal: Money
  readonly occurredAt: Instant
}

export type PriceQuoteCmd = {
  quoteId: QuoteId
  subject: PricingSubject
  currency: Currency
  customerId?: CustomerId | undefined
  customerTier?: CustomerTier | undefined
  customerSegment?: CustomerSegment | undefined
  promoCode?: string | undefined
}

export type EvaluatePromoCmd = {
  code: string
  orderNetTotal: Money
  categoryIds: readonly CategoryId[]
  currency: Currency
  customerId?: CustomerId | undefined
  customerSegment?: CustomerSegment | undefined
}

/** The module's public API. */
export type PricingService = {
  quote(cmd: PriceQuoteCmd): AsyncResult<PriceQuote, PricingError>
  /** Quotes `cmd` and compares it with the currency's cost sheet; `lowMarginThreshold` defaults to 15 %. */
  analyzeMargin(cmd: PriceQuoteCmd, lowMarginThreshold?: Percentage): AsyncResult<MarginAnalysis, PricingError>
  evaluatePromoCode(cmd: EvaluatePromoCmd): AsyncResult<PromoEvaluation, PricingError>
  redeemPromoCode(codeId: DiscountCodeId): AsyncResult<void, PricingError>
  speedMultipliers(currency: Currency): AsyncResult<SpeedMultiplierSummary[], Case<PricingError, 'PricelistNotFound'>>

  // Administration
  listPricelists(): Promise<Pricelist[]>
  savePricelist(pricelist: Pricelist): AsyncResult<Pricelist, PricingError>
  listAgreements(): Promise<CustomerPriceAgreement[]>
  saveAgreement(agreement: CustomerPriceAgreement): AsyncResult<CustomerPriceAgreement, PricingError>
  deleteAgreement(target: AgreementTarget, currency: Currency): Promise<void>
  /** Newest first. */
  listPromoCodes(): Promise<PromoCode[]>
  savePromoCode(promo: PromoCode): AsyncResult<PromoCode, PricingError>
  setPromoCodeActive(id: DiscountCodeId, active: boolean): AsyncResult<PromoCode, PricingError>
  deletePromoCode(id: DiscountCodeId): Promise<void>
  listCostSheets(): Promise<ProductionCostSheet[]>
  saveCostSheet(sheet: ProductionCostSheet): AsyncResult<ProductionCostSheet, PricingError>
}
