package mpbuilder.pricing
package db

import core.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import mpbuilder.json.DomainCodecs.given
import mpbuilder.platform.db.*
import mpbuilder.shared.*
import skunk.*
import skunk.codec.all.*
import skunk.implicits.*

import java.time.Instant

/** Pricing configuration (pricelists, agreements, cost sheets) is stored as JSONB documents; promo codes are
  * relational rows.
  */
private[pricing] object PricingDbKeys:

  val pricelistCodec: Codec[Pricelist]              = SqlColumns.json[Pricelist]("Pricelist")
  val agreementCodec: Codec[CustomerPriceAgreement] = SqlColumns.json[CustomerPriceAgreement]("CustomerPriceAgreement")
  val costSheetCodec: Codec[ProductionCostSheet]    = SqlColumns.json[ProductionCostSheet]("ProductionCostSheet")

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
      allowedCategories: List[String],
      allowedSegments: List[String],
      allowedCustomerIds: List[String],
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

  val promoRowCodec: Codec[PromoRow] =
    (SharedColumns.discountCodeId *: SharedColumns.nonEmptyString *: bool *: text *:
      SharedColumns.percentage.opt *: SharedColumns.money.opt *: SharedColumns.currency.opt *:
      SharedColumns.instant.opt *: SharedColumns.instant.opt *: int4.opt *: int4 *:
      SharedColumns.money.opt *: SqlColumns.textList *: SqlColumns.textList *: SqlColumns.textList *:
      SharedColumns.instant).to[PromoRow]

  def sortedStrings(values: Set[String]): List[String] = List.from(values.toList.sorted)

  def target(t: AgreementTarget): (String, String) = t match
    case AgreementTarget.SpecificCustomer(id) => ("SpecificCustomer", id.value)
    case AgreementTarget.TierDefault(tier)    => ("TierDefault", tier.toString)

  def normalizeCode(raw: String): String = raw.trim.toUpperCase

import PricingDbKeys.*

private[pricing] final class PostgresPricelistRepository(db: Database) extends PricelistRepository:

  private val findActiveQuery =
    sql"SELECT doc FROM pricing.pricelists WHERE currency = $text".query(pricelistCodec)

  private val listAllQuery =
    sql"SELECT doc FROM pricing.pricelists ORDER BY currency".query(pricelistCodec)

  private val saveCmd =
    sql"""INSERT INTO pricing.pricelists (currency, id, version, doc)
          VALUES ($text, $text, $text, $pricelistCodec)
          ON CONFLICT (currency) DO UPDATE SET
            id = EXCLUDED.id, version = EXCLUDED.version, doc = EXCLUDED.doc, updated_at = now()""".command

  override def findActive(currency: Currency): EitherT[IO, PricingError.PricelistNotFound, Pricelist] =
    db.run(_.option(findActiveQuery)(currency.toString)).someOrFail(new PricingError.PricelistNotFound(currency))

  override def listAll: IO[List[Pricelist]] =
    db.run(_.execute(listAllQuery))

  override def save(p: Pricelist): IO[Unit] =
    db.tx(_.execute(saveCmd)((p.currency.toString, p.id.value, p.version.value, p))).void

