package mpbuilder.pricing
package core

import mpbuilder.shared.*
import zio.*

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

  def pricelists(underlying: PricelistRepository): UIO[PricelistRepository] =
    CachedValue.init(underlying.listAll).map { all =>
      new PricelistRepository:
        override def findActive(currency: Currency): IO[PricingError.PricelistNotFound, Pricelist] =
          all.get.map(_.find(_.currency == currency)).someOrFail(new PricingError.PricelistNotFound(currency))

        override def listAll: UIO[List[Pricelist]] = all.get

        override def save(pricelist: Pricelist): UIO[Unit] =
          underlying.save(pricelist).ensuring(all.invalidate)
    }

  def agreements(underlying: CustomerAgreementRepository): UIO[CustomerAgreementRepository] =
    CachedValue.init(underlying.listAll).map { all =>
      new CustomerAgreementRepository:
        private def find(target: AgreementTarget, currency: Currency): UIO[Option[CustomerPriceAgreement]] =
          all.get.map(_.find(a => a.target == target && a.currency == currency))

        override def findForCustomer(customerId: CustomerId, currency: Currency): UIO[Option[CustomerPriceAgreement]] =
          find(AgreementTarget.SpecificCustomer(customerId), currency)

        override def findForTier(tier: CustomerTier, currency: Currency): UIO[Option[CustomerPriceAgreement]] =
          find(AgreementTarget.TierDefault(tier), currency)

        override def listAll: UIO[List[CustomerPriceAgreement]] = all.get

        override def save(agreement: CustomerPriceAgreement): UIO[Unit] =
          underlying.save(agreement).ensuring(all.invalidate)

        override def delete(target: AgreementTarget, currency: Currency): UIO[Unit] =
          underlying.delete(target, currency).ensuring(all.invalidate)
    }

  def costSheets(underlying: CostSheetRepository): UIO[CostSheetRepository] =
    CachedValue.init(underlying.listAll).map { all =>
      new CostSheetRepository:
        override def findActive(currency: Currency): UIO[Option[ProductionCostSheet]] =
          all.get.map(_.find(_.currency == currency))

        override def listAll: UIO[List[ProductionCostSheet]] = all.get

        override def save(sheet: ProductionCostSheet): UIO[Unit] =
          underlying.save(sheet).ensuring(all.invalidate)
    }
