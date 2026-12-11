package mpbuilder.pricing
package core

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.time.Instant

/** Live Kyo implementation of `PricingService` (compile-time isolated inside `pricing`). */
private[pricing] final class PricingServiceLive(
    pricelistRepo: PricelistRepository,
    agreementRepo: CustomerAgreementRepository,
    promoRepo: PromoCodeRepository,
    costSheetRepo: CostSheetRepository,
    capacityPort: ShopCapacityPort,
    eventBus: EventBus
) extends PricingService:

  override def quote(cmd: PriceQuoteCmd): EitherT[IO, PricingError, PriceQuote] =
    for
      now       <- Effects.now.liftE
      pricelist <- pricelistRepo.findActive(cmd.currency)
      context   <- capacityPort.currentPricingContext.liftE
      agreement <- resolveAgreement(cmd.customerId, cmd.customerTier, cmd.currency).liftE
      promoOpt  <- cmd.promoCode.traverse { codeStr =>
        promoRepo.findByCode(codeStr).someOrFail(PricingError.PromoCodeNotFound(codeStr))
      }
      promoCtx = PromoContext(now = now, customerId = cmd.customerId, customerSegment = cmd.customerSegment)
      q <- PricingEngine
        .calculate(cmd.quoteId, cmd.subject, pricelist, context, agreement, promoOpt, Some(promoCtx), now)
        .fold(
          errs => Effects.fail(if errs.size == 1 then errs.head else PricingError.PricingValidationFailed(errs)),
          Effects.pure(_)
        )
      _ <- eventBus.publish(QuoteIssued(q.quoteId, q.pricelistId, q.currency, q.netTotal, q.grossTotal, now)).liftE
    yield q

  override def analyzeMargin(
      cmd: PriceQuoteCmd,
      lowMarginThreshold: Percentage
  ): EitherT[IO, PricingError, MarginAnalysis] =
    for
      q            <- quote(cmd)
      costSheetOpt <- costSheetRepo.findActive(cmd.currency).liftE
      costSheet    <- costSheetOpt.orFail(PricingError.PricelistNotFound(cmd.currency))
      analysis     <- PricingEngine
        .analyzeMargin(cmd.subject, q, costSheet, lowMarginThreshold)
        .fold(errs => Effects.fail(errs.head), Effects.pure(_))
    yield analysis

  override def evaluatePromoCode(cmd: EvaluatePromoCmd): EitherT[IO, PricingError, PromoEvaluation] =
    for
      now   <- Effects.now.liftE
      promo <- promoRepo.findByCode(cmd.code).someOrFail(PricingError.PromoCodeNotFound(cmd.code))
      ctx = PromoContext(now = now, customerId = cmd.customerId, customerSegment = cmd.customerSegment)
      res <- PricingEngine
        .evaluatePromo(promo, cmd.categoryIds, cmd.orderNetTotal, cmd.currency, ctx)
        .fold(
          errs => Effects.fail(if errs.size == 1 then errs.head else PricingError.PricingValidationFailed(errs)),
          Effects.pure(_)
        )
    yield res

  override def redeemPromoCode(codeId: DiscountCodeId): EitherT[IO, PricingError, Unit] =
    promoRepo.incrementUsage(codeId).liftE

  override def speedMultipliers(
      currency: Currency
  ): EitherT[IO, PricingError.PricelistNotFound, List[SpeedMultiplierSummary]] =
    for
      pricelist <- pricelistRepo.findActive(currency)
      context   <- capacityPort.currentPricingContext.liftE
    yield ManufacturingSpeed.values.toList.map { speed =>
      PricingEngine.speedMultiplierSummary(speed, pricelist, context)
    }

  // ── Pricing Administration ─────────────────────────────────────────────────

  override def listPricelists: IO[List[Pricelist]] =
    pricelistRepo.listAll.map(_.sortBy(_.currency.toString))

  override def savePricelist(pricelist: Pricelist): EitherT[IO, PricingError, Pricelist] =
    pricelistRepo.save(pricelist).as(pricelist).liftE

  override def listAgreements: IO[List[CustomerPriceAgreement]] =
    agreementRepo.listAll

  override def saveAgreement(
      agreement: CustomerPriceAgreement
  ): EitherT[IO, PricingError, CustomerPriceAgreement] =
    agreementRepo.save(agreement).as(agreement).liftE

  override def deleteAgreement(target: AgreementTarget, currency: Currency): IO[Unit] =
    agreementRepo.delete(target, currency)

  override def listPromoCodes: IO[List[PromoCode]] =
    promoRepo.listAll.map(
      _.sortBy(p => (p.createdAt, p.code.value))(using
        Ordering.Tuple2(using Ordering[Instant].reverse, Ordering.String)
      )
    )

  override def savePromoCode(promo: PromoCode): EitherT[IO, PricingError, PromoCode] =
    for
      now      <- Effects.now.liftE
      existing <- promoRepo.findById(promo.id).liftE
      stamped = existing match
        case Some(prev) if promo.createdAt == Instant.EPOCH => promo.copy(createdAt = prev.createdAt)
        case None if promo.createdAt == Instant.EPOCH       => promo.copy(createdAt = now)
        case _                                              => promo
      _ <- promoRepo.save(stamped).liftE
    yield stamped

  override def setPromoCodeActive(id: DiscountCodeId, active: Boolean): EitherT[IO, PricingError, PromoCode] =
    for
      promo <- promoRepo.findById(id).someOrFail(PricingError.PromoCodeNotFound(id.value))
      updated = promo.copy(isActive = active)
      _ <- promoRepo.save(updated).liftE
    yield updated

  override def deletePromoCode(id: DiscountCodeId): IO[Unit] =
    promoRepo.delete(id)

  override def listCostSheets: IO[List[ProductionCostSheet]] =
    costSheetRepo.listAll.map(_.sortBy(_.currency.toString))

  override def saveCostSheet(sheet: ProductionCostSheet): EitherT[IO, PricingError, ProductionCostSheet] =
    costSheetRepo.save(sheet).as(sheet).liftE

  private def resolveAgreement(
      customerId: Option[CustomerId],
      customerTier: Option[CustomerTier],
      currency: Currency
  ): IO[Option[CustomerPriceAgreement]] =
    customerId match
      case Some(cid) =>
        agreementRepo.findForCustomer(cid, currency).flatMap {
          case some @ Some(_) => IO.pure(some)
          case None           => customerTier.traverse(t => agreementRepo.findForTier(t, currency)).map(_.flatten)
        }
      case None =>
        customerTier.traverse(t => agreementRepo.findForTier(t, currency)).map(_.flatten)

private[pricing] object PricingServiceLive:
  def make(
      pricelists: PricelistRepository,
      agreements: CustomerAgreementRepository,
      promoCodes: PromoCodeRepository,
      costSheets: CostSheetRepository,
      capacity: ShopCapacityPort,
      eventBus: EventBus
  ): PricingService = PricingServiceLive(pricelists, agreements, promoCodes, costSheets, capacity, eventBus)