private[pricing] final class PostgresCustomerAgreementRepository(db: Database) extends CustomerAgreementRepository:

  private val findQuery =
    sql"""SELECT doc FROM pricing.customer_agreements
          WHERE target_kind = $text AND target_ref = $text AND currency = $text""".query(agreementCodec)

  private val listAllQuery =
    sql"SELECT doc FROM pricing.customer_agreements ORDER BY position".query(agreementCodec)

  private val saveCmd =
    sql"""INSERT INTO pricing.customer_agreements (target_kind, target_ref, currency, doc)
          VALUES ($text, $text, $text, $agreementCodec)
          ON CONFLICT (target_kind, target_ref, currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()""".command

  private val deleteCmd =
    sql"""DELETE FROM pricing.customer_agreements
          WHERE target_kind = $text AND target_ref = $text AND currency = $text""".command

  private def find(kind: String, ref: String, currency: Currency): IO[Option[CustomerPriceAgreement]] =
    db.run(_.option(findQuery)((kind, ref, currency.toString)))

  override def findForCustomer(customerId: CustomerId, currency: Currency): IO[Option[CustomerPriceAgreement]] =
    find("SpecificCustomer", customerId.value, currency)

  override def findForTier(tier: CustomerTier, currency: Currency): IO[Option[CustomerPriceAgreement]] =
    find("TierDefault", tier.toString, currency)

  override def listAll: IO[List[CustomerPriceAgreement]] =
    db.run(_.execute(listAllQuery))

  override def save(a: CustomerPriceAgreement): IO[Unit] =
    val (kind, ref) = target(a.target)
    db.tx(_.execute(saveCmd)((kind, ref, a.currency.toString, a))).void

  override def delete(t: AgreementTarget, currency: Currency): IO[Unit] =
    val (kind, ref) = target(t)
    db.tx(_.execute(deleteCmd)((kind, ref, currency.toString))).void

private[pricing] final class PostgresPromoCodeRepository(db: Database) extends PromoCodeRepository:

  private val findByCodeQuery =
    sql"""SELECT id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency, valid_from,
                 valid_until, max_uses, current_uses, minimum_order_net, allowed_categories, allowed_segments,
                 allowed_customer_ids, created_at
          FROM pricing.promo_codes
          WHERE upper(btrim(code)) = $text""".query(promoRowCodec)

  private val findByIdQuery =
    sql"""SELECT id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency, valid_from,
                 valid_until, max_uses, current_uses, minimum_order_net, allowed_categories, allowed_segments,
                 allowed_customer_ids, created_at
          FROM pricing.promo_codes
          WHERE id = ${SharedColumns.discountCodeId}""".query(promoRowCodec)

  private val listAllQuery =
    sql"""SELECT id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency, valid_from,
                 valid_until, max_uses, current_uses, minimum_order_net, allowed_categories, allowed_segments,
                 allowed_customer_ids, created_at
          FROM pricing.promo_codes
          ORDER BY upper(btrim(code))""".query(promoRowCodec)

  private val deleteByIdOrCodeCmd =
    sql"DELETE FROM pricing.promo_codes WHERE id = ${SharedColumns.discountCodeId} OR upper(btrim(code)) = $text".command

  private val insertCmd: Command[PromoRow] =
    sql"""INSERT INTO pricing.promo_codes
            (id, code, is_active, benefit_kind, benefit_percent, benefit_amount, benefit_currency, valid_from,
             valid_until, max_uses, current_uses, minimum_order_net, allowed_categories, allowed_segments,
             allowed_customer_ids, created_at)
          VALUES ($promoRowCodec)""".command

  private val deleteByIdCmd =
    sql"DELETE FROM pricing.promo_codes WHERE id = ${SharedColumns.discountCodeId}".command

  private val incrementUsageCmd =
    sql"""UPDATE pricing.promo_codes SET current_uses = current_uses + 1, updated_at = now()
          WHERE id = ${SharedColumns.discountCodeId}""".command

  override def findByCode(code: String): IO[Option[PromoCode]] =
    db.run(_.option(findByCodeQuery)(normalizeCode(code))).map(_.map(_.toDomain))

  override def findById(id: DiscountCodeId): IO[Option[PromoCode]] =
    db.run(_.option(findByIdQuery)(id)).map(_.map(_.toDomain))

  override def listAll: IO[List[PromoCode]] =
    db.run(_.execute(listAllQuery)).map(_.map(_.toDomain))

  /** Mirrors the in-memory semantics: a promo replaces any existing one with the same id OR code. */
  override def save(p: PromoCode): IO[Unit] =
    val (kind, percent, amount) = p.benefit match
      case PromoBenefit.PercentageOff(pct)  => ("PercentageOff", Some(pct), None)
      case PromoBenefit.FixedAmountOff(amt) => ("FixedAmountOff", None, Some(amt))
      case PromoBenefit.FreeDelivery        => ("FreeDelivery", None, None)
    val c   = p.constraints
    val row = PromoRow(
      id = p.id,
      code = p.code,
      isActive = p.isActive,
      benefitKind = kind,
      benefitPercent = percent,
      benefitAmount = amount.map(_.amount),
      benefitCurrency = amount.map(_.currency),
      validFrom = c.validFrom,
      validUntil = c.validUntil,
      maxUses = c.maxUses,
      currentUses = c.currentUses,
      minimumOrderNet = c.minimumOrderNet,
      allowedCategories = sortedStrings(c.allowedCategories.map(_.value)),
      allowedSegments = sortedStrings(c.allowedSegments.map(_.toString)),
      allowedCustomerIds = sortedStrings(c.allowedCustomerIds.map(_.value)),
      createdAt = p.createdAt
    )
    db.tx { s =>
      for
        _ <- s.execute(deleteByIdOrCodeCmd)((p.id, normalizeCode(p.code.value)))
        _ <- s.execute(insertCmd)(row)
      yield ()
    }

  override def delete(id: DiscountCodeId): IO[Unit] =
    db.tx(_.execute(deleteByIdCmd)(id)).void

  /** Atomic, race-free redemption counter (no read-modify-write in the application). */
  override def incrementUsage(codeId: DiscountCodeId): IO[Unit] =
    db.tx(_.execute(incrementUsageCmd)(codeId)).void

