package mpbuilder.pricing
package core

import mpbuilder.shared.*

/** Outbound ports owned by `pricing` — implemented by `02-o-db` and `02-o-acl-*` adapters. */

private[pricing] trait PricelistRepository:
  def findActive(currency: Currency): Either[PricingError.PricelistNotFound, Pricelist]
  def listAll: List[Pricelist] =
    Currency.values.toList.flatMap(c => findActive(c).orNone)
  def save(pricelist: Pricelist): Unit = ()

private[pricing] trait CustomerAgreementRepository:
  def findForCustomer(customerId: CustomerId, currency: Currency): Option[CustomerPriceAgreement]
  def findForTier(tier: CustomerTier, currency: Currency): Option[CustomerPriceAgreement]
  def listAll: List[CustomerPriceAgreement]                     = Nil
  def save(agreement: CustomerPriceAgreement): Unit             = ()
  def delete(target: AgreementTarget, currency: Currency): Unit = ()

private[pricing] trait PromoCodeRepository:
  def findByCode(code: String): Option[PromoCode]
  def findById(id: DiscountCodeId): Option[PromoCode] =
    listAll.find(_.id == id)
  def listAll: List[PromoCode]         = Nil
  def save(promo: PromoCode): Unit     = ()
  def delete(id: DiscountCodeId): Unit = ()
  def incrementUsage(codeId: DiscountCodeId): Unit

private[pricing] trait CostSheetRepository:
  def findActive(currency: Currency): Option[ProductionCostSheet]
  def listAll: List[ProductionCostSheet] =
    Currency.values.toList.flatMap(findActive)
  def save(sheet: ProductionCostSheet): Unit = ()

/** Outbound ACL port for shop-floor load (fed by the composition root, e.g. from `ManufacturingService`). */
private[pricing] trait ShopCapacityPort:
  def currentPricingContext: DynamicPricingContext

private[pricing] object ShopCapacityPort:
  /** Capacity port re-evaluating `fetch` (any cross-context `DynamicPricingContext` supplier) on every quote. */
  def fetching(fetch: => DynamicPricingContext): ShopCapacityPort =
    new ShopCapacityPort:
      override def currentPricingContext: DynamicPricingContext = fetch
