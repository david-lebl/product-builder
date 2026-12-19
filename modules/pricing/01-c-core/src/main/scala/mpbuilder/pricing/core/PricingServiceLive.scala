package mpbuilder.pricing
package core

import mpbuilder.shared.*
import java.time.Instant

/** Live implementation of `PricingService` (compile-time isolated inside `pricing`). */
private[pricing] final class PricingServiceLive(
    pricelistRepo: PricelistRepository,
    agreementRepo: CustomerAgreementRepository,
    promoRepo: PromoCodeRepository,
    costSheetRepo: CostSheetRepository,
    capacityPort: ShopCapacityPort,
    eventBus: EventBus
) extends PricingService:

  override def quote(cmd: PriceQuoteCmd): Either[PricingError, PriceQuote] =
    either {
      val now       = Effects.now
      val pricelist = pricelistRepo.findActive(cmd.currency).ok
      val context   = capacityPort.currentPricingContext
      val agreement = resolveAgreement(cmd.customerId, cmd.customerTier, cmd.currency)
      val promoOpt  = Effects
        .traverseOption(cmd.promoCode) { codeStr =>
          promoRepo.findByCode(codeStr).toRight(PricingError.PromoCodeNotFound(codeStr))
        }
        .ok
      val promoCtx = PromoContext(now = now, customerId = cmd.customerId, customerSegment = cmd.customerSegment)
      val q        = PricingEngine
        .calculate(cmd.quoteId, cmd.subject, pricelist, context, agreement, promoOpt, Some(promoCtx), now)
        .fold(
          errs => Effects.fail(if errs.size == 1 then errs.head else PricingError.PricingValidationFailed(errs)),
          identity
        )
      eventBus.publish(QuoteIssued(q.quoteId, q.pricelistId, q.currency, q.netTotal, q.grossTotal, now))
      q
    }

  override def analyzeMargin(
      cmd: PriceQuoteCmd,
      lowMarginThreshold: Percentage
  ): Either[PricingError, MarginAnalysis] =
    either {
      val q         = quote(cmd).ok
      val costSheet = costSheetRepo.findActive(cmd.currency).orFail(PricingError.PricelistNotFound(cmd.currency))
      PricingEngine
        .analyzeMargin(cmd.subject, q, costSheet, lowMarginThreshold)
        .fold(errs => Effects.fail(errs.head), identity)
    }

  override def evaluatePromoCode(cmd: EvaluatePromoCmd): Either[PricingError, PromoEvaluation] =
    either {
      val now   = Effects.now
      val promo = promoRepo.findByCode(cmd.code).orFail(PricingError.PromoCodeNotFound(cmd.code))
      val ctx   = PromoContext(now = now, customerId = cmd.customerId, customerSegment = cmd.customerSegment)
      PricingEngine
        .evaluatePromo(promo, cmd.categoryIds, cmd.orderNetTotal, cmd.currency, ctx)
        .fold(
          errs => Effects.fail(if errs.size == 1 then errs.head else PricingError.PricingValidationFailed(errs)),
          identity
        )
    }

  override def redeemPromoCode(codeId: DiscountCodeId): Either[PricingError, Unit] =
    promoRepo.incrementUsage(codeId)
    Right(())

  override def speedMultipliers(
      currency: Currency
  ): Either[PricingError.PricelistNotFound, List[SpeedMultiplierSummary]] =
    pricelistRepo.findActive(currency).map { pricelist =>
      val context = capacityPort.currentPricingContext
      ManufacturingSpeed.values.toList.map { speed =>
        PricingEngine.speedMultiplierSummary(speed, pricelist, context)
      }
    }

  // ── Pricing Administration ─────────────────────────────────────────────────

  override def listPricelists: List[Pricelist] =
    pricelistRepo.listAll.sortBy(_.currency.toString)

  override def savePricelist(pricelist: Pricelist): Either[PricingError, Pricelist] =
    pricelistRepo.save(pricelist)
    Right(pricelist)

  override def listAgreements: List[CustomerPriceAgreement] =
    agreementRepo.listAll

  override def saveAgreement(
      agreement: CustomerPriceAgreement
  ): Either[PricingError, CustomerPriceAgreement] =
    agreementRepo.save(agreement)
    Right(agreement)

  override def deleteAgreement(target: AgreementTarget, currency: Currency): Unit =
    agreementRepo.delete(target, currency)

  override def listPromoCodes: List[PromoCode] =
    promoRepo.listAll.sortBy(p => (p.createdAt, p.code.value))(using
      Ordering.Tuple2(using Ordering[Instant].reverse, Ordering.String)
    )

  override def savePromoCode(promo: PromoCode): Either[PricingError, PromoCode] =
    val now      = Effects.now
    val existing = promoRepo.findById(promo.id)
    val stamped  = existing match
      case Some(prev) if promo.createdAt == Instant.EPOCH => promo.copy(createdAt = prev.createdAt)
      case None if promo.createdAt == Instant.EPOCH       => promo.copy(createdAt = now)
      case _                                              => promo
    promoRepo.save(stamped)
    Right(stamped)

  override def setPromoCodeActive(id: DiscountCodeId, active: Boolean): Either[PricingError, PromoCode] =
    either {
      val promo   = promoRepo.findById(id).orFail(PricingError.PromoCodeNotFound(id.value))
      val updated = promo.copy(isActive = active)
      promoRepo.save(updated)
      updated
    }

  override def deletePromoCode(id: DiscountCodeId): Unit =
    promoRepo.delete(id)

  override def listCostSheets: List[ProductionCostSheet] =
    costSheetRepo.listAll.sortBy(_.currency.toString)

  override def saveCostSheet(sheet: ProductionCostSheet): Either[PricingError, ProductionCostSheet] =
    costSheetRepo.save(sheet)
    Right(sheet)

  private def resolveAgreement(
      customerId: Option[CustomerId],
      customerTier: Option[CustomerTier],
      currency: Currency
  ): Option[CustomerPriceAgreement] =
    customerId
      .flatMap(agreementRepo.findForCustomer(_, currency))
      .orElse(customerTier.flatMap(agreementRepo.findForTier(_, currency)))

private[pricing] object PricingServiceLive:
  def make(
      pricelists: PricelistRepository,
      agreements: CustomerAgreementRepository,
      promoCodes: PromoCodeRepository,
      costSheets: CostSheetRepository,
      capacity: ShopCapacityPort,
      eventBus: EventBus
  ): PricingService = PricingServiceLive(pricelists, agreements, promoCodes, costSheets, capacity, eventBus)
