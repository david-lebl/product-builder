package mpbuilder.admin.pricing

import zio.*
import com.raquo.laminar.api.L.Signal
import mpbuilder.admin.state.BackofficeState
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.form.DomainRules

/** The fields of the B2B agreement editor and their submit.
  *
  * An agreement is edited as fields or as JSON; both lead to the same `CustomerPriceAgreement`. What the fields cannot
  * express (custom volume curves, tiered and table rates) is kept as it is and can be changed in JSON.
  *
  * @param prefix
  *   start of the field ids; one per editor
  * @param suggested
  *   whom an agreement is for when its customer is not chosen yet
  */
final class AgreementForm(
    state: BackofficeState,
    prefix: String,
    suggested: Signal[Option[CustomerId]] = Signal.fromValue(None)
):
  import AgreementForm.*

  val mode: VarRef[Mode] = VarRef(Mode.Fields)

  /** [[mode]] for its choice, which goes through [[switchTo]] and may be refused. */
  val modePort: FieldPort[Mode] = FieldPort.of(s"$prefix-mode", mode.signal)(switchTo)

  val targetKind = FormField(s"$prefix-target", TargetKind.Tier, Rule.any[TargetKind])
  val tier       =
    FormField(s"$prefix-tier", CustomerTier.Gold, Rule.any[CustomerTier], targetKind.raw.map(_ == TargetKind.Tier))
  val customer = FormField.dynamic[Option[CustomerId], CustomerId](
    s"$prefix-customer",
    None,
    suggested.map(id => raw => Rule.chosen(raw.orElse(id))),
    targetKind.raw.map(_ == TargetKind.Customer)
  )
  val currency       = FormField(s"$prefix-currency", Currency.CZK, Rule.any[Currency])
  val globalDiscount = FormField.text(s"$prefix-global", Rule.optional(percentRule))
  val minimumOrder   = FormField.text(s"$prefix-minimum", Rule.optional(DomainRules.money))

  val discounts: Map[Section, VarRef[Vector[DiscountRow]]] =
    Section.values.map(s => s -> VarRef(Vector.empty[DiscountRow])).toMap
  val rates: VarRef[Vector[RateRow]]                  = VarRef(Vector.empty)
  val volumeCurves: VarRef[Option[List[VolumeCurve]]] = VarRef(None)

  val json = FormField.text(s"$prefix-json", jsonRule)

  private val fieldsForm = Form(targetKind, tier, customer, currency, globalDiscount, minimumOrder)
  private val jsonForm   = Form(json)

  def form(m: Mode): Form = m match
    case Mode.Fields => fieldsForm
    case Mode.Json   => jsonForm

  /** [[customer]] for its select, which shows the suggested customer as chosen. */
  val customerPort: FieldPort[Option[CustomerId]] = FieldPort.of(
    customer.id,
    customer.raw.combineLatest(suggested).map(_.orElse(_)),
    customer.issue,
    () => customer.blur()
  )(id => ZIO.succeed(customer.edit(id)))

  // ── Loading ────────────────────────────────────────────────────────────────

  /** Shows `a` as fields. */
  def load(a: CustomerPriceAgreement): UIO[Unit] = fill(a) *> json.load("") *> mode.set(Mode.Fields)

  /** Shows `a` as JSON. */
  def loadJson(a: CustomerPriceAgreement): UIO[Unit] =
    fill(a) *> json.load(AgreementJson.encode(a)) *> mode.set(Mode.Json)

  private def fill(a: CustomerPriceAgreement): UIO[Unit] =
    val target = a.target match
      case AgreementTarget.TierDefault(t) =>
        targetKind.load(TargetKind.Tier) *> tier.load(t) *> customer.load(None)
      case AgreementTarget.SpecificCustomer(id) =>
        targetKind.load(TargetKind.Customer) *> customer.load(Some(id))
    for
      _     <- fieldsForm.reset
      _     <- jsonForm.reset
      _     <- target
      _     <- currency.load(a.currency)
      _     <- globalDiscount.load(a.globalDiscount.fold("")(p => plain(p.value)))
      _     <- minimumOrder.load(a.minimumOrderOverride.fold("")(m => plain(m.value)))
      _     <- fillDiscounts(Section.Category, a.categoryDiscounts.map((k, p) => k.value -> p))
      _     <- fillDiscounts(Section.Material, a.materialDiscounts.map((k, p) => k.value -> p))
      _     <- fillDiscounts(Section.Finish, a.finishDiscounts.map((k, p) => k.value -> p))
      fixed <- ZIO.foreach(a.fixedMaterialRates.toVector.sortBy(_._1.value))((id, rate) => newRate(id.value, rate))
      _     <- rates.set(fixed)
      _     <- volumeCurves.set(a.customVolumeCurves)
    yield ()

  private def fillDiscounts(s: Section, items: Map[String, Percentage]): UIO[Unit] =
    ZIO
      .foreach(items.toVector.sortBy(_._1))((id, p) => newDiscount(s, Some(id), plain(p.value)))
      .flatMap(discounts(s).set)

  // ── Rows ───────────────────────────────────────────────────────────────────

  private var lastKey = 0

  private def newKey: UIO[Int] = ZIO.succeed {
    lastKey += 1
    lastKey
  }

  private def newDiscount(s: Section, item: Option[String], percent: String): UIO[DiscountRow] = newKey.map { key =>
    val id = s"$prefix-${s.toString.toLowerCase}-$key"
    DiscountRow(
      key,
      FormField(id, item, Rule.chosen[String]),
      FormField.text(s"$id-percent", percentRule, percent)
    )
  }

  private def newRate(
      item: Option[String],
      kind: RateKind,
      amount: String,
      special: Option[RateModel]
  ): UIO[RateRow] = newKey.map { key =>
    val id = s"$prefix-rate-$key"
    RateRow(
      key,
      FormField(id, item, Rule.chosen[String]),
      FormField(s"$id-kind", kind, Rule.any[RateKind]),
      FormField.text(s"$id-amount", DomainRules.money, amount),
      special
    )
  }

  private def newRate(item: String, rate: RateModel): UIO[RateRow] =
    RateKind.simple(rate) match
      case Some((kind, amount)) => newRate(Some(item), kind, plain(amount.value), None)
      case None                 => newRate(Some(item), RateKind.PerSheet, "", Some(rate))

  def addDiscount(s: Section): UIO[Unit] = newDiscount(s, None, "").flatMap(row => discounts(s).update(_ :+ row))
  def removeDiscount(s: Section, key: Int): UIO[Unit] = discounts(s).update(_.filterNot(_.key == key))

  def addRate: UIO[Unit] = newRate(None, RateKind.PerSheet, "", None).flatMap(row => rates.update(_ :+ row))
  def removeRate(key: Int): UIO[Unit] = rates.update(_.filterNot(_.key == key))

  // ── Submit ─────────────────────────────────────────────────────────────────

  /** The agreement the user entered; marks every field that is not accepted. */
  def agreement: IO[FormInvalid, CustomerPriceAgreement] =
    mode.get.flatMap {
      case Mode.Fields => fromFields
      case Mode.Json   => json.valid
    }

  private def fromFields: IO[FormInvalid, CustomerPriceAgreement] =
    for
      byCategory <- discounts(Section.Category).get
      byMaterial <- discounts(Section.Material).get
      byFinish   <- discounts(Section.Finish).get
      fixed      <- rates.get
      rows     = (byCategory ++ byMaterial ++ byFinish).flatMap(_.fields) ++ fixed.flatMap(_.fields)
      sections = Vector(byCategory, byMaterial, byFinish).map(_.map(_.item)) :+ fixed.map(_.item)
      _        <- ZIO.foreachDiscard(rows)(_.reveal)
      repeated <- ZIO.foreach(sections)(markRepeated).map(_.flatten)
      kind     <- targetKind.valid
      target   <- kind match
        case TargetKind.Tier     => tier.valid.map(AgreementTarget.TierDefault(_): AgreementTarget)
        case TargetKind.Customer => customer.valid.map(AgreementTarget.SpecificCustomer(_): AgreementTarget)
      cur        <- currency.valid
      global     <- globalDiscount.valid
      minimum    <- minimumOrder.valid
      categories <- ZIO.foreach(byCategory)(_.valid)
      materials  <- ZIO.foreach(byMaterial)(_.valid)
      finishes   <- ZIO.foreach(byFinish)(_.valid)
      fixedRates <- ZIO.foreach(fixed)(_.valid)
      curves     <- volumeCurves.get
      _          <- ZIO.fromEither(repeated.headOption.map(f => FormInvalid(f.id)).toLeft(()))
    yield CustomerPriceAgreement(
      target = target,
      currency = cur,
      globalDiscount = global.filter(_.value > 0),
      categoryDiscounts = categories.map((id, p) => CategoryId.unsafe(id) -> p).toMap,
      materialDiscounts = materials.map((id, p) => MaterialId.unsafe(id) -> p).toMap,
      fixedMaterialRates = fixedRates.map((id, r) => MaterialId.unsafe(id) -> r).toMap,
      finishDiscounts = finishes.map((id, p) => FinishId.unsafe(id) -> p).toMap,
      customVolumeCurves = curves,
      minimumOrderOverride = minimum.filter(_.value > 0)
    )

  /** Marks the fields whose item an earlier row has already, and returns them. */
  private def markRepeated(items: Vector[ItemField]): UIO[Vector[ItemField]] =
    ZIO.foreach(items)(f => f.get.map(f -> _)).flatMap { chosen =>
      val again = chosen.zipWithIndex.collect {
        case ((f, Some(id)), i) if chosen.take(i).exists(_._2.contains(id)) => f
      }
      ZIO.foreachDiscard(again)(_.fail(FieldIssue.App("adm-agr-repeated"))).as(again)
    }

  /** The field that says who the agreement is for. */
  private def targetField: UIO[FormField[?, ?]] =
    mode.get.flatMap {
      case Mode.Json   => ZIO.succeed(json)
      case Mode.Fields =>
        targetKind.get.map {
          case TargetKind.Tier     => tier
          case TargetKind.Customer => customer
        }
    }

  /** Saves the agreement in place of `original`; `None` creates one. */
  def submit(original: Option[CustomerPriceAgreement])(onSaved: UIO[Unit]): UIO[Unit] =
    val command =
      for
        agr       <- agreement
        existing  <- state.agreements.get
        customers <- state.customers.get
        field     <- targetField
        key     = keyOf(agr)
        unknown = agr.target match
          case AgreementTarget.SpecificCustomer(id) => !customers.exists(_.id == id)
          case AgreementTarget.TierDefault(_)       => false
        _ <-
          if !original.map(keyOf).contains(key) && existing.exists(keyOf(_) == key) then
            field.reject[Unit](FieldIssue.App("adm-agr-exists"))
          else if unknown then field.reject[Unit](FieldIssue.App("adm-agr-unknown-customer"))
          else ZIO.unit
      yield agr
    mode.get.flatMap(m =>
      form(m).submit(command)(agr =>
        state.replaceAgreement(original.map(o => (o.target, o.currency)), agr).flatMap(ZIO.when(_)(onSaved).unit)
      )
    )
  end submit

  /** Goes on in the other mode with what is entered; stays when that is not valid. */
  def switchTo(target: Mode): UIO[Unit] =
    mode.get.flatMap { current =>
      ZIO
        .when(current != target)(
          form(current).submit(agreement)(agr =>
            target match
              case Mode.Fields => load(agr)
              case Mode.Json   => loadJson(agr)
          )
        )
        .unit
    }
