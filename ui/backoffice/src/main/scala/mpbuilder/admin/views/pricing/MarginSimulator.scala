package mpbuilder.admin.views.pricing

import com.raquo.laminar.api.L.{Button as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.backoffice.{MarginSimulationCmd, MarginSimulationResult}
import mpbuilder.catalog.{CategoryPreset, PresetId, ProductCategory}
import mpbuilder.pricing.MarginWarning
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextField}
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.form.DomainRules
import zio.*

import scala.math.BigDecimal.RoundingMode

/** Prices a preset the way the storefront would and compares it with its production cost. */
private[admin] final class MarginSimulator(state: BackofficeState):

  private given i18n: AppI18n[Language] = state.i18n

  /** The picks; while nothing (or something no longer in the catalog) is picked, the first option counts. */
  val category: VarRef[Option[CategoryId]] = VarRef(None)
  val preset: VarRef[Option[PresetId]]     = VarRef(None)

  val quantity: Field[String, Quantity]  = Field("simulator-quantity", "500", DomainRules.quantity())
  val currency: VarRef[Currency]         = VarRef(Currency.CZK)
  val speed: VarRef[ManufacturingSpeed]  = VarRef(ManufacturingSpeed.Standard)
  val tier: VarRef[Option[CustomerTier]] = VarRef(None)
  val promo: Field[String, String]       = Field.text("simulator-promo")

  val result: VarRef[Option[MarginSimulationResult]] = VarRef(None)

  private val form = Form(quantity, promo)

  private val categories: Signal[List[ProductCategory]] =
    state.catalog.mapDistinct(_.toList.flatMap(_.categories.values).filter(_.presets.nonEmpty).sortBy(_.id.value))

  private val chosenCategory: Signal[Option[ProductCategory]] =
    categories.combineWithFn(category.signal)((all, pick) => all.find(c => pick.contains(c.id)).orElse(all.headOption))

  private val presets: Signal[List[CategoryPreset]] = chosenCategory.map(_.toList.flatMap(_.presets)).distinct

  private val chosenPreset: Signal[Option[CategoryPreset]] =
    presets.combineWithFn(preset.signal)((all, pick) => all.find(p => pick.contains(p.id)).orElse(all.headOption))

  private def command: Either[FieldIssue, MarginSimulationCmd] =
    for
      in    <- chosenCategory.unsafeCurrent.toRight(FieldIssue.Required)
      of    <- chosenPreset.unsafeCurrent.toRight(FieldIssue.Required)
      count <- quantity.result
      code  <- promo.result
    yield MarginSimulationCmd(
      categoryId = in.id,
      presetId = of.id,
      quantity = count,
      currency = currency.now(),
      speed = speed.now(),
      customerTier = tier.now(),
      promoCode = Option.when(code.nonEmpty)(code)
    )

  private def simulate(cmd: MarginSimulationCmd): UIO[Unit] = state.simulateMargin(cmd).flatMap(result.set)

  val run: UIO[Unit] = form.submit(command)(simulate)

  /** Once a result is shown, it follows the inputs. */
  private def refresh: UIO[Unit] =
    result.get.flatMap(shown => ZIO.foreachDiscard(shown.flatMap(_ => command.toOption))(simulate))

  private def nameOf[A](options: Signal[List[A]], named: A => Option[LocalizedString]): Signal[String] =
    options.combineWithFn(i18n.language)((all, lang) => all.flatMap(named(_)).headOption.fold("")(_(lang)))

  private val inputs: HtmlElement =
    FormLayout.form(run)(
      FormLayout.grid(3)(
        SelectField
          .controlled[CategoryId](
            chosenCategory.map(_.map(_.id)),
            pick => preset.set(None) *> category.set(pick) *> refresh,
            "simulator-category",
            categories.map(_.map(_.id))
          )(id => nameOf(categories, c => Option.when(c.id == id)(c.name)))
          .label(i18n.t("adm-pri-sim-category"))
          .ui,
        SelectField
          .controlled[PresetId](
            chosenPreset.map(_.map(_.id)),
            pick => preset.set(pick) *> refresh,
            "simulator-preset",
            presets.map(_.map(_.id))
          )(id => nameOf(presets, p => Option.when(p.id == id)(p.name)))
          .label(i18n.t("adm-pri-sim-preset"))
          .ui,
        NumberField(quantity)
          .label(i18n.t("adm-pri-sim-quantity"))
          .required
          .min(BigDecimal(1))
          .mods(onChange.run(refresh))
          .ui
      ),
      FormLayout.grid(4)(
        SelectField
          .controlled[Currency](
            currency.map(Some(_)),
            pick => ZIO.foreachDiscard(pick)(currency.set) *> refresh,
            "simulator-currency",
            Seq(Currency.CZK, Currency.USD)
          )(_.toString)
          .label(i18n.t("adm-cust-f-currency"))
          .ui,
        SelectField
          .controlled[ManufacturingSpeed](
            speed.map(Some(_)),
            pick => ZIO.foreachDiscard(pick)(speed.set) *> refresh,
            "simulator-speed",
            ManufacturingSpeed.values.toSeq
          )(s => i18n.language.map(speedLabel(s, _)))
          .label(i18n.t("adm-pri-sim-speed"))
          .ui,
        SelectField
          .controlled[Option[CustomerTier]](
            tier.map(Some(_)),
            pick => tier.set(pick.flatten) *> refresh,
            "simulator-tier",
            None +: CustomerTier.values.toSeq.map(Some(_))
          )(_.fold[Text](i18n.t("adm-pri-sim-public"))(_.toString))
          .label(i18n.t("adm-pri-sim-tier"))
          .ui,
        TextField(promo)
          .label(i18n.t("adm-pri-sim-promo"))
          .placeholder("SAVE10")
          .mods(onChange.run(refresh))
          .ui
      ),
      FormLayout.issue(form.issue),
      FormLayout.actions(Button.submit(i18n.t("adm-pri-sim-run")).primary.loading(form.busy).ui)
    )

  private def warningText(warning: MarginWarning, currency: Currency, lang: Language): Signal[String] = warning match
    case MarginWarning.BelowProductionCost(shortfall) =>
      i18n.t("adm-pri-sim-below-cost", Map("amount" -> formatMoney(shortfall, currency, lang)))
    case MarginWarning.LowMargin(actual, threshold) =>
      i18n.t("adm-pri-sim-low", Map("actual" -> actual.value.toString, "threshold" -> threshold.value.toString))

  private def statBox(key: String, valueText: String, accent: String): HtmlElement =
    div(
      cls := "mp-kpi-card",
      span(smallText, fontWeight := "600", child.text <-- i18n.t(key)),
      span(fontSize              := "20px", fontWeight := "800", color := accent, valueText)
    )

  private def resultCard(res: MarginSimulationResult, category: Option[ProductCategory], lang: Language): HtmlElement =
    val analysis  = res.margin
    val percent   = analysis.marginPercent.setScale(1, RoundingMode.HALF_UP)
    val currency  = res.quote.currency
    val alertTone =
      if analysis.isBelowCost then BadgeTone.Rose
      else if analysis.warnings.nonEmpty then BadgeTone.Amber
      else BadgeTone.Emerald
    val alerts =
      if analysis.warnings.isEmpty then i18n.t("adm-pri-sim-healthy").map(List(_))
      else Signal.sequence(analysis.warnings.map(warningText(_, currency, lang))).map(_.toList)

    div(
      cls := "mp-card",
      div(
        rowBetween,
        flexWrap := "wrap",
        h2(
          sectionTitle,
          margin := "0",
          child.text <-- i18n.t(
            "adm-pri-sim-result",
            Map("name" -> category.fold("")(_.name(lang)), "count" -> res.quote.quantity.value)
          )
        ),
        reactiveBadge(i18n.t("adm-pri-sim-margin-percent", Map("percent" -> percent.toString)), alertTone)
      ),
      div(
        cls := "mp-kpi-grid",
        statBox("adm-pri-sim-net", formatMoney(res.quote.netTotal, currency, lang), ink),
        statBox("adm-pri-sim-gross", formatMoney(res.quote.grossTotal, currency, lang), brand),
        statBox("adm-pri-sim-cost", formatMoney(analysis.productionCostNet, currency, lang), inkSecondary),
        statBox(
          "adm-pri-sim-margin",
          s"${formatMoney(analysis.marginNet, currency, lang)} ($percent%)",
          if analysis.isBelowCost then rose else emerald
        ),
        statBox("adm-pri-sim-sheets", res.sheetsUsedTotal.toString, ink)
      ),
      child <-- alerts.map(lines => alertBanner(alertTone, span(child.text <-- i18n.t("adm-pri-sim-warnings")), lines))
    )

  val ui: HtmlElement =
    div(
      stackMd,
      div(
        cls := "mp-card",
        h2(sectionTitle, margin := "0", child.text <-- i18n.t("adm-pri-tab-simulator")),
        span(
          mutedText,
          hidden <-- state.catalog.mapDistinct(_.isDefined),
          child.text <-- i18n.t("adm-cat-loading")
        ),
        inputs.amend(hidden <-- state.catalog.mapDistinct(_.isEmpty))
      ),
      child.maybe <-- result.signal.combineWithFn(chosenCategory, i18n.language)((shown, in, lang) =>
        shown.map(resultCard(_, in, lang))
      )
    )
