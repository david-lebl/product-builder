package mpbuilder.pricing

import mpbuilder.shared.*
import kyo.*
import java.time.Instant

// ── Domain Events ────────────────────────────────────────────────────────────

final case class QuoteIssued(
    quoteId: QuoteId,
    pricelistId: PricelistId,
    currency: Currency,
    netTotal: Money,
    grossTotal: Money,
    occurredAt: Instant
) extends DomainEvent

// ── Public Inbound Port (Module API) ─────────────────────────────────────────

final case class PriceQuoteCmd(
    quoteId: QuoteId,
    subject: PricingSubject,
    currency: Currency,
    customerId: Option[CustomerId] = None,
    customerTier: Option[CustomerTier] = None,
    customerSegment: Option[CustomerSegment] = None,
    promoCode: Option[String] = None
)

final case class EvaluatePromoCmd(
    code: String,
    orderNetTotal: Money,
    categoryIds: Set[CategoryId],
    currency: Currency,
    customerId: Option[CustomerId] = None,
    customerSegment: Option[CustomerSegment] = None
)

trait PricingService:
  def quote(cmd: PriceQuoteCmd): PriceQuote < (App & Abort[PricingError])
  def analyzeMargin(
      cmd: PriceQuoteCmd,
      lowMarginThreshold: Percentage = Percentage.unsafe(BigDecimal(15))
  ): MarginAnalysis < (App & Abort[PricingError])
  def evaluatePromoCode(cmd: EvaluatePromoCmd): PromoEvaluation < (App & Abort[PricingError])
  def redeemPromoCode(codeId: DiscountCodeId): Unit < (App & Abort[PricingError])
  def speedMultipliers(
      currency: Currency
  ): List[SpeedMultiplierSummary] < (App & Abort[PricingError.PricelistNotFound])

  // ── Pricing Administration ─────────────────────────────────────────────────
  def listPricelists: AppIO[List[Pricelist]]
  def savePricelist(pricelist: Pricelist): Pricelist < (App & Abort[PricingError])
  def listAgreements: AppIO[List[CustomerPriceAgreement]]
  def saveAgreement(agreement: CustomerPriceAgreement): CustomerPriceAgreement < (App & Abort[PricingError])
  def deleteAgreement(target: AgreementTarget, currency: Currency): AppIO[Unit]
  def listPromoCodes: AppIO[List[PromoCode]]
  def savePromoCode(promo: PromoCode): PromoCode < (App & Abort[PricingError])
  def setPromoCodeActive(id: DiscountCodeId, active: Boolean): PromoCode < (App & Abort[PricingError])
  def deletePromoCode(id: DiscountCodeId): AppIO[Unit]
  def listCostSheets: AppIO[List[ProductionCostSheet]]
  def saveCostSheet(sheet: ProductionCostSheet): ProductionCostSheet < (App & Abort[PricingError])
