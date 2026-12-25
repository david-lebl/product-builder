package mpbuilder.admin.pricing

import kyo.*
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.BackofficeState
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.shared.form.DomainRules

/** The fields of the B2B agreement editor and their submit.
  *
  * An agreement is edited as fields or as JSON; both lead to the same `CustomerPriceAgreement`. What the fields cannot
  * express (custom volume curves, tiered and table rates) is kept as it is and can be changed in JSON.
  */
final class AgreementForm private (
    state: BackofficeState,
    prefix: String,
    val mode: SignalRef[AgreementForm.Mode],
    val targetKind: FormField[AgreementForm.TargetKind, AgreementForm.TargetKind],
    val tier: FormField[CustomerTier, CustomerTier],
    val customer: FormField[Option[CustomerId], CustomerId],
    /** The customer while none is chosen. */
    suggested: Signal[Option[CustomerId]],
    val currency: FormField[Currency, Currency],
    val globalDiscount: FormField[String, Option[Percentage]],
    val minimumOrder: FormField[String, Option[Money]],
    val discounts: Map[AgreementForm.Section, SignalRef[Vector[AgreementForm.DiscountRow]]],
    val rates: SignalRef[Vector[AgreementForm.RateRow]],
    val volumeCurves: SignalRef[Option[List[VolumeCurve]]],
    val json: FormField[String, CustomerPriceAgreement],
    fieldsForm: Form,
    jsonForm: Form,
    keys: AtomicInt
):
  import AgreementForm.*

  def form(m: Mode): Form = m match
    case Mode.Fields => fieldsForm
    case Mode.Json   => jsonForm

  /** [[customer]] for its select, which shows the suggested customer as chosen. */
  val customerPort: FieldPort[Option[CustomerId]] = FieldPort.of(
    customer.id,
    customer.raw.combineLatest(suggested).map(_.orElse(_)),
    customer.edit,
    customer.issue,
    customer.blur
  )

  // ── Loading ────────────────────────────────────────────────────────────────

  /** Shows `a` as fields. */
  def load(a: CustomerPriceAgreement): Unit < Sync =
    fill(a).andThen(json.load("")).andThen(mode.set(Mode.Fields))

  /** Shows `a` as JSON. */
  def loadJson(a: CustomerPriceAgreement): Unit < Sync =
    fill(a).andThen(json.load(AgreementJson.encode(a))).andThen(mode.set(Mode.Json))

  private def fill(a: CustomerPriceAgreement): Unit < Sync =
    val target = a.target match
      case AgreementTarget.TierDefault(t) =>
        targetKind.load(TargetKind.Tier).andThen(tier.load(t)).andThen(customer.load(None))
      case AgreementTarget.SpecificCustomer(id) =>
        targetKind.load(TargetKind.Customer).andThen(customer.load(Some(id)))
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
      fixed <- Kyo.foreach(a.fixedMaterialRates.toSeq.sortBy(_._1.value))((id, rate) => newRate(id.value, rate))
      _     <- rates.set(fixed.toVector)
      _     <- volumeCurves.set(a.customVolumeCurves)
    yield ()

  private def fillDiscounts(s: Section, items: Map[String, Percentage]): Unit < Sync =
    Kyo
      .foreach(items.toSeq.sortBy(_._1))((id, p) => newDiscount(s, Some(id), plain(p.value)))
      .map(rows => discounts(s).set(rows.toVector))

  // ── Rows ───────────────────────────────────────────────────────────────────

  private def newDiscount(s: Section, item: Option[String], percent: String): DiscountRow < Sync =
    for
      key <- keys.incrementAndGet
      id = s"$prefix-${s.toString.toLowerCase}-$key"
      i <- FormField.init(id, item, Rule.chosen[String])
      p <- FormField.text(s"$id-percent", percentRule, percent)
    yield DiscountRow(key, i, p)

  private def newRate(item: Option[String], kind: RateKind, amount: String, special: Option[RateModel]): RateRow <
    Sync =
    for
      key <- keys.incrementAndGet
      id = s"$prefix-rate-$key"
      i <- FormField.init(id, item, Rule.chosen[String])
      k <- FormField.init(s"$id-kind", kind, Rule.any[RateKind])
      a <- FormField.text(s"$id-amount", DomainRules.money, amount)
    yield RateRow(key, i, k, a, special)

  private def newRate(item: String, rate: RateModel): RateRow < Sync =
    RateKind.simple(rate) match
      case Some((kind, amount)) => newRate(Some(item), kind, plain(amount.value), None)
      case None                 => newRate(Some(item), RateKind.PerSheet, "", Some(rate))

  def addDiscount(s: Section): Unit < Async =
    newDiscount(s, None, "").map(row => discounts(s).updateAndGet(_ :+ row).unit)
  def removeDiscount(s: Section, key: Int): Unit < Async = discounts(s).updateAndGet(_.filterNot(_.key == key)).unit

  def addRate: Unit < Async = newRate(None, RateKind.PerSheet, "", None).map(row => rates.updateAndGet(_ :+ row).unit)
  def removeRate(key: Int): Unit < Async = rates.updateAndGet(_.filterNot(_.key == key)).unit

  // ── Submit ─────────────────────────────────────────────────────────────────

  /** The agreement the user entered; marks every field that is not accepted. */
  def agreement: CustomerPriceAgreement < (Async & Abort[FormInvalid]) =
    mode.get.map {
      case Mode.Fields => fromFields
      case Mode.Json   => json.valid
    }

  private def fromFields: CustomerPriceAgreement < (Async & Abort[FormInvalid]) =
    for
      byCategory <- discounts(Section.Category).get
      byMaterial <- discounts(Section.Material).get
      byFinish   <- discounts(Section.Finish).get
      fixed      <- rates.get
      _          <- Kyo.foreachDiscard((byCategory ++ byMaterial ++ byFinish).flatMap(_.fields))(_.reveal)
      _          <- Kyo.foreachDiscard(fixed.flatMap(_.fields))(_.reveal)
      repeated   <- Kyo.foreach(Seq(byCategory, byMaterial, byFinish).map(_.map(_.item)) :+ fixed.map(_.item))(
        markRepeated
      )
      kind   <- targetKind.valid
      target <- kind match
        case TargetKind.Tier     => tier.valid.map(AgreementTarget.TierDefault(_))
        case TargetKind.Customer => customer.valid.map(AgreementTarget.SpecificCustomer(_))
      cur        <- currency.valid
      global     <- globalDiscount.valid
      minimum    <- minimumOrder.valid
      categories <- Kyo.foreach(byCategory)(_.valid)
      materials  <- Kyo.foreach(byMaterial)(_.valid)
      finishes   <- Kyo.foreach(byFinish)(_.valid)
      fixedRates <- Kyo.foreach(fixed)(_.valid)
      curves     <- volumeCurves.get
      _ <- repeated.flatten.headOption.fold(Kyo.unit: Unit < Abort[FormInvalid])(f => Abort.fail(FormInvalid(f.id)))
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
  private def markRepeated(items: Seq[ItemField]): Seq[ItemField] < Sync =
    Kyo.foreach(items)(f => f.raw.get.map(f -> _)).map { chosen =>
      val again = chosen.zipWithIndex.collect {
        case ((f, Some(id)), i) if chosen.take(i).exists(_._2.contains(id)) => f
      }
      Kyo.foreachDiscard(again)(_.fail(FieldIssue.App("adm-agr-repeated"))).andThen(again)
    }

  /** The field that says who the agreement is for. */
  private def targetField: FormField[?, ?] < Sync =
    mode.get.map {
      case Mode.Json   => json
      case Mode.Fields =>
        targetKind.raw.get.map {
          case TargetKind.Tier     => tier
          case TargetKind.Customer => customer
        }
    }

  /** Saves the agreement in place of `original`; `None` creates one. */
  def submit(original: Option[CustomerPriceAgreement])(onSaved: => Unit < Async): Unit < Async =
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
            field.reject(FieldIssue.App("adm-agr-exists"))
          else if unknown then field.reject(FieldIssue.App("adm-agr-unknown-customer"))
          else Kyo.unit: Unit < (Sync & Abort[FormInvalid])
      yield agr
    mode.get.map(m =>
      form(m).submit(command)(agr =>
        state
          .replaceAgreement(original.map(o => (o.target, o.currency)), agr)
          .map(saved => if saved then onSaved else Kyo.unit: Unit < Async)
      )
    )
  end submit

  /** Goes on in the other mode with what is entered; stays when that is not valid. */
  def switchTo(target: Mode): Unit < Async =
    mode.get.map { current =>
      if current == target then Kyo.unit
      else
        form(current).submit(agreement)(agr =>
          target match
            case Mode.Fields => load(agr)
            case Mode.Json   => loadJson(agr)
        )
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
    def fields: Seq[FormField[?, ?]]                              = Seq(item, percent)
    def valid: (String, Percentage) < (Sync & Abort[FormInvalid]) = item.valid.map(i => percent.valid.map(i -> _))
  object DiscountRow:
    given CanEqual[DiscountRow, DiscountRow] = CanEqual.derived

  final case class RateRow(
      key: Int,
      item: ItemField,
      kind: FormField[RateKind, RateKind],
      amount: FormField[String, Money],
      /** A rate the fields cannot express, kept as it is. */
      special: Option[RateModel]
  ):
    def fields: Seq[FormField[?, ?]] = if special.isDefined then Seq(item) else Seq(item, kind, amount)

    def valid: (String, RateModel) < (Sync & Abort[FormInvalid]) =
      item.valid.map { id =>
        special match
          case Some(rate) => (id, rate)
          case None       => kind.valid.map(k => amount.valid.map(m => (id, k.build(m))))
      }
  object RateRow:
    given CanEqual[RateRow, RateRow] = CanEqual.derived

  /** An agreement without rules. */
  val blank: CustomerPriceAgreement =
    CustomerPriceAgreement(AgreementTarget.TierDefault(CustomerTier.Gold), Currency.CZK)

  private val percentRule: Rule[String, Percentage] =
    Rule.decimal(min = Some(0), max = Some(100)).to(n => Result.succeed(Percentage.unsafe(n)))

  private val jsonRule: Rule[String, CustomerPriceAgreement] = Rule.required.to(raw =>
    AgreementJson
      .decode(raw)
      .fold(
        // The parser's own text: it says where in the JSON the problem is
        error => Result.fail(FieldIssue.App("adm-agr-json-invalid", Map("error" -> error))),
        Result.succeed(_)
      )
  )

  /** @param prefix
    *   start of the field ids; one per editor
    * @param suggested
    *   whom an agreement is for when its customer is not chosen yet
    */
  def init(
      state: BackofficeState,
      prefix: String,
      suggested: Signal[Option[CustomerId]] = Signal.initConst(None)
  ): AgreementForm < Sync =
    for
      mode <- Signal.initRef[Mode](Mode.Fields)
      kind <- FormField.init(s"$prefix-target", TargetKind.Tier, Rule.any[TargetKind])
      tier <- FormField.init(
        s"$prefix-tier",
        CustomerTier.Gold,
        Rule.any[CustomerTier],
        kind.raw.map(_ == TargetKind.Tier)
      )
      customer <- FormField.dynamic[Option[CustomerId], CustomerId](
        s"$prefix-customer",
        None,
        suggested.map(id => raw => Rule.chosen(raw.orElse(id))),
        kind.raw.map(_ == TargetKind.Customer)
      )
      currency <- FormField.init(s"$prefix-currency", Currency.CZK, Rule.any[Currency])
      global   <- FormField.text(s"$prefix-global", Rule.optional(percentRule))
      minimum  <- FormField.text(s"$prefix-minimum", Rule.optional(DomainRules.money))
      sections <- Kyo.foreach(Section.values.toSeq)(s => Signal.initRef(Vector.empty[DiscountRow]).map(s -> _))
      rates    <- Signal.initRef(Vector.empty[RateRow])
      curves   <- Signal.initRef(Option.empty[List[VolumeCurve]])
      json     <- FormField.text(s"$prefix-json", jsonRule)
      fieldsF  <- Form.init(state.loaders)(kind, tier, customer, currency, global, minimum)
      jsonF    <- Form.init(state.loaders)(json)
      keys     <- AtomicInt.init(0)
    yield AgreementForm(
      state,
      prefix,
      mode,
      kind,
      tier,
      customer,
      suggested,
      currency,
      global,
      minimum,
      sections.toMap,
      rates,
      curves,
      json,
      fieldsF,
      jsonF,
      keys
    )

  private def plain(v: BigDecimal): String = v.bigDecimal.stripTrailingZeros.toPlainString

  /** Stable identity of an agreement (target + currency), used as row key and to detect re-targeting. */
  def keyOf(a: CustomerPriceAgreement): String =
    val target = a.target match
      case AgreementTarget.SpecificCustomer(id) => s"cust:${id.value}"
      case AgreementTarget.TierDefault(tier)    => s"tier:$tier"
    s"$target:${a.currency}"
