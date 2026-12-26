package mpbuilder.admin.views

import java.time.{Instant, LocalDate, ZoneOffset}
import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import com.raquo.laminar.api.L.{HtmlElement, *}
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.BackofficeState
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextField}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.form.DomainRules

/** Creates a promo code.
  *
  * @param onClose
  *   runs after a save and on cancel
  */
final private[views] class PromoForm(state: BackofficeState, onClose: IO[Unit]):
  import PromoForm.*

  val code    = FormField.text("adm-promo-code", Rule.required.to(s => DomainRules.nonEmpty(s.toUpperCase)))
  val kind    = FormField("adm-promo-kind", Kind.Percent, Rule.any[Kind])
  val percent = FormField.text(
    "adm-promo-percent",
    Rule.decimal(min = Some(1), max = Some(90)).to(n => Right(Percentage.unsafe(n))),
    "15",
    active = kind.raw.map(_ == Kind.Percent)
  )
  val amount  = FormField.text("adm-promo-amount", AdminRules.positiveMoney, active = kind.raw.map(_ == Kind.Fixed))
  val maxUses = FormField.text("adm-promo-max-uses", Rule.optional(Rule.int(min = Some(1))))
  val expires = FormField.text("adm-promo-expires", Rule.optional(lastDay))
  val form    = Form(code, kind, percent, amount, maxUses, expires)

  private def benefit: EitherT[IO, FormInvalid, PromoBenefit] = kind.valid.flatMap {
    case Kind.Percent      => percent.valid.map(PromoBenefit.PercentageOff(_))
    case Kind.Fixed        => amount.valid.map(m => PromoBenefit.FixedAmountOff(Price(m, Currency.CZK)))
    case Kind.FreeDelivery => EitherT.pure(PromoBenefit.FreeDelivery)
  }

  def submit: IO[Unit] =
    form.submit(
      (code.valid, benefit, maxUses.valid, expires.valid).mapN((c, b, uses, until) =>
        PromoCode(
          id = DiscountCodeId.unsafe(s"promo-${c.value.toLowerCase}"),
          code = c,
          benefit = b,
          constraints = PromoConstraints(validUntil = until, maxUses = uses),
          isActive = true
        )
      )
    )(promo => state.savePromoCode(promo).flatMap((form.reset *> onClose).whenA(_)))

  /** One element for the life of the page: when the page renders again, it moves with the text being typed. */
  lazy val ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    // Built once: a region builds its content again on every mount, which would replace the inputs
    val percentField = NumberField(percent, t("adm-pri-promo-f-value"))(_.required, _.suffix := "%")
    val amountField  = NumberField(amount, t("adm-pri-promo-f-value"))(_.required, _.suffix := "Kč")
    FormLayout.form(submit)(
      FormLayout.row(
        TextField(code, t("adm-pri-promo-f-code"))(_.required, _.placeholder := "SPRING20"),
        SelectField(kind, t("adm-pri-promo-f-benefit"))(Kind.values.toSeq, k => t(k.key))()
      ),
      FormLayout.row(
        kind.raw.render {
          case Kind.Percent      => percentField
          case Kind.Fixed        => amountField
          case Kind.FreeDelivery => UI.empty
        },
        NumberField(maxUses, t("adm-pri-promo-f-max"))(_.whole, _.placeholder <-- t("adm-pri-promo-f-unlimited")),
        TextField(expires, t("adm-pri-promo-f-expires"))(_.placeholder := "2026-12-31")
      ),
      FormLayout.actions(
        Button(t("adm-pri-promo-create"))(_.primary, _.small, _.submit, _.busy <-- form.busy),
        Button(t("adm-cat-cancel"))(_.ghost, _.small, onClick.run(onClose))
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
      .toEither
      .left
      .map(_ => FieldIssue.App("adm-pri-promo-date-format"))

/** The overhead factor of the cost sheet in one currency. */
final private[views] class OverheadForm(state: BackofficeState, currency: Currency):
  import OverheadForm.*

  /** `None` while the user has not changed the saved factor. */
  val factor = FormField(s"adm-overhead-${currency.toString.toLowerCase}", Option.empty[String], rule)
  val form   = Form(factor)

  private val sheet: Signal[Option[ProductionCostSheet]] = state.costSheets.map(_.find(_.currency == currency))

  def submit: IO[Unit] =
    form.submit(factor.valid)(typed =>
      sheet.current.flatMap(
        _.traverse_(saved =>
          state
            .saveCostSheet(saved.copy(overheadFactor = typed.getOrElse(saved.overheadFactor)))
            .flatMap(form.reset.whenA(_))
        )
      )
    )

  /** One element for the life of the page: when the page renders again, it moves with the text being typed. */
  lazy val ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    val port                = FieldPort.of[String](
      factor.id,
      factor.raw
        .combineLatest(sheet)
        .map((typed, saved) => typed.orElse(saved.map(_.overheadFactor.toString)).getOrElse("")),
      factor.issue,
      () => factor.blur()
    )(raw => IO(factor.edit(Some(raw))))
    FormLayout.form(submit)(
      NumberField(port, t("adm-pri-cost-factor"))(
        _.hideLabel,
        _.small,
        _.compact,
        _.prefix := "×",
        _.action(Button(t("adm-pri-cost-save"))(_.ghost, _.extraSmall, _.submit, _.busy <-- form.busy))
      )
    )
end OverheadForm

private[views] object OverheadForm:

  private val rule: Rule[Option[String], Option[BigDecimal]] =
    case Some(raw) => Rule.decimal(min = Some(1))(raw).map(Some(_))
    case None      => Right(None)
