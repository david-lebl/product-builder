package mpbuilder.admin.views.pricing

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.state.StaffIssue.refuse
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextField}
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.form.DomainRules
import zio.*

import java.time.{Instant, LocalDate, ZoneOffset}
import scala.util.Try

/** Form creating a promo code. */
private[admin] final class PromoCodeForm(state: BackofficeState, onDone: UIO[Unit]):
  import PromoCodeForm.*

  private given i18n: AppI18n[Language] = state.i18n

  val code: Field[String, NonEmptyString] =
    Field("promo-code", "", DomainRules.nonEmpty.map(code => NonEmptyString.unsafe(code.value.trim.toUpperCase)))
  val kind: VarRef[Benefit]              = VarRef(Benefit.Percent)
  val value: Field[String, PromoBenefit] =
    Field.dynamic("promo-value", VarRef("15"), kind.map(benefitRule))
  val maxUses: Field[String, Option[Int]]     = Field("promo-max-uses", "", Rule.int.andThen(Rule.min(1)).optional)
  val expires: Field[String, Option[Instant]] = Field("promo-expires", "", endOfDay.optional)

  val form: Form = Form(code, value, maxUses, expires)

  val save: UIO[Unit] = form.submit(
    for
      name    <- code.result
      benefit <- value.result
      uses    <- maxUses.result
      until   <- expires.result
    yield PromoCode(
      id = DiscountCodeId.unsafe(s"promo-${name.value.toLowerCase}"),
      code = name,
      benefit = benefit,
      constraints = PromoConstraints(validUntil = until, maxUses = uses),
      isActive = true
    )
  )(state.savePromoCode(_).foldZIO(form.refuse, _ => onDone))

  def ui: HtmlElement =
    FormLayout.form(save)(
      FormLayout.grid(2)(
        TextField(code).label(i18n.t("adm-pri-promo-code")).required.placeholder("SPRING20").ui,
        SelectField
          .of(kind, "promo-kind", Benefit.values.toSeq)(benefit => i18n.t(benefit.key))
          .label(i18n.t("adm-pri-promo-benefit"))
          .ui
      ),
      FormLayout.grid(3)(
        div(
          hidden <-- kind.map(_ == Benefit.FreeDelivery),
          NumberField(value)
            .label(i18n.t("adm-pri-promo-value"))
            .required
            .decimal
            .suffix(kind.map(benefit => if benefit == Benefit.Fixed then "CZK" else "%"))
            .ui
        ),
        NumberField(maxUses)
          .label(i18n.t("adm-pri-promo-max"))
          .placeholder(i18n.t("adm-pri-promo-unlimited"))
          .ui,
        TextField(expires).label(i18n.t("adm-pri-promo-expires")).placeholder("2026-12-31").ui
      ),
      FormLayout.issue(form.issue),
      FormLayout.actions(
        Button.submit(i18n.t("adm-pri-promo-create")).primary.small.loading(form.busy).ui,
        Button(i18n.t("adm-cat-cancel"), onDone).ghost.small.ui
      )
    )

private[admin] object PromoCodeForm:

  enum Benefit(val key: String) derives CanEqual:
    case Percent      extends Benefit("adm-pri-promo-percent")
    case Fixed        extends Benefit("adm-pri-promo-fixed")
    case FreeDelivery extends Benefit("adm-pri-promo-free-delivery")

  private def benefitRule(benefit: Benefit): Rule[String, PromoBenefit] = benefit match
    case Benefit.Percent =>
      Rule.decimal
        .andThen(Rule.between(BigDecimal(1), BigDecimal(90)))
        .map(percent => PromoBenefit.PercentageOff(Percentage.unsafe(percent)))
    case Benefit.Fixed =>
      DomainRules.money
        .ensure(_.isPositive, FieldIssue.App("err-positive"))
        .map(amount => PromoBenefit.FixedAmountOff(Price(amount, Currency.CZK)))
    case Benefit.FreeDelivery => Rule.any[String].map(_ => PromoBenefit.FreeDelivery)

  /** A date the code is still valid on, `YYYY-MM-DD`. */
  private val endOfDay: Rule[String, Instant] =
    Rule.required
      .andThen(Rule.fromEither(raw => Try(LocalDate.parse(raw)).toEither, FieldIssue.App("err-date")))
      .map(_.atTime(23, 59, 59).toInstant(ZoneOffset.UTC))
