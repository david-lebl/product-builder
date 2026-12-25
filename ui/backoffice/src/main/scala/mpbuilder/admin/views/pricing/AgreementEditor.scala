package mpbuilder.admin.views.pricing

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.admin.state.StaffIssue.refuse
import mpbuilder.admin.views.pricing.AgreementForm.*
import mpbuilder.catalog.ProductCatalog
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, Icons, NumberField, SelectField, TextArea}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.{Field, FieldIssue, Form, Rule}
import mpbuilder.ui.kit.form.FieldIssue.App
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*
import zio.*

/** Editor of one B2B price agreement: a form (target, global terms, category / material / finish discounts, fixed
  * material rates) and a JSON mode covering every field of the aggregate, including the custom volume curves and
  * advanced rate models the form only displays.
  *
  * @param id
  *   prefix of the DOM ids
  * @param initial
  *   what the form starts from
  * @param original
  *   the stored agreement being edited; `None` for a new one
  */
private[admin] final class AgreementEditor(
    state: BackofficeState,
    id: String,
    initial: CustomerPriceAgreement,
    original: Option[CustomerPriceAgreement],
    onDone: UIO[Unit]
):
  import AgreementEditor.*

  private given i18n: AppI18n[Language] = state.i18n

  val fields: AgreementForm                       = AgreementForm(id)
  val mode: VarRef[Mode]                          = VarRef(Mode.Form)
  val json: Field[String, CustomerPriceAgreement] = Field(s"$id-json", "", decodable)

  val form: Form = Form.dynamic(mode.now() match
    case Mode.Form => fields.fields
    case Mode.Json => Seq(json))

  UiRuntime.run(fields.load(initial))

  def result: Either[FieldIssue, CustomerPriceAgreement] = mode.now() match
    case Mode.Form => fields.result
    case Mode.Json => json.result

  /** Carries the edits over to the other mode; stays (showing the issues) while they are invalid. */
  def switchTo(target: Mode): UIO[Unit] =
    ZIO.unlessDiscard(mode.now() == target)(
      ZIO.whenZIODiscard(form.validate)(
        ZIO.foreachDiscard(result.toOption)(agreement =>
          (target match
            case Mode.Json => json.reset(AgreementJson.encode(agreement))
            case Mode.Form => fields.load(agreement)
          ) *> mode.set(target)
        )
      )
    )

  /** The agreement, unless it would overwrite another one or belongs to nobody. */
  private def command: Either[FieldIssue, CustomerPriceAgreement] = result.flatMap { agreement =>
    val key     = keyOf(agreement)
    val taken   = !original.map(keyOf).contains(key) && state.agreements.now().exists(keyOf(_) == key)
    val unknown = agreement.target match
      case AgreementTarget.SpecificCustomer(customer) => !state.customers.now().exists(_.id == customer)
      case AgreementTarget.TierDefault(_)             => false
    if taken then Left(App("err-agr-exists"))
    else if unknown then Left(App("err-agr-unknown-customer"))
    else Right(agreement)
  }

  val save: UIO[Unit] = form.submit(command)(
    state.replaceAgreement(original.map(o => (o.target, o.currency)), _).foldZIO(form.refuse, _ => onDone)
  )

  // ── Form ───────────────────────────────────────────────────────────────────

  private def sectionBox(title: Signal[String], hint: Signal[String])(body: Mod[HtmlElement]*): HtmlElement =
    div(
      flexDirection.column,
      gap             := "10px",
      padding         := "14px",
      borderRadius    := "12px",
      backgroundColor := surface,
      border          := s"1px solid ${Palette.edge}",
      div(
        stackXs,
        span(fontSize := "14px", fontWeight := "700", color := ink, child.text <-- title),
        span(smallText, child.text <-- hint)
      ),
      body
    )

  /** A hint naming the agreement's currency. */
  private def inCurrency(key: String): Signal[String] =
    fields.currency.signal.flatMapSwitch(currency => i18n.t(key, Map("currency" -> currency.toString)))

  private val targetSection: HtmlElement =
    val isCustomer = fields.targetKind.mapDistinct(_ == TargetKind.Customer)
    val customers  =
      state.customers.mapDistinct(_.sortBy(customerName).map(c => c.id -> s"${customerName(c)} (${c.id.value})"))
    sectionBox(i18n.t("adm-agr-target-title"), i18n.t("adm-agr-target-hint"))(
      FormLayout.grid(3)(
        SelectField
          .of(fields.targetKind, s"$id-target", TargetKind.values.toSeq)(kind =>
            i18n.t(if kind == TargetKind.Tier then "adm-agr-target-tier" else "adm-agr-target-customer")
          )
          .label(i18n.t("adm-agr-target-kind"))
          .ui,
        div(
          hidden <-- isCustomer,
          SelectField
            .of(fields.tier, s"$id-tier", CustomerTier.values.toSeq)(_.toString)
            .label(i18n.t("adm-agr-tier"))
            .ui
        ),
        div(
          hidden <-- isCustomer.map(!_),
          SelectField(fields.customer, customers.map(_.map(_._1)))(customer =>
            customers.map(_.collectFirst { case (`customer`, name) => name }.getOrElse(customer.value))
          ).label(i18n.t("adm-agr-customer")).required.ui
        ),
        SelectField
          .of(fields.currency, s"$id-currency", Currency.values.toSeq)(_.toString)
          .label(i18n.t("adm-cust-f-currency"))
          .ui
      )
    )

  private val globalSection: HtmlElement =
    sectionBox(i18n.t("adm-agr-global-title"), i18n.t("adm-agr-global-hint"))(
      FormLayout.grid(2)(
        NumberField(fields.globalDiscount)
          .label(i18n.t("adm-agr-global-discount"))
          .decimal
          .placeholder("—")
          .suffix("%")
          .ui,
        NumberField(fields.minimumOrder)
          .label(i18n.t("adm-agr-minimum"))
          .decimal
          .placeholder(i18n.t("adm-agr-minimum-default"))
          .suffix(fields.currency.map(_.toString))
          .ui
      )
    )

  /** A drop-down over catalog items; one that is no longer in the catalog stays selectable while chosen. */
  private def itemSelect(field: Field[Option[String], String], section: Section): HtmlElement =
    val items   = state.catalog.signal.combineWithFn(i18n.language)((catalog, lang) => names(catalog, section, lang))
    val options = items.combineWithFn(field.raw.signal)((known, chosen) =>
      chosen.filterNot(known.contains).toList ++ known.toList.sortBy(_._2).map(_._1)
    )
    SelectField(field, options)(key =>
      items.combineWithFn(i18n.t("adm-agr-not-in-catalog"))((known, missing) =>
        known.get(key).fold(s"$key ($missing)")(name => s"$name · $key")
      )
    ).placeholder(i18n.t(s"adm-agr-${section.slug}-pick"))
      .ariaLabel(i18n.t(s"adm-agr-${section.slug}-pick"))
      .ui

  private def rowBox(content: Mod[HtmlElement]*): HtmlElement =
    div(flexDirection.row, gap := "8px", alignItems := "flex-start", flexWrap := "wrap", content)

  private def removeButton(remove: => UIO[Unit]): HtmlElement =
    Button.icon(Icon.Trash, i18n.t("adm-cust-remove"), remove).small.ui

  private def addButton(key: String, add: => UIO[Unit]): HtmlElement =
    div(Button(i18n.t(key), add).small.icon(Icon.Plus).ui)

  private def discountSection(section: Section): HtmlElement =
    sectionBox(i18n.t(s"adm-agr-${section.slug}-title"), i18n.t(s"adm-agr-${section.slug}-hint"))(
      children <-- fields
        .discounts(section)
        .signal
        .split(_.number)((_, row, _) =>
          rowBox(
            div(flexGrow := 1, minWidth := "200px", itemSelect(row.item, section)),
            div(
              width := "130px",
              NumberField(row.percent).decimal.suffix("%").ariaLabel(i18n.t("adm-agr-discount")).ui
            ),
            removeButton(fields.removeDiscount(row))
          )
        ),
      addButton(s"adm-agr-${section.slug}-add", fields.addDiscount(section))
    )

  private val ratesSection: HtmlElement =
    sectionBox(i18n.t("adm-agr-rates-title"), inCurrency("adm-agr-rates-hint"))(
      children <-- fields.rates.signal.split(_.number)((_, row, _) =>
        rowBox(
          div(flexGrow := 1, minWidth := "200px", itemSelect(row.material, Section.Material)),
          row.advanced match
            case Some(model) =>
              span(
                smallText,
                fontWeight := "600",
                child.text <-- i18n.t("adm-agr-rate-advanced", Map("model" -> model.productPrefix))
              )
            case None =>
              Seq(
                div(
                  width := "160px",
                  SelectField
                    .of(row.kind, row.kindId, RateKind.values.toSeq)(kind => i18n.t(s"adm-agr-rate-${kind.slug}"))
                    .ariaLabel(i18n.t("adm-agr-rate-kind"))
                    .ui
                ),
                div(
                  width := "150px",
                  NumberField(row.amount).decimal
                    .placeholder("0.00")
                    .suffix(fields.currency.map(_.toString))
                    .ariaLabel(i18n.t("adm-agr-rate-amount"))
                    .ui
                )
              )
          ,
          removeButton(fields.removeRate(row))
        )
      ),
      addButton("adm-agr-rates-add", fields.addRate)
    )

  private val curvesSection: HtmlElement =
    sectionBox(i18n.t("adm-agr-curves-title"), i18n.t("adm-agr-curves-hint"))(
      child <-- fields.curves.signal.combineWithFn(state.catalog.signal, i18n.language) {
        case (None, _, _)                  => span(smallText, child.text <-- i18n.t("adm-agr-curves-none"))
        case (Some(curves), catalog, lang) =>
          div(
            stackSm,
            curves.map(volumeCurveSummary(_, catalog, lang)),
            div(Button(i18n.t("adm-agr-curves-revert"), fields.curves.set(None)).ghost.small.ui)
          )
      }
    )

  private val formMode: HtmlElement =
    div(
      stackMd,
      targetSection,
      globalSection,
      Section.values.toSeq.map(discountSection),
      ratesSection,
      curvesSection
    )

  // ── JSON ───────────────────────────────────────────────────────────────────

  private val jsonMode: HtmlElement =
    div(
      stackSm,
      span(smallText, child.text <-- i18n.t("adm-agr-json-hint")),
      TextArea(json)
        .ariaLabel("JSON")
        .rows(20)
        .mods(spellCheck := false, fontFamily := "monospace", fontSize := "12px", lineHeight := "1.5")
        .ui,
      div(
        stackXs,
        span(smallText, fontWeight := "700", child.text <-- i18n.t("adm-agr-json-shapes")),
        JsonShapes.map(shape => code(fontSize := "11px", color := inkSecondary, fontFamily := "monospace", shape))
      )
    )

  val ui: HtmlElement =
    FormLayout.form(save)(
      div(
        rowBetween,
        flexWrap := "wrap",
        child <-- mode.signal.combineWithFn(i18n.t("adm-agr-mode-form"), i18n.t("adm-agr-mode"))(
          (current, formLabel, label) =>
            Controls.segmented[Mode](
              Seq(Mode.Form -> span(formLabel), Mode.Json -> span("JSON")),
              current,
              switchTo,
              ariaLabel = label
            )
        ),
        span(smallText, child.text <-- i18n.t("adm-agr-precedence"))
      ),
      child <-- mode.signal.map {
        case Mode.Form => formMode
        case Mode.Json => jsonMode
      },
      FormLayout.issue(form.issue),
      FormLayout.actions(
        Button.submit(i18n.t("adm-pri-agr-create")).primary.small.loading(form.busy).ui,
        Button(i18n.t("adm-cat-cancel"), onDone).ghost.small.ui
      )
    )

