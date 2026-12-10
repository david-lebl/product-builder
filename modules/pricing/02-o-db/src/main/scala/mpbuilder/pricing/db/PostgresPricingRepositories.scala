package mpbuilder.pricing
package db

import core.*
import kyo.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.{Database, MigrationSet, SqlColumns}
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

/** Pricing configuration (pricelists, agreements, cost sheets) is stored as JSONB documents; promo codes are
  * relational rows.
  */
private[pricing] object PricingDbKeys:
  given SqlNaming = SqlNaming.SnakeCase

  given SqlSchema.Column[Pricelist]              = Sql.jsonColumn
  given SqlSchema.Column[CustomerPriceAgreement] = Sql.jsonColumn
  given SqlSchema.Column[ProductionCostSheet]    = Sql.jsonColumn

  final case class PromoRow(
      id: DiscountCodeId,
      code: NonEmptyString,
      isActive: Boolean,
      benefitKind: String,
      benefitPercent: Option[Percentage],
      benefitAmount: Option[Money],
      benefitCurrency: Option[Currency],
      validFrom: Option[Instant],
      validUntil: Option[Instant],
      maxUses: Option[Int],
      currentUses: Int,
      minimumOrderNet: Option[Money],
      allowedCategories: Chunk[String],
      allowedSegments: Chunk[String],
      allowedCustomerIds: Chunk[String],
      createdAt: Instant
  ):
    def toDomain: PromoCode =
      val benefit = benefitKind match
        case "PercentageOff"  => PromoBenefit.PercentageOff(benefitPercent.get)
        case "FixedAmountOff" => PromoBenefit.FixedAmountOff(Price(benefitAmount.get, benefitCurrency.get))
        case _                => PromoBenefit.FreeDelivery
      val segments = CustomerSegment.values.map(s => s.toString -> s).toMap
      PromoCode(
        id,
        code,
        benefit,
        PromoConstraints(
          validFrom,
          validUntil,
          maxUses,
          currentUses,
          minimumOrderNet,
          allowedCategories.map(c => SqlColumns.decoded("CategoryId", CategoryId(c))).toSet,
          allowedSegments
            .map(s => SqlColumns.decoded("CustomerSegment", Validation.fromOptionWith(s)(segments.get(s))))
            .toSet,
          allowedCustomerIds.map(c => SqlColumns.decoded("CustomerId", CustomerId(c))).toSet
        ),
        isActive,
        createdAt
      )

  def sortedStrings(values: Set[String]): Chunk[String] = Chunk.from(values.toList.sorted)

  def target(t: AgreementTarget): (String, String) = t match
    case AgreementTarget.SpecificCustomer(id) => ("SpecificCustomer", id.value)
    case AgreementTarget.TierDefault(tier)    => ("TierDefault", tier.toString)

  def normalizeCode(raw: String): String = raw.trim.toUpperCase

import PricingDbKeys.{given, *}

private[pricing] final class PostgresPricelistRepository(db: Database) extends PricelistRepository:

  override def findActive(currency: Currency): Pricelist < (Async & Abort[PricingError.PricelistNotFound]) =
    db.run(
      sql"SELECT doc FROM pricing.pricelists WHERE currency = ${currency.toString}".as[Pricelist].run.map(_.headOption)
    ).someOrFail(new PricingError.PricelistNotFound(currency))

  override def listAll: List[Pricelist] < Async =
    db.run(sql"SELECT doc FROM pricing.pricelists ORDER BY currency".as[Pricelist].run.map(_.toList))

  override def save(p: Pricelist): Unit < Async =
    db.tx(
      sql"""INSERT INTO pricing.pricelists (currency, id, version, doc)
            VALUES (${p.currency.toString}, ${p.id.value}, ${p.version.value}, $p)
            ON CONFLICT (currency) DO UPDATE SET
              id = EXCLUDED.id, version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()""".execute
    ).unit

