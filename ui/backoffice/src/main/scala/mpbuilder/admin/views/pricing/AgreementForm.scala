package mpbuilder.admin.views.pricing

import com.raquo.laminar.api.L.{Signal, Val}
import mpbuilder.customers.CustomerView
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.form.{Field, FieldIssue, Rule}
import mpbuilder.ui.kit.form.FieldIssue.App
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.form.DomainRules
import zio.*

/** The fields of a `CustomerPriceAgreement`.
  *
  * What the form cannot edit (custom volume curves, tiered and lookup-table rates) is carried through untouched and is
  * editable in the JSON mode ([[AgreementJson]]).
  *
  * @param id
  *   prefix of the DOM ids
  */
private[admin] final class AgreementForm(id: String):
  import AgreementForm.*

  val targetKind: VarRef[TargetKind]                  = VarRef(TargetKind.Tier)
  val tier: VarRef[CustomerTier]                      = VarRef(CustomerTier.Gold)
  val customer: Field[Option[CustomerId], CustomerId] = Field(s"$id-customer", None, Rule.chosen[CustomerId])
  val currency: VarRef[Currency]                      = VarRef(Currency.CZK)

  val globalDiscount: Field[String, Option[Percentage]] =
    Field(s"$id-global-discount", "", DomainRules.percentage.optional.map(_.filter(_.value > 0)))

  val minimumOrder: Field[String, Option[Money]] =
    Field(s"$id-minimum-order", "", DomainRules.money.optional.map(_.filter(_.value > 0)))

  val curves: VarRef[Option[List[VolumeCurve]]] = VarRef(None)

  /** One "item → discount" line. */
  final class DiscountRow(val section: Section, val number: Int, itemId: Option[String], percentage: String):
    private val rowId = s"$id-${section.slug}-$number"

    val item: Field[Option[String], String] =
      Field.dynamic(s"$rowId-item", VarRef(itemId), unlistedBefore(discounts(section), number)(_.number, _.item))
    val percent: Field[String, Percentage] = Field(s"$rowId-percent", percentage, DomainRules.percentage)

    def result: Either[FieldIssue, (String, Percentage)] =
      for
        key   <- item.result
        value <- percent.result
      yield key -> value

  /** One "material → fixed rate" line; `advanced` is a rate model without a single amount, kept as it is. */
  final class RateRow(
      val number: Int,
      materialId: Option[String],
      rate: RateKind,
      price: String,
      val advanced: Option[RateModel]
  ):
    private val rowId = s"$id-rate-$number"

    val material: Field[Option[String], String] =
      Field.dynamic(s"$rowId-material", VarRef(materialId), unlistedBefore(rates, number)(_.number, _.material))
    val kindId: String               = s"$rowId-kind"
    val kind: VarRef[RateKind]       = VarRef(rate)
    val amount: Field[String, Money] = Field(s"$rowId-amount", price, DomainRules.money)
    def fields: List[Field[?, ?]]    = material :: (if advanced.isDefined then Nil else List(amount))

    def result: Either[FieldIssue, (MaterialId, RateModel)] =
      for
        key   <- material.result
        model <- advanced.fold(amount.result.map(kind.now().build))(Right(_))
      yield MaterialId.unsafe(key) -> model

  private val discountRows: Map[Section, VarRef[List[DiscountRow]]] =
    Section.values.map(_ -> VarRef(List.empty[DiscountRow])).toMap

  def discounts(section: Section): VarRef[List[DiscountRow]] = discountRows(section)

  val rates: VarRef[List[RateRow]] = VarRef(Nil)

  def addDiscount(section: Section): UIO[Unit] =
    val rows = discounts(section)
    rows.get.flatMap { existing =>
      val row = DiscountRow(section, next(existing.map(_.number)), None, "")
      rows.set(existing :+ row) *> row.item.focus
    }

  def removeDiscount(row: DiscountRow): UIO[Unit] = discounts(row.section).update(_.filterNot(_.number == row.number))

  def addRate: UIO[Unit] = rates.get.flatMap { existing =>
    val row = RateRow(next(existing.map(_.number)), None, RateKind.PerSheet, "", None)
    rates.set(existing :+ row) *> row.material.focus
  }

  def removeRate(row: RateRow): UIO[Unit] = rates.update(_.filterNot(_.number == row.number))

  /** The fields that currently apply, in page order. */
  def fields: Seq[Field[?, ?]] =
    Option.when(targetKind.now() == TargetKind.Customer)(customer).toSeq ++
      Seq(globalDiscount, minimumOrder) ++
      Section.values.flatMap(discounts(_).now().flatMap(row => List(row.item, row.percent))) ++
      rates.now().flatMap(_.fields)

  def result: Either[FieldIssue, CustomerPriceAgreement] =
    for
      target <- targetKind.now() match
        case TargetKind.Tier     => Right(AgreementTarget.TierDefault(tier.now()))
        case TargetKind.Customer => customer.result.map(AgreementTarget.SpecificCustomer(_))
      global     <- globalDiscount.result
      minimum    <- minimumOrder.result
      categories <- collect(discounts(Section.Category).now())(_.result)
      materials  <- collect(discounts(Section.Material).now())(_.result)
      finishes   <- collect(discounts(Section.Finish).now())(_.result)
      fixed      <- collect(rates.now())(_.result)
    yield CustomerPriceAgreement(
      target = target,
      currency = currency.now(),
      globalDiscount = global,
      categoryDiscounts = categories.map((key, value) => CategoryId.unsafe(key) -> value).toMap,
      materialDiscounts = materials.map((key, value) => MaterialId.unsafe(key) -> value).toMap,
      fixedMaterialRates = fixed.toMap,
      finishDiscounts = finishes.map((key, value) => FinishId.unsafe(key) -> value).toMap,
      customVolumeCurves = curves.now(),
      minimumOrderOverride = minimum
    )

  /** Starts over from `agreement`. */
  def load(agreement: CustomerPriceAgreement): UIO[Unit] =
    def rows(section: Section, values: List[(String, Percentage)]): UIO[Unit] =
      discounts(section).set(values.sortBy(_._1).zipWithIndex.map { case ((key, value), i) =>
        DiscountRow(section, i + 1, Some(key), plain(value.value))
      })
    val target = agreement.target match
      case AgreementTarget.TierDefault(of) => targetKind.set(TargetKind.Tier) *> tier.set(of) *> customer.reset(None)
      case AgreementTarget.SpecificCustomer(of) => targetKind.set(TargetKind.Customer) *> customer.reset(Some(of))
    target *>
      currency.set(agreement.currency) *>
      globalDiscount.reset(agreement.globalDiscount.fold("")(p => plain(p.value))) *>
      minimumOrder.reset(agreement.minimumOrderOverride.fold("")(m => plain(m.value))) *>
      rows(Section.Category, agreement.categoryDiscounts.toList.map((key, value) => key.value -> value)) *>
      rows(Section.Material, agreement.materialDiscounts.toList.map((key, value) => key.value -> value)) *>
      rows(Section.Finish, agreement.finishDiscounts.toList.map((key, value) => key.value -> value)) *>
      rates.set(agreement.fixedMaterialRates.toList.sortBy(_._1.value).zipWithIndex.map { case ((key, model), i) =>
        val (kind, amount, advanced) = RateKind.of(model)
        RateRow(i + 1, Some(key.value), kind, amount, advanced)
      }) *>
      curves.set(agreement.customVolumeCurves)

