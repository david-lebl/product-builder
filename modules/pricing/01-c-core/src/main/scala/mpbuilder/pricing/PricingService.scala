package mpbuilder.pricing

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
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
  def quote(cmd: PriceQuoteCmd): EitherT[IO, PricingError, PriceQuote]
  def analyzeMargin(
      cmd: PriceQuoteCmd,
      lowMarginThreshold: Percentage = Percentage.unsafe(BigDecimal(15))
  ): EitherT[IO, PricingError, MarginAnalysis]
  def evaluatePromoCode(cmd: EvaluatePromoCmd): EitherT[IO, PricingError, PromoEvaluation]
  def redeemPromoCode(codeId: DiscountCodeId): EitherT[IO, PricingError, Unit]
  def speedMultipliers(
      currency: Currency
  ): EitherT[IO, PricingError.PricelistNotFound, List[SpeedMultiplierSummary]]

  // ── Pricing Administration ─────────────────────────────────────────────────
  def listPricelists: IO[List[Pricelist]]
  def savePricelist(pricelist: Pricelist): EitherT[IO, PricingError, Pricelist]
  def listAgreements: IO[List[CustomerPriceAgreement]]
  def saveAgreement(agreement: CustomerPriceAgreement): EitherT[IO, PricingError, CustomerPriceAgreement]
  def deleteAgreement(target: AgreementTarget, currency: Currency): IO[Unit]
  def listPromoCodes: IO[List[PromoCode]]
  def savePromoCode(promo: PromoCode): EitherT[IO, PricingError, PromoCode]
  def setPromoCodeActive(id: DiscountCodeId, active: Boolean): EitherT[IO, PricingError, PromoCode]
  def deletePromoCode(id: DiscountCodeId): IO[Unit]
  def listCostSheets: IO[List[ProductionCostSheet]]
  def saveCostSheet(sheet: ProductionCostSheet): EitherT[IO, PricingError, ProductionCostSheet]
