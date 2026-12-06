package mpbuilder.pricing
package core

import mpbuilder.shared.*
import kyo.*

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
    new PricelistRepository:
      private val all = CachedValue(underlying.listAll)

      override def findActive(currency: Currency): Pricelist < (Async & Abort[PricingError.PricelistNotFound]) =
        all.get.map(_.find(_.currency == currency)).someOrFail(new PricingError.PricelistNotFound(currency))

      override def listAll: List[Pricelist] < Async = all.get

      override def save(pricelist: Pricelist): Unit < Async =
        underlying.save(pricelist).andThen(all.invalidate)

  def agreements(underlying: CustomerAgreementRepository): CustomerAgreementRepository =
    new CustomerAgreementRepository:
      private val all = CachedValue(underlying.listAll)

      private def find(target: AgreementTarget, currency: Currency): Option[CustomerPriceAgreement] < Async =
        all.get.map(_.find(a => a.target == target && a.currency == currency))

      override def findForCustomer(customerId: CustomerId, currency: Currency): Option[CustomerPriceAgreement] < Async =
        find(AgreementTarget.SpecificCustomer(customerId), currency)

      override def findForTier(tier: CustomerTier, currency: Currency): Option[CustomerPriceAgreement] < Async =
        find(AgreementTarget.TierDefault(tier), currency)

      override def listAll: List[CustomerPriceAgreement] < Async = all.get

      override def save(agreement: CustomerPriceAgreement): Unit < Async =
        underlying.save(agreement).andThen(all.invalidate)

      override def delete(target: AgreementTarget, currency: Currency): Unit < Async =
        underlying.delete(target, currency).andThen(all.invalidate)

  def costSheets(underlying: CostSheetRepository): CostSheetRepository =
    new CostSheetRepository:
      private val all = CachedValue(underlying.listAll)

      override def findActive(currency: Currency): Option[ProductionCostSheet] < Async =
        all.get.map(_.find(_.currency == currency))

      override def listAll: List[ProductionCostSheet] < Async = all.get

      override def save(sheet: ProductionCostSheet): Unit < Async =
        underlying.save(sheet).andThen(all.invalidate)
