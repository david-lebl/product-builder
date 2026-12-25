package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.BackofficeState
import mpbuilder.backoffice.{MarginSimulationCmd, MarginSimulationResult}
import mpbuilder.catalog.{CategoryPreset, PresetId, ProductCategory}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextField}
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.SignalOps.prompt
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*

/** Price, production cost and margin of a preset. Once a result shows, it follows every change of the form. */
final private[admin] class MarginSimulator private (
    state: BackofficeState,
    chosenCategory: SignalRef[Option[CategoryId]],
    chosenPreset: SignalRef[Option[PresetId]],
    val quantity: FormField[String, Quantity],
    val currency: SignalRef[Currency],
    val speed: SignalRef[ManufacturingSpeed],
    val tier: SignalRef[Option[CustomerTier]],
    val promo: FormField[String, Option[NonEmptyString]],
    val result: SignalRef[Option[MarginSimulationResult]],
    val form: Form
):
  import MarginSimulator.given

  private val categories: Signal[Seq[ProductCategory]] =
    state.catalog.map(_.toSeq.flatMap(_.categories.values.filter(_.presets.nonEmpty).toSeq.sortBy(_.id.value)))

  /** The chosen category, else the first one. */
  private val category: Signal[Option[ProductCategory]] =
    categories.combineLatest(chosenCategory).map((all, id) => all.find(c => id.contains(c.id)).orElse(all.headOption))

  private val preset: Signal[Option[CategoryPreset]] =
    category
      .combineLatest(chosenPreset)
      .map((c, id) => c.flatMap(cc => cc.presets.find(p => id.contains(p.id)).orElse(cc.presets.headOption)))

  def chooseCategory(id: CategoryId): Unit < Async =
    chosenPreset.set(None).andThen(chosenCategory.set(Some(id))).andThen(rerun)

  def choosePreset(id: PresetId): Unit < Async = chosenPreset.set(Some(id)).andThen(rerun)

  private def command: Option[MarginSimulationCmd] < (Async & Abort[FormInvalid]) =
    for
      c    <- category.current
      p    <- preset.current
      q    <- quantity.valid
      cur  <- currency.get
      s    <- speed.get
      t    <- tier.get
      code <- promo.valid
    yield c
      .zip(p)
      .map((cat, pre) =>
        MarginSimulationCmd(
          categoryId = cat.id,
          presetId = pre.id,
          quantity = q,
          currency = cur,
          speed = s,
          customerTier = t,
          promoCode = code.map(_.value)
        )
      )

  def run: Unit < Async = form.submit(command)(cmd => cmd.fold(Kyo.unit: Unit < Async)(simulate))

  /** The form may change while a simulation runs, so it runs again until the result fits the form. */
  private def simulate(cmd: MarginSimulationCmd): Unit < Async =
    for
      found <- state.simulateMargin(cmd)
      _     <- result.set(found)
      next  <- Abort.run[FormInvalid](command)
      _     <- next match
        case Result.Success(Some(changed)) if found.isDefined && changed != cmd => simulate(changed)
        case _                                                                  => Kyo.unit: Unit < Async
    yield ()

  /** Follows a change once there is a result. An invalid field is left alone: the user did not ask to submit. */
  private def rerun: Unit < Async =
    for
      shown <- result.get
      valid <- Abort.run[FormInvalid](command).map(_.isSuccess)
      _     <- if shown.isDefined && valid then run else Kyo.unit: Unit < Async
    yield ()

  private def choice[A](id: String, ref: SignalRef[A]): FieldPort[A] =
    FieldPort.of(id, ref, a => ref.set(a).andThen(rerun))

  /** Runs again when the user leaves the field, not on every key. */
  private def typed(field: FormField[String, ?]): FieldPort[String] =
    FieldPort.of(field.id, field.raw, field.edit, field.issue, field.blur.andThen(rerun))

  def ui: UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    val language            = state.i18n.language
    div.style(stackMd)(
      div.cssClass("mp-card")(
        h2(t("adm-pri-tab-simulator")).style(sectionTitle.margin(0.px)),
        FormLayout.form(run)(
          FormLayout.row(
            SelectField(
              FieldPort.of[Option[ProductCategory]](
                "adm-sim-category",
                category.prompt,
                c => c.fold(Kyo.unit: Unit < Async)(cc => chooseCategory(cc.id))
              ),
              t("adm-pri-sim-category")
            )(categories.map(_.map(Some(_))))(c => language.map(l => c.fold("")(_.name(l)))).ui,
            SelectField(
              FieldPort.of[Option[CategoryPreset]](
                "adm-sim-preset",
                preset.prompt,
                p => p.fold(Kyo.unit: Unit < Async)(pp => choosePreset(pp.id))
              ),
              t("adm-pri-sim-preset")
            )(category.map(_.toSeq.flatMap(_.presets.map(Some(_)))))(p => language.map(l => p.fold("")(_.name(l)))).ui,
            NumberField(typed(quantity), t("adm-od-line-quantity")).whole.required.suffix(t("adm-od-line-pcs")).ui
          ),
          FormLayout.row(
            SelectField(choice("adm-sim-currency", currency), t("adm-set-f-currency"))(Seq(Currency.CZK, Currency.USD))(
              _.toString
            ).ui,
            SelectField(choice("adm-sim-speed", speed), t("adm-od-line-speed"))(ManufacturingSpeed.values.toSeq)(s =>
              language.map(speedLabel(s, _))
            ).ui,
            SelectField
              .optional(
                choice("adm-sim-tier", tier),
                t("adm-pri-sim-tier"),
                empty = Some(t("adm-pri-sim-tier-public"))
              )(CustomerTier.values.toSeq)(_.toString)
              .ui,
            TextField(typed(promo), t("adm-pri-sim-promo")).placeholder("SAVE10").ui
          ),
          FormLayout.actions(Button(t("adm-pri-sim-run")).primary.submit.busy(form.busy).ui)
        )
      ),
      result.combineLatest(category).combineLatest(language).render { case ((found, cat), lang) =>
        found.fold(UI.empty)(res => resultCard(res, cat.fold("")(_.name(lang)), lang))
      }
    )
  end ui

  private def resultCard(res: MarginSimulationResult, title: String, lang: Language): UI =
    val marginTone =
      if res.margin.isBelowCost then BadgeTone.Rose
      else if res.margin.warnings.nonEmpty then BadgeTone.Amber
      else BadgeTone.Emerald
    val marginPct = res.margin.marginPercent.setScale(1, BigDecimal.RoundingMode.HALF_UP)

    div.cssClass("mp-card")(
      div.style(rowBetween.flexWrap(FlexWrap.wrap))(
        h2(s"$title — ${res.quote.quantity.value} pcs")
          .style(sectionTitle.margin(0.px)),
        badge(s"Margin $marginPct%", marginTone)
      ),
      div.cssClass("mp-kpi-grid")(
        statBox(
          state.i18n.t("adm-pri-sim-net"),
          formatMoney(res.quote.netTotal, res.quote.currency, lang),
          ink
        ),
        statBox(
          state.i18n.t("adm-pri-sim-gross"),
          formatMoney(res.quote.grossTotal, res.quote.currency, lang),
          brand
        ),
        statBox(
          state.i18n.t("adm-pri-sim-cost"),
          formatMoney(res.margin.productionCostNet, res.quote.currency, lang),
          inkSecondary
        ),
        statBox(
          state.i18n.t("adm-pri-sim-margin"),
          s"${formatMoney(res.margin.marginNet, res.quote.currency, lang)} ($marginPct%)",
          if res.margin.isBelowCost then rose else emerald
        ),
        statBox(state.i18n.t("adm-pri-sim-sheets"), res.sheetsUsedTotal.toString, ink)
      ),
      if res.margin.warnings.isEmpty then
        alertBanner(
          BadgeTone.Emerald,
          state.i18n.t("adm-pri-sim-warnings"),
          List(if lang == Language.Cs then "Zdravá marže — nad výrobními náklady i prahem."
          else "Healthy margin — above production cost and threshold.")
        )
      else
        alertBanner(
          if res.margin.isBelowCost then BadgeTone.Rose else BadgeTone.Amber,
          state.i18n.t("adm-pri-sim-warnings"),
          res.margin.warnings.map(_.toString)
        )
    )
  end resultCard

  private def statBox(lbl: UI, valueText: String, accent: Color): UI =
    div.cssClass("mp-kpi-card")(
      span(lbl).style(smallText.fontWeight(FontWeight.w600)),
      span(valueText).style(Style.fontSize(20.px).fontWeight(FontWeight.w800).color(accent))
    )
end MarginSimulator

private[admin] object MarginSimulator:
  private given sameCategory: CanEqual[Option[ProductCategory], Option[ProductCategory]] = CanEqual.derived
  private given samePreset: CanEqual[Option[CategoryPreset], Option[CategoryPreset]]     = CanEqual.derived

  def init(state: BackofficeState): MarginSimulator < Sync =
    for
      category <- Signal.initRef(Option.empty[CategoryId])
      preset   <- Signal.initRef(Option.empty[PresetId])
      quantity <- FormField.text("adm-sim-quantity", AdminRules.quantity, "500")
      currency <- Signal.initRef[Currency](Currency.CZK)
      speed    <- Signal.initRef[ManufacturingSpeed](ManufacturingSpeed.Standard)
      tier     <- Signal.initRef(Option.empty[CustomerTier])
      promo    <- FormField.text("adm-sim-promo", AdminRules.optionalText)
      result   <- Signal.initRef(Option.empty[MarginSimulationResult])
      form     <- Form.init(state.loaders)(quantity, promo)
    yield MarginSimulator(state, category, preset, quantity, currency, speed, tier, promo, result, form)