private[pricing] final class PostgresCostSheetRepository(db: Database) extends CostSheetRepository:

  private val findActiveQuery =
    sql"SELECT doc FROM pricing.cost_sheets WHERE currency = $text".query(costSheetCodec)

  private val listAllQuery =
    sql"SELECT doc FROM pricing.cost_sheets ORDER BY currency".query(costSheetCodec)

  private val saveCmd =
    sql"""INSERT INTO pricing.cost_sheets (currency, doc) VALUES ($text, $costSheetCodec)
          ON CONFLICT (currency) DO UPDATE SET doc = EXCLUDED.doc, updated_at = now()""".command

  override def findActive(currency: Currency): IO[Option[ProductionCostSheet]] =
    db.run(_.option(findActiveQuery)(currency.toString))

  override def listAll: IO[List[ProductionCostSheet]] =
    db.run(_.execute(listAllQuery))

  override def save(s: ProductionCostSheet): IO[Unit] =
    db.tx(_.execute(saveCmd)((s.currency.toString, s))).void

/** PostgreSQL-backed pricing repositories. */
private[pricing] final case class PricingRepositories(
    pricelists: PostgresPricelistRepository,
    agreements: PostgresCustomerAgreementRepository,
    promoCodes: PostgresPromoCodeRepository,
    costSheets: PostgresCostSheetRepository
)

object PricingDb:
  val migrations: MigrationSet =
    MigrationSet.fromEmbedded("pricing", EmbeddedMigrations.scripts, "V1__pricing.sql")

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
  def service(db: Database, eventBus: EventBus, capacity: => IO[DynamicPricingContext]): IO[PricingService] =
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
      ShopCapacityPort.fetching(capacity),
      eventBus
    )

  /** Seeds pricing master data when no pricelist exists yet. Returns `true` when seeded. */
  def seedIfEmpty(
      db: Database,
      pricelists: List[Pricelist],
      agreements: List[CustomerPriceAgreement],
      promoCodes: List[PromoCode],
      costSheets: List[ProductionCostSheet]
  ): IO[Boolean] =
    val r = repositories(db)
    r.pricelists.listAll.flatMap { existing =>
      if existing.nonEmpty then IO.pure(false)
      else
        for
          _ <- pricelists.traverse_(r.pricelists.save)
          _ <- agreements.traverse_(r.agreements.save)
          _ <- promoCodes.traverse_(r.promoCodes.save)
          _ <- costSheets.traverse_(r.costSheets.save)
        yield true
    }