end AgreementForm

object AgreementForm:

  enum Mode derives CanEqual:
    case Fields, Json

  enum TargetKind derives CanEqual:
    case Tier, Customer

  enum Section derives CanEqual:
    case Category, Material, Finish

  /** Rate models with a single amount. The others can be edited in JSON only. */
  enum RateKind(val key: String, val build: Money => RateModel) derives CanEqual:
    case PerUnit           extends RateKind("adm-agr-rate-unit", RateModel.PerUnit(_))
    case PerSheet          extends RateKind("adm-agr-rate-sheet", RateModel.PerSheet(_))
    case PerSqMeter        extends RateKind("adm-agr-rate-sqm", RateModel.PerSqMeter(_))
    case PerLinearMeter    extends RateKind("adm-agr-rate-linear", RateModel.PerLinearMeter(_))
    case PerPerimeterMeter extends RateKind("adm-agr-rate-perimeter", RateModel.PerPerimeterMeter(_))
    case FlatFee           extends RateKind("adm-agr-rate-flat", RateModel.FlatFee(_))

  object RateKind:
    def simple(rate: RateModel): Option[(RateKind, Money)] = rate match
      case RateModel.PerUnit(r)           => Some(PerUnit -> r)
      case RateModel.PerSheet(r)          => Some(PerSheet -> r)
      case RateModel.PerSqMeter(r, None)  => Some(PerSqMeter -> r)
      case RateModel.PerLinearMeter(r)    => Some(PerLinearMeter -> r)
      case RateModel.PerPerimeterMeter(r) => Some(PerPerimeterMeter -> r)
      case RateModel.FlatFee(a)           => Some(FlatFee -> a)
      case _                              => None

  /** The id of a category, material or finish. */
  type ItemField = FormField[Option[String], String]

  /** `key` stays when rows before it are removed. */
  final case class DiscountRow(key: Int, item: ItemField, percent: FormField[String, Percentage]):
    def fields: Vector[FormField[?, ?]]              = Vector(item, percent)
    def valid: IO[FormInvalid, (String, Percentage)] = item.valid.zip(percent.valid)

  final case class RateRow(
      key: Int,
      item: ItemField,
      kind: FormField[RateKind, RateKind],
      amount: FormField[String, Money],
      /** A rate the fields cannot express, kept as it is. */
      special: Option[RateModel]
  ):
    def fields: Vector[FormField[?, ?]] = if special.isDefined then Vector(item) else Vector(item, kind, amount)

    def valid: IO[FormInvalid, (String, RateModel)] = special match
      case Some(rate) => item.valid.map(_ -> rate)
      case None       => for id <- item.valid; k <- kind.valid; m <- amount.valid yield id -> k.build(m)

  /** An agreement without rules. */
  val blank: CustomerPriceAgreement =
    CustomerPriceAgreement(AgreementTarget.TierDefault(CustomerTier.Gold), Currency.CZK)

  private val percentRule: Rule[String, Percentage] =
    Rule.decimal(min = Some(0), max = Some(100)).to(n => Right(Percentage.unsafe(n)))

  // The parser's own text: it says where in the JSON the problem is
  private val jsonRule: Rule[String, CustomerPriceAgreement] = Rule.required.to(raw =>
    AgreementJson.decode(raw).left.map(error => FieldIssue.App("adm-agr-json-invalid", Map("error" -> error)))
  )

  private def plain(v: BigDecimal): String = v.bigDecimal.stripTrailingZeros.toPlainString

  /** Stable identity of an agreement (target + currency), used as row key and to detect re-targeting. */
  def keyOf(a: CustomerPriceAgreement): String =
    val target = a.target match
      case AgreementTarget.SpecificCustomer(id) => s"cust:${id.value}"
      case AgreementTarget.TierDefault(tier)    => s"tier:$tier"
    s"$target:${a.currency}"