private[pricing] final class PostgresCustomerAgreementRepository(db: Database) extends CustomerAgreementRepository:

  private def find(kind: String, ref: String, currency: Currency): Option[CustomerPriceAgreement] < Async =
    db.run(
      sql"""SELECT doc FROM pricing.customer_agreements
            WHERE target_kind = $kind AND target_ref = $ref AND currency = ${currency.toString}"""
        .as[CustomerPriceAgreement]
        .run
        .map(_.headOption)
    )

  override def findForCustomer(customerId: CustomerId, currency: Currency): Option[CustomerPriceAgreement] < Async =
    find("SpecificCustomer", customerId.value, currency)

  override def findForTier(tier: CustomerTier, currency: Currency): Option[CustomerPriceAgreement] < Async =
    find("TierDefault", tier.toString, currency)

  override def listAll: List[CustomerPriceAgreement] < Async =
    db.run(
      sql"SELECT doc FROM pricing.customer_agreements ORDER BY position".as[CustomerPriceAgreement].run.map(_.toList)
    )

  override def save(a: CustomerPriceAgreement): Unit < Async =
    val (kind, ref) = target(a.target)
    db.tx(
      sql"""INSERT INTO pricing.customer_agreements (target_kind, target_ref, currency, doc)
            VALUES ($kind, $ref, ${a.currency.toString}, $a)
            ON CONFLICT (target_kind, target_ref, currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()""".execute
    ).unit

  override def delete(t: AgreementTarget, currency: Currency): Unit < Async =
    val (kind, ref) = target(t)
    db.tx(
      sql"""DELETE FROM pricing.customer_agreements
            WHERE target_kind = $kind AND target_ref = $ref AND currency = ${currency.toString}""".execute
    ).unit

private[pricing] final class PostgresPromoCodeRepository(db: Database) extends PromoCodeRepository:

  private def select(using Frame) =
    sql"""SELECT id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency, valid_from,
                 valid_until, max_uses, current_uses, minimum_order_net, allowed_categories, allowed_segments,
                 allowed_customer_ids, created_at
          FROM pricing.promo_codes"""

  private def query(where: Sql.Fragment[Any])(using Frame): List[PromoCode] < Async =
    db.run((select ++ where).as[PromoRow].run.map(_.toList.map(_.toDomain)))

  override def findByCode(code: String): Option[PromoCode] < Async =
    query(sql" WHERE upper(btrim(code)) = ${normalizeCode(code)}").map(_.headOption)

  override def findById(id: DiscountCodeId): Option[PromoCode] < Async =
    query(sql" WHERE id = $id").map(_.headOption)

  override def listAll: List[PromoCode] < Async =
    query(sql" ORDER BY upper(btrim(code))")

  /** Mirrors the in-memory semantics: a promo replaces any existing one with the same id OR code. */
  override def save(p: PromoCode): Unit < Async =
    val (kind, percent, amount) = p.benefit match
      case PromoBenefit.PercentageOff(pct)  => ("PercentageOff", Some(pct), None)
      case PromoBenefit.FixedAmountOff(amt) => ("FixedAmountOff", None, Some(amt))
      case PromoBenefit.FreeDelivery        => ("FreeDelivery", None, None)
    val c = p.constraints
    db.tx {
      for
        _ <-
          sql"DELETE FROM pricing.promo_codes WHERE id = ${p.id} OR upper(btrim(code)) = ${normalizeCode(p.code.value)}".execute
        _ <- sql"""INSERT INTO pricing.promo_codes
                     (id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency, valid_from,
                      valid_until, max_uses, current_uses, minimum_order_net, allowed_categories, allowed_segments,
                      allowed_customer_ids, created_at)
                   VALUES (${p.id}, ${p.code}, ${p.isActive}, $kind, $percent, ${amount.map(_.amount)},
                           ${amount.map(_.currency)}, ${c.validFrom}, ${c.validUntil}, ${c.maxUses}, ${c.currentUses},
                           ${c.minimumOrderNet}, ${sortedStrings(c.allowedCategories.map(_.value))},
                           ${sortedStrings(c.allowedSegments.map(_.toString))},
                           ${sortedStrings(c.allowedCustomerIds.map(_.value))}, ${p.createdAt})""".execute
      yield ()
    }

  override def delete(id: DiscountCodeId): Unit < Async =
    db.tx(sql"DELETE FROM pricing.promo_codes WHERE id = $id".execute).unit

  /** Atomic, race-free redemption counter (no read-modify-write in the application). */
  override def incrementUsage(codeId: DiscountCodeId): Unit < Async =
    db.tx(
      sql"""UPDATE pricing.promo_codes SET current_uses = current_uses + 1, updated_at = now()
            WHERE id = $codeId""".execute
    ).unit

