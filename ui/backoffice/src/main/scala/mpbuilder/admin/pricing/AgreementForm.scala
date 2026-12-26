package mpbuilder.admin.pricing

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import com.raquo.laminar.api.L.Signal
import mpbuilder.admin.state.BackofficeState
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.state.Ref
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

  val mode: Ref[Mode] = Ref.make(Mode.Fields)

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

  val discounts: Map[Section, Ref[Vector[DiscountRow]]] =
    Section.values.map(s => s -> Ref.make(Vector.empty[DiscountRow])).toMap
  val rates: Ref[Vector[RateRow]]                  = Ref.make(Vector.empty)
  val volumeCurves: Ref[Option[List[VolumeCurve]]] = Ref.make(None)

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
  )(id => IO(customer.edit(id)))

  // ── Loading ────────────────────────────────────────────────────────────────

  /** Shows `a` as fields. */
  def load(a: CustomerPriceAgreement): IO[Unit] = fill(a) *> json.load("") *> mode.set(Mode.Fields)

  /** Shows `a` as JSON. */
  def loadJson(a: CustomerPriceAgreement): IO[Unit] =
    fill(a) *> json.load(AgreementJson.encode(a)) *> mode.set(Mode.Json)

  private def fill(a: CustomerPriceAgreement): IO[Unit] =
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
      fixed <- a.fixedMaterialRates.toVector.sortBy(_._1.value).traverse((id, rate) => newRate(id.value, rate))
      _     <- rates.set(fixed)
      _     <- volumeCurves.set(a.customVolumeCurves)
    yield ()

  private def fillDiscounts(s: Section, items: Map[String, Percentage]): IO[Unit] =
    items.toVector
      .sortBy(_._1)
      .traverse((id, p) => newDiscount(s, Some(id), plain(p.value)))
      .flatMap(discounts(s).set)

  // ── Rows ───────────────────────────────────────────────────────────────────

  private var lastKey = 0

  private def newKey: IO[Int] = IO {
    lastKey += 1
    lastKey
  }

  private def newDiscount(s: Section, item: Option[String], percent: String): IO[DiscountRow] = newKey.map { key =>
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
  ): IO[RateRow] = newKey.map { key =>
    val id = s"$prefix-rate-$key"
    RateRow(
      key,
      FormField(id, item, Rule.chosen[String]),
      FormField(s"$id-kind", kind, Rule.any[RateKind]),
      FormField.text(s"$id-amount", DomainRules.money, amount),
      special
    )
  }

  private def newRate(item: String, rate: RateModel): IO[RateRow] =
    RateKind.simple(rate) match
      case Some((kind, amount)) => newRate(Some(item), kind, plain(amount.value), None)
      case None                 => newRate(Some(item), RateKind.PerSheet, "", Some(rate))

  def addDiscount(s: Section): IO[Unit] = newDiscount(s, None, "").flatMap(row => discounts(s).update(_ :+ row))
  def removeDiscount(s: Section, key: Int): IO[Unit] = discounts(s).update(_.filterNot(_.key == key))

  def addRate: IO[Unit]              = newRate(None, RateKind.PerSheet, "", None).flatMap(row => rates.update(_ :+ row))
  def removeRate(key: Int): IO[Unit] = rates.update(_.filterNot(_.key == key))

  // ── Submit ─────────────────────────────────────────────────────────────────

  /** The agreement the user entered; marks every field that is not accepted. */
  def agreement: EitherT[IO, FormInvalid, CustomerPriceAgreement] =
    EitherT.liftF(mode.get).flatMap {
      case Mode.Fields => fromFields
      case Mode.Json   => json.valid
    }

  private def fromFields: EitherT[IO, FormInvalid, CustomerPriceAgreement] =
    for
      byCategory <- EitherT.liftF(discounts(Section.Category).get)
      byMaterial <- EitherT.liftF(discounts(Section.Material).get)
      byFinish   <- EitherT.liftF(discounts(Section.Finish).get)
      fixed      <- EitherT.liftF(rates.get)
      rows     = (byCategory ++ byMaterial ++ byFinish).flatMap(_.fields) ++ fixed.flatMap(_.fields)
      sections = Vector(byCategory, byMaterial, byFinish).map(_.map(_.item)) :+ fixed.map(_.item)
      _        <- EitherT.liftF(rows.traverse_(_.reveal))
      repeated <- EitherT.liftF(sections.flatTraverse(markRepeated))
      kind     <- targetKind.valid
      target   <- kind match
        case TargetKind.Tier     => tier.valid.map(AgreementTarget.TierDefault(_): AgreementTarget)
        case TargetKind.Customer => customer.valid.map(AgreementTarget.SpecificCustomer(_): AgreementTarget)
      cur        <- currency.valid
      global     <- globalDiscount.valid
      minimum    <- minimumOrder.valid
      categories <- byCategory.traverse(_.valid)
      materials  <- byMaterial.traverse(_.valid)
      finishes   <- byFinish.traverse(_.valid)
      fixedRates <- fixed.traverse(_.valid)
      curves     <- EitherT.liftF(volumeCurves.get)
      _          <- EitherT.fromEither[IO](repeated.headOption.map(f => FormInvalid(f.id)).toLeft(()))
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
  private def markRepeated(items: Vector[ItemField]): IO[Vector[ItemField]] =
    items.traverse(f => f.get.map(f -> _)).flatMap { chosen =>
      val again = chosen.zipWithIndex.collect {
        case ((f, Some(id)), i) if chosen.take(i).exists(_._2.contains(id)) => f
      }
      again.traverse_(_.fail(FieldIssue.App("adm-agr-repeated"))).as(again)
    }

  /** The field that says who the agreement is for. */
  private def targetField: IO[FormField[?, ?]] =
    mode.get.flatMap {
      case Mode.Json   => IO.pure(json)
      case Mode.Fields =>
        targetKind.get.map {
          case TargetKind.Tier     => tier
          case TargetKind.Customer => customer
        }
    }

  /** Saves the agreement in place of `original`; `None` creates one. */
  def submit(original: Option[CustomerPriceAgreement])(onSaved: IO[Unit]): IO[Unit] =
    val command =
      for
        agr       <- agreement
        existing  <- EitherT.liftF(state.agreements.get)
        customers <- EitherT.liftF(state.customers.get)
        field     <- EitherT.liftF(targetField)
        key     = keyOf(agr)
        unknown = agr.target match
          case AgreementTarget.SpecificCustomer(id) => !customers.exists(_.id == id)
          case AgreementTarget.TierDefault(_)       => false
        _ <-
          if !original.map(keyOf).contains(key) && existing.exists(keyOf(_) == key) then
            field.reject[Unit](FieldIssue.App("adm-agr-exists"))
          else if unknown then field.reject[Unit](FieldIssue.App("adm-agr-unknown-customer"))
          else EitherT.pure[IO, FormInvalid](())
      yield agr
    mode.get.flatMap(m =>
      form(m).submit(command)(agr =>
        state.replaceAgreement(original.map(o => (o.target, o.currency)), agr).flatMap(onSaved.whenA(_))
      )
    )
  end submit

  /** Goes on in the other mode with what is entered; stays when that is not valid. */
  def switchTo(target: Mode): IO[Unit] =
    mode.get.flatMap { current =>
      form(current)
        .submit(agreement)(agr =>
          target match
            case Mode.Fields => load(agr)
            case Mode.Json   => loadJson(agr)
        )
        .whenA(current != target)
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
    def fields: Vector[FormField[?, ?]]                       = Vector(item, percent)
    def valid: EitherT[IO, FormInvalid, (String, Percentage)] = (item.valid, percent.valid).tupled

  final case class RateRow(
      key: Int,
      item: ItemField,
      kind: FormField[RateKind, RateKind],
      amount: FormField[String, Money],
      /** A rate the fields cannot express, kept as it is. */
      special: Option[RateModel]
  ):
    def fields: Vector[FormField[?, ?]] = if special.isDefined then Vector(item) else Vector(item, kind, amount)

    def valid: EitherT[IO, FormInvalid, (String, RateModel)] = special match
      case Some(rate) => item.valid.map(_ -> rate)
      case None       => (item.valid, kind.valid, amount.valid).mapN((id, k, m) => id -> k.build(m))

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
