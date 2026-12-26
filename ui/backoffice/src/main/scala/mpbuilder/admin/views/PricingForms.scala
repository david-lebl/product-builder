package mpbuilder.admin.views

import java.time.{Instant, LocalDate, ZoneOffset}
import kyo.*
import kyo.UI.*
import mpbuilder.admin.form.AdminRules
import mpbuilder.ui.shared.form.DomainRules
import mpbuilder.admin.state.BackofficeState
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextField}
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

/** Creates a promo code. */
final private[views] class PromoForm private (
    state: BackofficeState,
    val code: FormField[String, NonEmptyString],
    val kind: FormField[PromoForm.Kind, PromoForm.Kind],
    val percent: FormField[String, Percentage],
    val amount: FormField[String, Money],
    val maxUses: FormField[String, Option[Int]],
    val expires: FormField[String, Option[Instant]],
    val form: Form
):
  import PromoForm.Kind

  def submit(onSaved: Unit < Async): Unit < Async =
    form.submit(
      for
        c       <- code.valid
        k       <- kind.valid
        benefit <- k match
          case Kind.Percent      => percent.valid.map(PromoBenefit.PercentageOff(_))
          case Kind.Fixed        => amount.valid.map(m => PromoBenefit.FixedAmountOff(Price(m, Currency.CZK)))
          case Kind.FreeDelivery => Kyo.lift(PromoBenefit.FreeDelivery)
        uses  <- maxUses.valid
        until <- expires.valid
      yield PromoCode(
        id = DiscountCodeId.unsafe(s"promo-${c.value.toLowerCase}"),
        code = c,
        benefit = benefit,
        constraints = PromoConstraints(validUntil = until, maxUses = uses),
        isActive = true
      )
    )(promo =>
      state.savePromoCode(promo).map(saved => if saved then form.reset.andThen(onSaved) else Kyo.unit: Unit < Async)
    )

  def ui(onClose: => Unit < Async): UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    FormLayout.form(submit(onClose))(
      FormLayout.row(
        TextField(code, t("adm-pri-promo-f-code")).required.placeholder("SPRING20").ui,
        SelectField(kind, t("adm-pri-promo-f-benefit"))(Kind.values.toSeq)(k => t(k.key)).ui
      ),
      FormLayout.row(
        kind.raw.render {
          case Kind.Percent      => NumberField(percent, t("adm-pri-promo-f-value")).required.suffix("%").ui: UI
          case Kind.Fixed        => NumberField(amount, t("adm-pri-promo-f-value")).required.suffix("Kč").ui: UI
          case Kind.FreeDelivery => UI.empty: UI
        },
        NumberField(maxUses, t("adm-pri-promo-f-max")).whole.placeholder(t("adm-pri-promo-f-unlimited")).ui,
        TextField(expires, t("adm-pri-promo-f-expires")).placeholder("2026-12-31").ui
      ),
      FormLayout.actions(
        Button(t("adm-pri-promo-create")).primary.small.submit.busy(form.busy).ui,
        Button(t("adm-cat-cancel")).ghost.small.onClick(onClose).ui
      )
    )
end PromoForm

private[views] object PromoForm:

  enum Kind(val key: String) derives CanEqual:
    case Percent      extends Kind("adm-pri-promo-f-percent")
    case Fixed        extends Kind("adm-pri-promo-f-fixed")
    case FreeDelivery extends Kind("adm-pri-promo-f-free-delivery")

  /** Valid until the end of the typed day. */
  private val lastDay: Rule[String, Instant] = raw =>
    scala.util
      .Try(LocalDate.parse(raw.trim).atTime(23, 59, 59).toInstant(ZoneOffset.UTC))
      .fold(_ => Result.fail(FieldIssue.App("adm-pri-promo-date-format")), Result.succeed(_))

  def init(state: BackofficeState): PromoForm < Sync =
    for
      code    <- FormField.text("adm-promo-code", Rule.required.to(s => DomainRules.nonEmpty(s.toUpperCase)))
      kind    <- FormField.init("adm-promo-kind", Kind.Percent, Rule.any[Kind])
      percent <- FormField.text(
        "adm-promo-percent",
        Rule.decimal(min = Some(1), max = Some(90)).to(n => Result.succeed(Percentage.unsafe(n))),
        "15",
        active = kind.raw.map(_ == Kind.Percent)
      )
      amount  <- FormField.text("adm-promo-amount", AdminRules.positiveMoney, active = kind.raw.map(_ == Kind.Fixed))
      maxUses <- FormField.text("adm-promo-max-uses", Rule.optional(Rule.int(min = Some(1))))
      expires <- FormField.text("adm-promo-expires", Rule.optional(lastDay))
      form    <- Form.init(state.loaders)(code, kind, percent, amount, maxUses, expires)
    yield PromoForm(state, code, kind, percent, amount, maxUses, expires, form)

/** The overhead factor of one cost sheet. */
final private[views] class OverheadForm private (
    state: BackofficeState,
    /** `None` while the user has not changed the saved factor. */
    val factor: FormField[Option[String], Option[BigDecimal]],
    val form: Form
):
  def submit(sheet: ProductionCostSheet): Unit < Async =
    form.submit(factor.valid)(typed =>
      state
        .saveCostSheet(sheet.copy(overheadFactor = typed.getOrElse(sheet.overheadFactor)))
        .map(saved => if saved then form.reset else Kyo.unit)
    )

  def ui(sheet: ProductionCostSheet): UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    val port                = FieldPort.of[String](
      factor.id,
      factor.raw.map(_.getOrElse(sheet.overheadFactor.toString)),
      raw => factor.edit(Some(raw)),
      factor.issue,
      factor.blur
    )
    FormLayout.form(submit(sheet))(
      NumberField(port, t("adm-pri-cost-factor")).hideLabel.small.compact
        .prefix("×")
        .action(Button(t("adm-pri-cost-save")).small.submit.busy(form.busy).ui)
        .ui
    )
end OverheadForm

private[views] object OverheadForm:

  private val rule: Rule[Option[String], Option[BigDecimal]] =
    case Some(raw) => Rule.decimal(min = Some(1))(raw).map(Some(_))
    case None      => Result.succeed(None)

  def init(state: BackofficeState, currency: Currency): OverheadForm < Sync =
    for
      factor <- FormField.init(s"adm-overhead-${currency.toString.toLowerCase}", Option.empty[String], rule)
      form   <- Form.init(state.loaders)(factor)
    yield OverheadForm(state, factor, form)
