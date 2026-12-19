package mpbuilder.pricing.memory

import mpbuilder.pricing.*
import mpbuilder.pricing.core.*
import mpbuilder.shared.*

import java.util.concurrent.atomic.AtomicReference

/** In-memory `PricelistRepository` (one active pricelist per currency). */
final class InMemoryPricelistRepository(
    ref: AtomicReference[Map[Currency, Pricelist]]
) extends PricelistRepository:

  override def findActive(currency: Currency): Either[PricingError.PricelistNotFound, Pricelist] =
    ref.get().get(currency).toRight(new PricingError.PricelistNotFound(currency))

  override def listAll: List[Pricelist] =
    ref.get().values.toList

  override def save(pricelist: Pricelist): Unit =
    ref.update(_ + (pricelist.currency -> pricelist))

final class InMemoryCustomerAgreementRepository(
    ref: AtomicReference[List[CustomerPriceAgreement]]
) extends CustomerAgreementRepository:

  override def findForCustomer(customerId: CustomerId, currency: Currency): Option[CustomerPriceAgreement] =
    ref.get().find(a => a.currency == currency && a.target == AgreementTarget.SpecificCustomer(customerId))

  override def findForTier(tier: CustomerTier, currency: Currency): Option[CustomerPriceAgreement] =
    ref.get().find(a => a.currency == currency && a.target == AgreementTarget.TierDefault(tier))

  override def listAll: List[CustomerPriceAgreement] =
    ref.get()

  override def save(agreement: CustomerPriceAgreement): Unit =
    ref.update(list =>
      list.filterNot(a => a.target == agreement.target && a.currency == agreement.currency) :+ agreement
    )

  override def delete(target: AgreementTarget, currency: Currency): Unit =
    ref.update(_.filterNot(a => a.target == target && a.currency == currency))

final class InMemoryPromoCodeRepository(
    ref: AtomicReference[Map[String, PromoCode]]
) extends PromoCodeRepository:

  override def findByCode(code: String): Option[PromoCode] =
    ref.get().get(code.trim.toUpperCase)

  override def listAll: List[PromoCode] =
    ref.get().values.toList

  override def incrementUsage(codeId: DiscountCodeId): Unit =
    ref.update { m =>
      m.map { case (k, promo) =>
        if promo.id == codeId then
          k    -> promo.copy(constraints = promo.constraints.copy(currentUses = promo.constraints.currentUses + 1))
        else k -> promo
      }
    }

  override def save(promo: PromoCode): Unit =
    ref.update { m =>
      val withoutSameId = m.filterNot { case (_, existing) => existing.id == promo.id }
      withoutSameId + (promo.code.value.trim.toUpperCase -> promo)
    }

  override def delete(id: DiscountCodeId): Unit =
    ref.update(_.filterNot { case (_, p) => p.id == id })

final class InMemoryCostSheetRepository(
    ref: AtomicReference[Map[Currency, ProductionCostSheet]]
) extends CostSheetRepository:

  override def findActive(currency: Currency): Option[ProductionCostSheet] =
    ref.get().get(currency)

  override def listAll: List[ProductionCostSheet] =
    ref.get().values.toList

  override def save(sheet: ProductionCostSheet): Unit =
    ref.update(_ + (sheet.currency -> sheet))

/** In-memory pricing adapter: repositories and the `PricingService` over them, starting from the given records. */
object PricingMemory:

  def pricelistRepository(pricelists: List[Pricelist] = Nil): InMemoryPricelistRepository =
    new InMemoryPricelistRepository(new AtomicReference(pricelists.map(p => p.currency -> p).toMap))

  def agreementRepository(agreements: List[CustomerPriceAgreement] = Nil): InMemoryCustomerAgreementRepository =
    new InMemoryCustomerAgreementRepository(new AtomicReference(agreements))

  def promoRepository(promos: List[PromoCode] = Nil): InMemoryPromoCodeRepository =
    new InMemoryPromoCodeRepository(new AtomicReference(promos.map(p => p.code.value.trim.toUpperCase -> p).toMap))

  def costSheetRepository(sheets: List[ProductionCostSheet] = Nil): InMemoryCostSheetRepository =
    new InMemoryCostSheetRepository(new AtomicReference(sheets.map(s => s.currency -> s).toMap))

  /** In-memory `PricingService` whose shop-floor load is re-read from `capacity` (e.g. bridged from
    * `ManufacturingService.currentCapacity`, or a constant `DynamicPricingContext` in tests) on every quote.
    */
  def service(
      eventBus: EventBus,
      capacity: => DynamicPricingContext,
      pricelists: List[Pricelist] = Nil,
      agreements: List[CustomerPriceAgreement] = Nil,
      promoCodes: List[PromoCode] = Nil,
      costSheets: List[ProductionCostSheet] = Nil
  ): PricingService =
    PricingServiceLive.make(
      pricelistRepository(pricelists),
      agreementRepository(agreements),
      promoRepository(promoCodes),
      costSheetRepository(costSheets),
      ShopCapacityPort.fetching(capacity),
      eventBus
    )
