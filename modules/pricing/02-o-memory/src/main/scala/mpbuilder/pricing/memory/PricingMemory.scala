package mpbuilder.pricing.memory

import mpbuilder.pricing.*
import mpbuilder.pricing.core.*
import mpbuilder.shared.*
import kyo.*

/** In-memory `PricelistRepository` (one active pricelist per currency). */
final class InMemoryPricelistRepository(
    ref: AtomicRef[Map[Currency, Pricelist]]
) extends PricelistRepository:

  override def findActive(currency: Currency): Pricelist < (Async & Abort[PricingError.PricelistNotFound]) =
    ref.get.flatMap(m => m.get(currency).orFail(new PricingError.PricelistNotFound(currency)))

  override def listAll: List[Pricelist] < Async =
    ref.get.map(_.values.toList)

  override def save(pricelist: Pricelist): Unit < Async =
    ref.update(_ + (pricelist.currency -> pricelist))

final class InMemoryCustomerAgreementRepository(
    ref: AtomicRef[List[CustomerPriceAgreement]]
) extends CustomerAgreementRepository:

  override def findForCustomer(customerId: CustomerId, currency: Currency): Option[CustomerPriceAgreement] < Async =
    ref.get.map(_.find(a => a.currency == currency && a.target == AgreementTarget.SpecificCustomer(customerId)))

  override def findForTier(tier: CustomerTier, currency: Currency): Option[CustomerPriceAgreement] < Async =
    ref.get.map(_.find(a => a.currency == currency && a.target == AgreementTarget.TierDefault(tier)))

  override def listAll: List[CustomerPriceAgreement] < Async =
    ref.get

  override def save(agreement: CustomerPriceAgreement): Unit < Async =
    ref.update(list =>
      list.filterNot(a => a.target == agreement.target && a.currency == agreement.currency) :+ agreement
    )

  override def delete(target: AgreementTarget, currency: Currency): Unit < Async =
    ref.update(_.filterNot(a => a.target == target && a.currency == currency))

final class InMemoryPromoCodeRepository(
    ref: AtomicRef[Map[String, PromoCode]]
) extends PromoCodeRepository:

  override def findByCode(code: String): Option[PromoCode] < Async =
    ref.get.map(_.get(code.trim.toUpperCase))

  override def listAll: List[PromoCode] < Async =
    ref.get.map(_.values.toList)

  override def incrementUsage(codeId: DiscountCodeId): Unit < Async =
    ref.update { m =>
      m.map { case (k, promo) =>
        if promo.id == codeId then
          k    -> promo.copy(constraints = promo.constraints.copy(currentUses = promo.constraints.currentUses + 1))
        else k -> promo
      }
    }

  override def save(promo: PromoCode): Unit < Async =
    ref.update { m =>
      val withoutSameId = m.filterNot { case (_, existing) => existing.id == promo.id }
      withoutSameId + (promo.code.value.trim.toUpperCase -> promo)
    }

  override def delete(id: DiscountCodeId): Unit < Async =
    ref.update(_.filterNot { case (_, p) => p.id == id })

final class InMemoryCostSheetRepository(
    ref: AtomicRef[Map[Currency, ProductionCostSheet]]
) extends CostSheetRepository:

  override def findActive(currency: Currency): Option[ProductionCostSheet] < Async =
    ref.get.map(_.get(currency))

  override def listAll: List[ProductionCostSheet] < Async =
    ref.get.map(_.values.toList)

  override def save(sheet: ProductionCostSheet): Unit < Async =
    ref.update(_ + (sheet.currency -> sheet))

/** In-memory pricing adapter: repositories and the `PricingService` over them, starting from the given records. */
object PricingMemory:

  def pricelistRepository(pricelists: List[Pricelist] = Nil): InMemoryPricelistRepository < Sync =
    AtomicRef.init(pricelists.map(p => p.currency -> p).toMap).map(new InMemoryPricelistRepository(_))

  def agreementRepository(agreements: List[CustomerPriceAgreement] = Nil): InMemoryCustomerAgreementRepository < Sync =
    AtomicRef.init(agreements).map(new InMemoryCustomerAgreementRepository(_))

  def promoRepository(promos: List[PromoCode] = Nil): InMemoryPromoCodeRepository < Sync =
    AtomicRef.init(promos.map(p => p.code.value.trim.toUpperCase -> p).toMap).map(new InMemoryPromoCodeRepository(_))

  def costSheetRepository(sheets: List[ProductionCostSheet] = Nil): InMemoryCostSheetRepository < Sync =
    AtomicRef.init(sheets.map(s => s.currency -> s).toMap).map(new InMemoryCostSheetRepository(_))

  /** In-memory `PricingService` whose shop-floor load is re-read from `capacity` (e.g. bridged from
    * `ManufacturingService.currentCapacity`, or a constant `DynamicPricingContext` in tests) on every quote.
    */
  def service(
      eventBus: EventBus,
      capacity: => DynamicPricingContext < Async,
      pricelists: List[Pricelist] = Nil,
      agreements: List[CustomerPriceAgreement] = Nil,
      promoCodes: List[PromoCode] = Nil,
      costSheets: List[ProductionCostSheet] = Nil
  ): PricingService < Sync =
    for
      pricelistRepo <- pricelistRepository(pricelists)
      agreementRepo <- agreementRepository(agreements)
      promoRepo     <- promoRepository(promoCodes)
      costSheetRepo <- costSheetRepository(costSheets)
    yield PricingServiceLive.make(
      pricelistRepo,
      agreementRepo,
      promoRepo,
      costSheetRepo,
      ShopCapacityPort.fetching(capacity),
      eventBus
    )