private[admin] object AgreementForm:

  enum TargetKind derives CanEqual:
    case Tier, Customer

  /** What an "item → discount" list is about. */
  enum Section(val slug: String) derives CanEqual:
    case Category extends Section("category")
    case Material extends Section("material")
    case Finish   extends Section("finish")

  /** The rate models that are one amount per something. */
  enum RateKind(val slug: String, val build: Money => RateModel) derives CanEqual:
    case PerUnit           extends RateKind("unit", RateModel.PerUnit(_))
    case PerSheet          extends RateKind("sheet", RateModel.PerSheet(_))
    case PerSqMeter        extends RateKind("sqm", RateModel.PerSqMeter(_))
    case PerLinearMeter    extends RateKind("linear", RateModel.PerLinearMeter(_))
    case PerPerimeterMeter extends RateKind("perimeter", RateModel.PerPerimeterMeter(_))
    case FlatFee           extends RateKind("flat", RateModel.FlatFee(_))

  object RateKind:
    /** The kind and amount of a model, or the model itself where one amount does not describe it. */
    def of(model: RateModel): (RateKind, String, Option[RateModel]) = model match
      case RateModel.PerUnit(rate)           => (PerUnit, plain(rate.value), None)
      case RateModel.PerSheet(rate)          => (PerSheet, plain(rate.value), None)
      case RateModel.PerSqMeter(rate, None)  => (PerSqMeter, plain(rate.value), None)
      case RateModel.PerLinearMeter(rate)    => (PerLinearMeter, plain(rate.value), None)
      case RateModel.PerPerimeterMeter(rate) => (PerPerimeterMeter, plain(rate.value), None)
      case RateModel.FlatFee(amount)         => (FlatFee, plain(amount.value), None)
      case other                             => (PerSheet, "", Some(other))

  /** Stable identity of an agreement: one per target and currency. */
  def keyOf(agreement: CustomerPriceAgreement): String =
    val target = agreement.target match
      case AgreementTarget.SpecificCustomer(customer) => s"cust:${customer.value}"
      case AgreementTarget.TierDefault(tier)          => s"tier:$tier"
    s"$target:${agreement.currency}"

  def customerName(customer: CustomerView): String =
    customer.company.fold(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}")(_.legalName.value)

  /** Requires a choice that no earlier row has made already. */
  private def unlistedBefore[Row](rows: VarRef[List[Row]], number: Int)(
      numberOf: Row => Int,
      choice: Row => Field[Option[String], ?]
  ): Signal[Rule[Option[String], String]] =
    rows.signal
      .flatMapSwitch(all => Signal.sequence(all.takeWhile(numberOf(_) != number).map(choice(_).raw.signal)))
      .map(taken => Rule.chosen[String].ensure(key => !taken.contains(Some(key)), App("err-agr-duplicate")))

  private def next(numbers: List[Int]): Int = numbers.maxOption.getOrElse(0) + 1

  private def collect[A, B](rows: List[A])(result: A => Either[FieldIssue, B]): Either[FieldIssue, List[B]] =
    rows.foldRight[Either[FieldIssue, List[B]]](Right(Nil))((row, done) =>
      for
        value <- result(row)
        rest  <- done
      yield value :: rest
    )

  private def plain(value: BigDecimal): String = value.bigDecimal.stripTrailingZeros.toPlainString
