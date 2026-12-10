package mpbuilder.pricing
package core

import mpbuilder.shared.*
import kyo.*

/** Outbound ports owned by `pricing` — implemented by `02-o-db` and `02-o-acl-*` adapters. */

private[pricing] trait PricelistRepository:
  def findActive(currency: Currency): Pricelist < (App & Abort[PricingError.PricelistNotFound])
  def listAll: AppIO[List[Pricelist]] =
    Effects.traverse(Currency.values.toList)(c => findActive(c).orNone).map(_.flatten)
  def save(pricelist: Pricelist): AppIO[Unit] = Kyo.unit

private[pricing] trait CustomerAgreementRepository:
  def findForCustomer(customerId: CustomerId, currency: Currency): AppIO[Option[CustomerPriceAgreement]]
  def findForTier(tier: CustomerTier, currency: Currency): AppIO[Option[CustomerPriceAgreement]]
  def listAll: AppIO[List[CustomerPriceAgreement]]                     = Kyo.lift(Nil)
  def save(agreement: CustomerPriceAgreement): AppIO[Unit]             = Kyo.unit
  def delete(target: AgreementTarget, currency: Currency): AppIO[Unit] = Kyo.unit

private[pricing] trait PromoCodeRepository:
  def findByCode(code: String): AppIO[Option[PromoCode]]
  def findById(id: DiscountCodeId): AppIO[Option[PromoCode]] =
    listAll.map(_.find(_.id == id))
  def listAll: AppIO[List[PromoCode]]         = Kyo.lift(Nil)
  def save(promo: PromoCode): AppIO[Unit]     = Kyo.unit
  def delete(id: DiscountCodeId): AppIO[Unit] = Kyo.unit
  def incrementUsage(codeId: DiscountCodeId): AppIO[Unit]

private[pricing] trait CostSheetRepository:
  def findActive(currency: Currency): AppIO[Option[ProductionCostSheet]]
  def listAll: AppIO[List[ProductionCostSheet]] =
    Effects.traverse(Currency.values.toList)(findActive).map(_.flatten)
  def save(sheet: ProductionCostSheet): AppIO[Unit] = Kyo.unit

/** Outbound ACL port for shop-floor load (fed by the composition root, e.g. from `ManufacturingService`). */
private[pricing] trait ShopCapacityPort:
  def currentPricingContext: AppIO[DynamicPricingContext]

private[pricing] object ShopCapacityPort:
  /** Capacity port re-evaluating `fetch` (any cross-context `DynamicPricingContext` supplier) on every quote. */
  def fetching(fetch: => AppIO[DynamicPricingContext]): ShopCapacityPort =
    new ShopCapacityPort:
      override def currentPricingContext: AppIO[DynamicPricingContext] = fetch
