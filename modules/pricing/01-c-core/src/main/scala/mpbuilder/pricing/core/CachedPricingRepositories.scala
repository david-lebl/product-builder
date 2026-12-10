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

  def pricelists(underlying: PricelistRepository)(using Frame): PricelistRepository < Sync =
    CachedValue.init(CallContext.asSystem("pricing-cache")(underlying.listAll)).map { all =>
      new PricelistRepository:
        override def findActive(currency: Currency): Pricelist < (App & Abort[PricingError.PricelistNotFound]) =
          all.get.map(_.find(_.currency == currency)).someOrFail(new PricingError.PricelistNotFound(currency))

        override def listAll: AppIO[List[Pricelist]] = all.get

        override def save(pricelist: Pricelist): AppIO[Unit] =
          Sync.ensure(all.invalidate)(underlying.save(pricelist))
    }

  def agreements(underlying: CustomerAgreementRepository)(using Frame): CustomerAgreementRepository < Sync =
    CachedValue.init(CallContext.asSystem("pricing-cache")(underlying.listAll)).map { all =>
      new CustomerAgreementRepository:
        private def find(target: AgreementTarget, currency: Currency): AppIO[Option[CustomerPriceAgreement]] =
          all.get.map(_.find(a => a.target == target && a.currency == currency))

        override def findForCustomer(
            customerId: CustomerId,
            currency: Currency
        ): AppIO[Option[CustomerPriceAgreement]] =
          find(AgreementTarget.SpecificCustomer(customerId), currency)

        override def findForTier(tier: CustomerTier, currency: Currency): AppIO[Option[CustomerPriceAgreement]] =
          find(AgreementTarget.TierDefault(tier), currency)

        override def listAll: AppIO[List[CustomerPriceAgreement]] = all.get

        override def save(agreement: CustomerPriceAgreement): AppIO[Unit] =
          Sync.ensure(all.invalidate)(underlying.save(agreement))

        override def delete(target: AgreementTarget, currency: Currency): AppIO[Unit] =
          Sync.ensure(all.invalidate)(underlying.delete(target, currency))
    }

  def costSheets(underlying: CostSheetRepository)(using Frame): CostSheetRepository < Sync =
    CachedValue.init(CallContext.asSystem("pricing-cache")(underlying.listAll)).map { all =>
      new CostSheetRepository:
        override def findActive(currency: Currency): AppIO[Option[ProductionCostSheet]] =
          all.get.map(_.find(_.currency == currency))

        override def listAll: AppIO[List[ProductionCostSheet]] = all.get

        override def save(sheet: ProductionCostSheet): AppIO[Unit] =
          Sync.ensure(all.invalidate)(underlying.save(sheet))
    }
