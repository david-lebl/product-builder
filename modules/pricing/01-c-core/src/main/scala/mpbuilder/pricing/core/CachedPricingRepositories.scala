package mpbuilder.pricing
package core

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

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

  def pricelists(underlying: PricelistRepository): IO[PricelistRepository] =
    CachedValue.init(underlying.listAll).map { all =>
      new PricelistRepository:
        override def findActive(currency: Currency): EitherT[IO, PricingError.PricelistNotFound, Pricelist] =
          all.get.map(_.find(_.currency == currency)).someOrFail(new PricingError.PricelistNotFound(currency))

        override def listAll: IO[List[Pricelist]] = all.get

        override def save(pricelist: Pricelist): IO[Unit] =
          (underlying.save(pricelist)).guarantee(all.invalidate)
    }

  def agreements(underlying: CustomerAgreementRepository): IO[CustomerAgreementRepository] =
    CachedValue.init(underlying.listAll).map { all =>
      new CustomerAgreementRepository:
        private def find(target: AgreementTarget, currency: Currency): IO[Option[CustomerPriceAgreement]] =
          all.get.map(_.find(a => a.target == target && a.currency == currency))

        override def findForCustomer(customerId: CustomerId, currency: Currency): IO[Option[CustomerPriceAgreement]] =
          find(AgreementTarget.SpecificCustomer(customerId), currency)

        override def findForTier(tier: CustomerTier, currency: Currency): IO[Option[CustomerPriceAgreement]] =
          find(AgreementTarget.TierDefault(tier), currency)

        override def listAll: IO[List[CustomerPriceAgreement]] = all.get

        override def save(agreement: CustomerPriceAgreement): IO[Unit] =
          (underlying.save(agreement)).guarantee(all.invalidate)

        override def delete(target: AgreementTarget, currency: Currency): IO[Unit] =
          (underlying.delete(target, currency)).guarantee(all.invalidate)
    }

  def costSheets(underlying: CostSheetRepository): IO[CostSheetRepository] =
    CachedValue.init(underlying.listAll).map { all =>
      new CostSheetRepository:
        override def findActive(currency: Currency): IO[Option[ProductionCostSheet]] =
          all.get.map(_.find(_.currency == currency))

        override def listAll: IO[List[ProductionCostSheet]] = all.get

        override def save(sheet: ProductionCostSheet): IO[Unit] =
          (underlying.save(sheet)).guarantee(all.invalidate)
    }
