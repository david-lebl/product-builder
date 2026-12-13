package mpbuilder.pricing
package core

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** Outbound ports owned by `pricing` — implemented by `02-o-db` and `02-o-acl-*` adapters. */

private[pricing] trait PricelistRepository:
  def findActive(currency: Currency): EitherT[IO, PricingError.PricelistNotFound, Pricelist]
  def listAll: IO[List[Pricelist]] =
    Currency.values.toList.traverse(c => findActive(c).orNone).map(_.flatten)
  def save(pricelist: Pricelist): IO[Unit] = IO.unit

private[pricing] trait CustomerAgreementRepository:
  def findForCustomer(customerId: CustomerId, currency: Currency): IO[Option[CustomerPriceAgreement]]
  def findForTier(tier: CustomerTier, currency: Currency): IO[Option[CustomerPriceAgreement]]
  def listAll: IO[List[CustomerPriceAgreement]]                     = IO.pure(Nil)
  def save(agreement: CustomerPriceAgreement): IO[Unit]             = IO.unit
  def delete(target: AgreementTarget, currency: Currency): IO[Unit] = IO.unit

private[pricing] trait PromoCodeRepository:
  def findByCode(code: String): IO[Option[PromoCode]]
  def findById(id: DiscountCodeId): IO[Option[PromoCode]] =
    listAll.map(_.find(_.id == id))
  def listAll: IO[List[PromoCode]]         = IO.pure(Nil)
  def save(promo: PromoCode): IO[Unit]     = IO.unit
  def delete(id: DiscountCodeId): IO[Unit] = IO.unit
  def incrementUsage(codeId: DiscountCodeId): IO[Unit]

private[pricing] trait CostSheetRepository:
  def findActive(currency: Currency): IO[Option[ProductionCostSheet]]
  def listAll: IO[List[ProductionCostSheet]] =
    Currency.values.toList.traverse(findActive).map(_.flatten)
  def save(sheet: ProductionCostSheet): IO[Unit] = IO.unit

/** Outbound ACL port for shop-floor load (fed by the composition root, e.g. from `ManufacturingService`). */
private[pricing] trait ShopCapacityPort:
  def currentPricingContext: IO[DynamicPricingContext]

private[pricing] object ShopCapacityPort:
  /** Capacity port re-evaluating `fetch` (any cross-context `DynamicPricingContext` supplier) on every quote. */
  def fetching(fetch: => IO[DynamicPricingContext]): ShopCapacityPort =
    new ShopCapacityPort:
      override def currentPricingContext: IO[DynamicPricingContext] = fetch