private[admin] object AgreementEditor:

  enum Mode derives CanEqual:
    case Form, Json

  private val decodable: Rule[String, CustomerPriceAgreement] =
    Rule.required.andThen(
      Rule(raw => AgreementJson.decode(raw).left.map(detail => App("err-agr-json", Map("detail" -> detail))))
    )

  private val JsonShapes: List[String] = List(
    """"currency": {"CZK": {}}  ·  "target": {"TierDefault": {"tier": {"Gold": {}}}}""",
    """"categoryDiscounts": {"<category-id>": "12.5"}  (0–100 %)""",
    """"fixedMaterialRates": {"<material-id>": {"PerSheet": {"rate": "10"}}}  ·  PerUnit, PerSqMeter, PerLinearMeter, PerPerimeterMeter, FlatFee {"amount"}, TieredArea, ByDiscreteParam""",
    """"customVolumeCurves": [{"scope": {"categoryId": "<id>"}, "basis": {"FinishedUnits": {}}, "tiers": [{"minThreshold": "1", "maxThreshold": "99", "multiplier": "0.95"}]}]  ·  TotalPressSheets, TotalAreaSqM""",
    """"customVolumeCurves": null  (= pricelist curves)"""
  )

  private def names(catalog: Option[ProductCatalog], section: Section, lang: Language): Map[String, String] =
    catalog.fold(Map.empty)(cat =>
      section match
        case Section.Category => cat.categories.map((key, item) => key.value -> item.name(lang)).toMap
        case Section.Material => cat.materials.map((key, item) => key.value -> item.name(lang)).toMap
        case Section.Finish   => cat.finishes.map((key, item) => key.value -> item.name(lang)).toMap
    )

  // ── Read-only presentation ─────────────────────────────────────────────────

  def describeRate(rm: RateModel, currency: Currency, lang: Language): String =
    val isCs        = lang == Language.Cs
    def m(x: Money) = formatMoney(x, currency, lang)
    rm match
      case RateModel.PerUnit(r)              => s"${m(r)} / ${if isCs then "ks" else "unit"}"
      case RateModel.PerSheet(r)             => s"${m(r)} / ${if isCs then "arch" else "sheet"}"
      case RateModel.PerSqMeter(r, minA)     => s"${m(r)} / m²" + minA.map(a => s" (min ${a.value} m²)").getOrElse("")
      case RateModel.PerLinearMeter(r)       => s"${m(r)} / ${if isCs then "bm" else "lin. m"}"
      case RateModel.PerPerimeterMeter(r)    => s"${m(r)} / ${if isCs then "m obvodu" else "perimeter m"}"
      case RateModel.FlatFee(a)              => s"${m(a)} ${if isCs then "paušál" else "flat"}"
      case RateModel.TieredArea(tiers, _)    => s"${if isCs then "Pásma plochy" else "Area tiers"} (${tiers.size})"
      case RateModel.ByDiscreteParam(map, _) => s"${if isCs then "Tabulka" else "Lookup table"} (${map.size})"

  def volumeCurveSummary(c: VolumeCurve, catalog: Option[ProductCatalog], lang: Language): Node =
    val isCs  = lang == Language.Cs
    val scope = List(
      c.scope.categoryId.map(id => catalog.flatMap(_.categories.get(id)).map(_.name(lang)).getOrElse(id.value)),
      c.scope.printingMethodId.map(id =>
        catalog.flatMap(_.printingMethods.get(id)).map(_.name(lang)).getOrElse(id.value)
      )
    ).flatten match
      case Nil => if isCs then "Vše" else "All products"
      case xs  => xs.mkString(" · ")
    val basis = c.basis match
      case VolumeBasis.FinishedUnits    => if isCs then "kusy" else "units"
      case VolumeBasis.TotalPressSheets => if isCs then "archy" else "sheets"
      case VolumeBasis.TotalAreaSqM     => "m²"
    div(
      rowWrap,
      span(smallText, fontWeight := "700", s"$scope ($basis):"),
      c.tiers.toList.map { t =>
        val range = s"${t.minThreshold}${t.maxThreshold.map(x => s"–$x").getOrElse("+")}"
        badge(s"$range × ${t.multiplier}", BadgeTone.Neutral)
      }
    )

  /** Read-only overview of every agreement rule, with catalog names resolved. */
  def renderSummary(a: CustomerPriceAgreement, catalog: Option[ProductCatalog], lang: Language): Node =
    val isCs                    = lang == Language.Cs
    def catName(id: CategoryId) = catalog.flatMap(_.categories.get(id)).map(_.name(lang)).getOrElse(id.value)
    def matName(id: MaterialId) = catalog.flatMap(_.materials.get(id)).map(_.name(lang)).getOrElse(id.value)
    def finName(id: FinishId)   = catalog.flatMap(_.finishes.get(id)).map(_.name(lang)).getOrElse(id.value)

    def group(title: String, items: List[Node]): Node =
      if items.isEmpty then emptyNode
      else div(stackXs, span(smallText, fontWeight := "700", title), div(rowWrap, items))

    val nothing =
      a.globalDiscount.isEmpty && a.minimumOrderOverride.isEmpty && a.categoryDiscounts.isEmpty && a.materialDiscounts.isEmpty &&
        a.finishDiscounts.isEmpty && a.fixedMaterialRates.isEmpty && a.customVolumeCurves.isEmpty

    div(
      stackSm,
      if nothing then
        span(smallText, if isCs then "Smlouva zatím nemá žádná pravidla." else "This agreement has no rules yet.")
      else emptyNode,
      group(
        if isCs then "Kategorie" else "Categories",
        a.categoryDiscounts.toList
          .sortBy((k, _) => catName(k))
          .map((k, p) => badge(s"${catName(k)}: −${p.value}%", BadgeTone.Brand))
      ),
      group(
        if isCs then "Materiály" else "Materials",
        a.materialDiscounts.toList
          .sortBy((k, _) => matName(k))
          .map((k, p) => badge(s"${matName(k)}: −${p.value}%", BadgeTone.Emerald))
      ),
      group(
        if isCs then "Zušlechtění" else "Finishes",
        a.finishDiscounts.toList
          .sortBy((k, _) => finName(k))
          .map((k, p) => badge(s"${finName(k)}: −${p.value}%", BadgeTone.Amber))
      ),
      group(
        if isCs then "Fixní sazby materiálů" else "Fixed material rates",
        a.fixedMaterialRates.toList
          .sortBy((k, _) => matName(k))
          .map((k, rm) => badge(s"${matName(k)}: ${describeRate(rm, a.currency, lang)}", BadgeTone.Neutral))
      ),
      a.customVolumeCurves match
        case Some(curves) =>
          div(
            stackXs,
            span(smallText, fontWeight := "700", if isCs then "Vlastní množstevní křivky" else "Custom volume curves"),
            curves.map(c => volumeCurveSummary(c, catalog, lang))
          )
        case None => emptyNode
    )
