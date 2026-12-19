package mpbuilder.pricing
package core

import mpbuilder.shared.*

/** Read-through, write-invalidated in-memory copies of the document-shaped pricing configuration
  * (pricelists, customer agreements, production cost sheets), so a quote doesn't re-read and re-decode
  * them from storage. Each decorator loads the whole (small) set once via `listAll` and answers lookups
  * from memory; every save/delete through it drops the copy (see [[CachedValue]] for the race semantics).
  *
  * Promo codes are deliberately NOT cached: their usage counters change on every redemption.
  *
  * The copies are per-process, so they assume all writes go through this application instance
  * (one instance per database — the current deployment model).
  */
private[pricing] object CachedPricingRepositories:

  def pricelists(underlying: PricelistRepository): PricelistRepository =
    val all = CachedValue.init(underlying.listAll)
    new PricelistRepository:
      override def findActive(currency: Currency): Either[PricingError.PricelistNotFound, Pricelist] =
        all.get.find(_.currency == currency).toRight(new PricingError.PricelistNotFound(currency))

      override def listAll: List[Pricelist] = all.get

      override def save(pricelist: Pricelist): Unit =
        try underlying.save(pricelist)
        finally all.invalidate()

  def agreements(underlying: CustomerAgreementRepository): CustomerAgreementRepository =
    val all = CachedValue.init(underlying.listAll)
    new CustomerAgreementRepository:
      private def find(target: AgreementTarget, currency: Currency): Option[CustomerPriceAgreement] =
        all.get.find(a => a.target == target && a.currency == currency)

      override def findForCustomer(customerId: CustomerId, currency: Currency): Option[CustomerPriceAgreement] =
        find(AgreementTarget.SpecificCustomer(customerId), currency)

      override def findForTier(tier: CustomerTier, currency: Currency): Option[CustomerPriceAgreement] =
        find(AgreementTarget.TierDefault(tier), currency)

      override def listAll: List[CustomerPriceAgreement] = all.get

      override def save(agreement: CustomerPriceAgreement): Unit =
        try underlying.save(agreement)
        finally all.invalidate()

      override def delete(target: AgreementTarget, currency: Currency): Unit =
        try underlying.delete(target, currency)
        finally all.invalidate()

  def costSheets(underlying: CostSheetRepository): CostSheetRepository =
    val all = CachedValue.init(underlying.listAll)
    new CostSheetRepository:
      override def findActive(currency: Currency): Option[ProductionCostSheet] =
        all.get.find(_.currency == currency)

      override def listAll: List[ProductionCostSheet] = all.get

      override def save(sheet: ProductionCostSheet): Unit =
        try underlying.save(sheet)
        finally all.invalidate()
