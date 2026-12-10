package mpbuilder.pricing
package core

import mpbuilder.shared.*
import zio.*

/** Outbound ports owned by `pricing` — implemented by `02-o-db` and `02-o-acl-*` adapters. */

private[pricing] trait PricelistRepository:
  def findActive(currency: Currency): IO[PricingError.PricelistNotFound, Pricelist]
  def listAll: UIO[List[Pricelist]] =
    Effects.traverse(Currency.values.toList)(c => findActive(c).orNone).map(_.flatten)
  def save(pricelist: Pricelist): UIO[Unit] = ZIO.unit

private[pricing] trait CustomerAgreementRepository:
  def findForCustomer(customerId: CustomerId, currency: Currency): UIO[Option[CustomerPriceAgreement]]
  def findForTier(tier: CustomerTier, currency: Currency): UIO[Option[CustomerPriceAgreement]]
  def listAll: UIO[List[CustomerPriceAgreement]]                     = ZIO.succeed(Nil)
  def save(agreement: CustomerPriceAgreement): UIO[Unit]             = ZIO.unit
  def delete(target: AgreementTarget, currency: Currency): UIO[Unit] = ZIO.unit

private[pricing] trait PromoCodeRepository:
  def findByCode(code: String): UIO[Option[PromoCode]]
  def findById(id: DiscountCodeId): UIO[Option[PromoCode]] =
    listAll.map(_.find(_.id == id))
  def listAll: UIO[List[PromoCode]]         = ZIO.succeed(Nil)
  def save(promo: PromoCode): UIO[Unit]     = ZIO.unit
  def delete(id: DiscountCodeId): UIO[Unit] = ZIO.unit
  def incrementUsage(codeId: DiscountCodeId): UIO[Unit]

private[pricing] trait CostSheetRepository:
  def findActive(currency: Currency): UIO[Option[ProductionCostSheet]]
  def listAll: UIO[List[ProductionCostSheet]] =
    Effects.traverse(Currency.values.toList)(findActive).map(_.flatten)
  def save(sheet: ProductionCostSheet): UIO[Unit] = ZIO.unit

/** Outbound ACL port for shop-floor load (fed by the composition root, e.g. from `ManufacturingService`). */
private[pricing] trait ShopCapacityPort:
  def currentPricingContext: UIO[DynamicPricingContext]

private[pricing] object ShopCapacityPort:
  /** Capacity port re-evaluating `fetch` (any cross-context `DynamicPricingContext` supplier) on every quote. */
  def fetching(fetch: => UIO[DynamicPricingContext]): ShopCapacityPort =
    new ShopCapacityPort:
      override def currentPricingContext: UIO[DynamicPricingContext] = fetch
