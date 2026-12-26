package mpbuilder.admin.views

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import com.raquo.laminar.api.L.{HtmlElement, Span as _, *, given}
import mpbuilder.admin.form.AdminRules
import mpbuilder.admin.state.BackofficeState
import mpbuilder.backoffice.{MarginSimulationCmd, MarginSimulationResult}
import mpbuilder.catalog.{CategoryPreset, PresetId, ProductCategory}
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, FormLayout, NumberField, SelectField, TextField}
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*

/** Price, production cost and margin of a preset. Once a result shows, it follows every change of the form. */
final private[admin] class MarginSimulator(state: BackofficeState):
  private val chosenCategory = Ref.make(Option.empty[CategoryId])
  private val chosenPreset   = Ref.make(Option.empty[PresetId])

  val quantity = FormField.text("adm-sim-quantity", AdminRules.quantity, "500")
  val currency = Ref.make[Currency](Currency.CZK)
  val speed    = Ref.make[ManufacturingSpeed](ManufacturingSpeed.Standard)
  val tier     = Ref.make(Option.empty[CustomerTier])
  val promo    = FormField.text("adm-sim-promo", AdminRules.optionalText)
  val form     = Form(quantity, promo)
  val result   = Ref.make(Option.empty[MarginSimulationResult])

  private val categories: Signal[Seq[ProductCategory]] =
    state.catalog.map(_.toSeq.flatMap(_.categories.values.filter(_.presets.nonEmpty).toSeq.sortBy(_.id.value)))

  /** The chosen category, else the first one. */
  private val category: Signal[Option[ProductCategory]] =
    categories.combineLatest(chosenCategory).map((all, id) => all.find(c => id.contains(c.id)).orElse(all.headOption))

  private val preset: Signal[Option[CategoryPreset]] =
    category
      .combineLatest(chosenPreset)
      .map((c, id) => c.flatMap(cc => cc.presets.find(p => id.contains(p.id)).orElse(cc.presets.headOption)))

  def chooseCategory(id: CategoryId): IO[Unit] = chosenPreset.set(None) *> chosenCategory.set(Some(id)) *> rerun
  def choosePreset(id: PresetId): IO[Unit]     = chosenPreset.set(Some(id)) *> rerun

  private def command: EitherT[IO, FormInvalid, Option[MarginSimulationCmd]] =
    for
      c    <- EitherT.liftF(category.current)
      p    <- EitherT.liftF(preset.current)
      q    <- quantity.valid
      cur  <- EitherT.liftF(currency.get)
      s    <- EitherT.liftF(speed.get)
      t    <- EitherT.liftF(tier.get)
      code <- promo.valid
    yield (c, p).mapN((cat, pre) =>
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

  def run: IO[Unit] = form.submit(command)(_.traverse_(simulate))

  /** The form may change while a simulation runs, so it runs again until the result fits the form. */
  private def simulate(cmd: MarginSimulationCmd): IO[Unit] =
    for
      found <- state.simulateMargin(cmd)
      _     <- result.set(found)
      next  <- command.value
      _     <- next match
        case Right(Some(changed)) if found.isDefined && changed != cmd => simulate(changed)
        case _                                                         => IO.unit
    yield ()

  /** Follows a change once there is a result. An invalid field is left alone: the user did not ask to submit. */
  private def rerun: IO[Unit] =
    for
      shown <- result.get
      next  <- command.value
      _     <- run.whenA(shown.isDefined && next.isRight)
    yield ()

  private def choice[A](id: String, ref: Ref[A]): FieldPort[A] =
    FieldPort.of(id, ref.signal)(a => ref.set(a) *> rerun)

  /** Runs again when the user leaves the field, not on every key. */
  private def typed(field: FormField[String, ?]): FieldPort[String] =
    FieldPort.of(
      field.id,
      field.raw,
      field.issue,
      onBlur = () =>
        field.blur()
        Run.handle(rerun)
    )(text => IO(field.edit(text)))

  /** One element for the life of the page: when the page renders again, it moves with the text being typed. */
  lazy val ui: HtmlElement =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    val language            = state.i18n.language.signal
    div(
      cls := "mp-stack-md",
      div(
        cls := "mp-card",
        h2(cls := "mp-section-title", margin := "0px", t("adm-pri-tab-simulator")),
        FormLayout.form(run)(
          FormLayout.row(
            SelectField(
              FieldPort.of[Option[ProductCategory]]("adm-sim-category", category)(
                _.traverse_(c => chooseCategory(c.id))
              ),
              t("adm-pri-sim-category")
            )(categories.map(_.map(Some(_))), c => language.map(l => c.fold("")(_.name(l))))(),
            SelectField(
              FieldPort.of[Option[CategoryPreset]]("adm-sim-preset", preset)(_.traverse_(p => choosePreset(p.id))),
              t("adm-pri-sim-preset")
            )(
              category.map(_.toSeq.flatMap(_.presets.map(Some(_)))),
              p => language.map(l => p.fold("")(_.name(l)))
            )(),
            NumberField(typed(quantity), t("adm-od-line-quantity"))(
              _.whole,
              _.required,
              _.suffix <-- t("adm-od-line-pcs")
            )
          ),
          FormLayout.row(
            SelectField(choice("adm-sim-currency", currency), t("adm-set-f-currency"))(
              Seq(Currency.CZK, Currency.USD),
              _.toString
            )(),
            SelectField(choice("adm-sim-speed", speed), t("adm-od-line-speed"))(
              ManufacturingSpeed.values.toSeq,
              s => language.map(speedLabel(s, _))
            )(),
            SelectField.optional(
              choice("adm-sim-tier", tier),
              t("adm-pri-sim-tier"),
              empty = Some(t("adm-pri-sim-tier-public"))
            )(CustomerTier.values.toSeq, _.toString)(),
            TextField(typed(promo), t("adm-pri-sim-promo"))(_.placeholder := "SAVE10")
          ),
          FormLayout.actions(Button(t("adm-pri-sim-run"))(_.primary, _.submit, _.busy <-- form.busy))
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

    div(
      cls := "mp-card",
      div(
        cls      := "mp-row-between",
        flexWrap := "wrap",
        h2(
          cls    := "mp-section-title",
          margin := "0px",
          s"${title} — ${res.quote.quantity.value} pcs"
        ),
        badge(s"Margin $marginPct%", marginTone)
      ),
      div(
        cls := "mp-kpi-grid",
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

  private def statBox(lbl: UI, valueText: String, accent: String): UI =
    div(
      cls := "mp-kpi-card",
      span(cls      := "mp-small", fontWeight := ("600"), lbl),
      span(fontSize := "20px", fontWeight     := ("800"), color := accent, valueText)
    )
end MarginSimulator