private[pricing] final class PostgresCostSheetRepository(db: Database) extends CostSheetRepository:

  override def findActive(currency: Currency): Option[ProductionCostSheet] < Async =
    db.run(
      sql"SELECT doc FROM pricing.cost_sheets WHERE currency = ${currency.toString}"
        .as[ProductionCostSheet]
        .run
        .map(_.headOption)
    )

  override def listAll: List[ProductionCostSheet] < Async =
    db.run(sql"SELECT doc FROM pricing.cost_sheets ORDER BY currency".as[ProductionCostSheet].run.map(_.toList))

  override def save(s: ProductionCostSheet): Unit < Async =
    db.tx(
      sql"""INSERT INTO pricing.cost_sheets (currency, doc) VALUES (${s.currency.toString}, $s)
            ON CONFLICT (currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()""".execute
    ).unit

/** Adapter turning any `DynamicPricingContext` supplier into the `private[pricing]` capacity port. */
private[pricing] final class FetchShopCapacityPort(fetch: => DynamicPricingContext < Async) extends ShopCapacityPort:
  override def currentPricingContext: DynamicPricingContext < Async = fetch

/** PostgreSQL-backed pricing repositories. */
private[pricing] final case class PricingRepositories(
    pricelists: PostgresPricelistRepository,
    agreements: PostgresCustomerAgreementRepository,
    promoCodes: PostgresPromoCodeRepository,
    costSheets: PostgresCostSheetRepository
)

object PricingDb:
  val migrations: MigrationSet = MigrationSet("pricing", "V1__pricing.sql")

  private[pricing] def repositories(db: Database): PricingRepositories =
    PricingRepositories(
      new PostgresPricelistRepository(db),
      new PostgresCustomerAgreementRepository(db),
      new PostgresPromoCodeRepository(db),
      new PostgresCostSheetRepository(db)
    )

  /** `PricingService` backed by PostgreSQL, with shop-floor load supplied by any cross-context effect.
    *
    * Pricelists, customer agreements and cost sheets are cached in memory and invalidated by the service's own
    * writes (one application instance per database — see `CachedPricingRepositories`); promo codes are always read
    * from the database.
    */
  def service(db: Database, eventBus: EventBus, capacity: => DynamicPricingContext < Async)(using
      Frame
  ): PricingService < Sync =
    val r = repositories(db)
    for
      pricelists <- CachedPricingRepositories.pricelists(r.pricelists)
      agreements <- CachedPricingRepositories.agreements(r.agreements)
      costSheets <- CachedPricingRepositories.costSheets(r.costSheets)
    yield PricingServiceLive.make(
      pricelists,
      agreements,
      r.promoCodes,
      costSheets,
      new FetchShopCapacityPort(capacity),
      eventBus
    )

  /** Seeds pricing master data when no pricelist exists yet. Returns `true` when seeded. */
  def seedIfEmpty(
      db: Database,
      pricelists: List[Pricelist],
      agreements: List[CustomerPriceAgreement],
      promoCodes: List[PromoCode],
      costSheets: List[ProductionCostSheet]
  ): Boolean < Async =
    val r = repositories(db)
    r.pricelists.listAll.map { existing =>
      if existing.nonEmpty then false
      else
        for
          _ <- Kyo.foreachDiscard(pricelists)(r.pricelists.save)
          _ <- Kyo.foreachDiscard(agreements)(r.agreements.save)
          _ <- Kyo.foreachDiscard(promoCodes)(r.promoCodes.save)
          _ <- Kyo.foreachDiscard(costSheets)(r.costSheets.save)
        yield true
    }
