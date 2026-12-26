package mpbuilder.admin.views

import cats.effect.IO
import com.raquo.laminar.api.L.{HtmlElement, Span as _, *, given}
import mpbuilder.admin.pricing.AgreementForm
import mpbuilder.admin.pricing.AgreementForm.{DiscountRow, ItemField, Mode, RateKind, RateRow, Section, TargetKind}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.ProductCatalog
import mpbuilder.customers.CustomerView
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{Button, Controls, FormLayout, IconButton, NumberField, SelectField, TextArea}
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.shared.components.CommonComponents.*

/** Full B2B price agreement editor: a structured form (target, global terms, category / material / finish discounts,
  * fixed material rates) and a JSON mode covering every field of the aggregate, including custom volume curves and
  * advanced rate models the form only displays.
  *
  * @param original
  *   the agreement being edited; `None` creates one
  * @param onClose
  *   runs after a save and on cancel
  */
final private[admin] class AgreementEditor(
    state: BackofficeState,
    form: AgreementForm,
    original: IO[Option[CustomerPriceAgreement]],
    onClose: IO[Unit]
):
  private given AppI18n[Language] = state.i18n
  private val t                   = state.i18n.t(_: String)
  private val unit                = form.currency.raw.map(_.toString)

  /** One element for the life of the page: when the page renders again, it moves with the text being typed. */
  lazy val ui: HtmlElement =
    contents(
      form.mode
        .combineLatest(state.i18n.language)
        .render((mode, lang) => editors.getOrElseUpdate((mode, lang), editor(mode, lang)))
    )

  /** A region builds its content again on every mount, which would replace the inputs. */
  private val editors = scala.collection.mutable.Map.empty[(Mode, Language), HtmlElement]

  private def editor(mode: Mode, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      cls := "mp-stack-md",
      div(
        cls      := "mp-row-between",
        flexWrap := "wrap",
        Controls.segmented[Mode](
          Seq(Mode.Fields -> span(if isCs then "Formulář" else "Form"), Mode.Json -> span("JSON")),
          mode,
          m => form.switchTo(m),
          ariaLabel = if isCs then "Režim editoru" else "Editor mode"
        ),
        span(
          cls := "mp-small",
          if isCs then "Priorita: fixní sazba > materiál / zušlechtění > kategorie > globální"
          else "Precedence: fixed rate > material / finish > category > global"
        )
      ),
      FormLayout.form(original.flatMap(form.submit(_)(onClose)))(
        mode match
          case Mode.Fields =>
            div(
              cls := "mp-stack-md",
              targetSection(isCs),
              globalSection(isCs),
              Section.values.toList.map(discountSection(_, lang)),
              fixedRatesSection(lang),
              volumeSection(lang)
            )
          case Mode.Json => jsonSection(isCs)
        ,
        FormLayout.actions(
          Button(t("adm-pri-agr-create"))(_.primary, _.small, _.submit, _.busy <-- form.form(mode).busy),
          Button(t("adm-cat-cancel"))(_.ghost, _.small, onClick.run(onClose))
        )
      )
    )

  // ── Small building blocks ──────────────────────────────────────────────────

  private def sectionBox(title: String, hint: UI)(body: UI*): UI =
    div(
      flexDirection.column,
      gap             := "10px",
      padding         := "14px",
      borderRadius    := "12px",
      backgroundColor := surface,
      border          := s"1px solid ${Palette.borderDefault}",
      div(
        cls := "mp-stack-xs",
        span(fontSize := "14px", fontWeight := ("700"), color := ink, title),
        span(cls      := "mp-small", hint)
      ),
      body
    )

  /** Aligned at the top: a message under one field must not move the others. */
  private def rowBox(content: UI*): HtmlElement =
    div(flexDirection.row, gap := "8px", alignItems := "flex-start", flexWrap := "wrap", content)

  /** The names of the catalog's items by id. */
  private def names(s: Section, lang: Language): Signal[Seq[(String, String)]] =
    state.catalog.map { cat =>
      val all = s match
        case Section.Category => cat.toList.flatMap(_.categories.values).map(c => c.id.value -> c.name(lang))
        case Section.Material => cat.toList.flatMap(_.materials.values).map(m => m.id.value -> m.name(lang))
        case Section.Finish   => cat.toList.flatMap(_.finishes.values).map(f => f.id.value -> f.name(lang))
      all.sortBy(_._2)
    }

  private def itemSelect(field: ItemField, label: String, s: Section, lang: Language): UI =
    val known   = names(s, lang)
    val missing = if lang == Language.Cs then "není v katalogu" else "not in catalog"
    // Without a basis the longest option sets the width and the rest of the row wraps
    div(
      flex     := "1 1 180px",
      minWidth := "0px",
      SelectField.optional(field, label, empty = Some(label))(
        // An item that has left the catalog stays selectable
        known
          .combineLatest(field.raw)
          .map((all, chosen) => chosen.filterNot(id => all.exists(_._1 == id)).toSeq ++ all.map(_._1)),
        id => known.map(_.collectFirst { case (`id`, name) => s"$name · $id" }.getOrElse(s"$id ($missing)"))
      )(_.hideLabel, _.small)
    )

  private def removeButton(run: IO[Unit]): UI =
    IconButton(Icon.Close, t("adm-agr-remove"))(_.small, _.danger, onClick.run(run))

  // ── Sections ───────────────────────────────────────────────────────────────

  private def targetSection(isCs: Boolean): UI =
    sectionBox(
      if isCs then "Cíl smlouvy" else "Agreement target",
      if isCs then "Smlouva pro konkrétního zákazníka má přednost před výchozí smlouvou jeho hladiny."
      else "A customer-specific agreement takes precedence over the default for the customer's tier."
    )(
      FormLayout.row(
        SelectField(form.targetKind, t("adm-agr-target-kind"))(
          TargetKind.values.toSeq,
          {
            case TargetKind.Tier     => t("adm-agr-target-tier")
            case TargetKind.Customer => t("adm-agr-target-customer")
          }
        )(),
        form.targetKind.raw.render {
          case TargetKind.Tier     => SelectField(form.tier, t("adm-agr-tier"))(CustomerTier.values.toSeq, _.toString)()
          case TargetKind.Customer =>
            SelectField.optional(form.customerPort, t("adm-agr-customer"))(
              state.customers.map(_.sortBy(AgreementEditor.customerName).map(_.id)),
              id =>
                state.customers.map(
                  _.find(_.id == id).fold(id.value)(c => s"${AgreementEditor.customerName(c)} (${id.value})")
                )
            )(_.required)
        },
        SelectField(form.currency, t("adm-set-f-currency"))(Currency.values.toSeq, _.toString)()
      )
    )

  private def globalSection(isCs: Boolean): UI =
    sectionBox(
      if isCs then "Globální podmínky" else "Global terms",
      if isCs then
        "Globální sleva platí pro všechny proměnné položky, pokud ji nepřebije specifičtější sleva. Jednorázové přípravné poplatky se nezlevňují."
      else
        "The global discount applies to every variable charge unless a more specific discount overrides it. One-time setup fees are never discounted."
    )(
      FormLayout.row(
        NumberField(form.globalDiscount, t("adm-agr-global-discount"))(_.placeholder := "—", _.suffix := "%"),
        NumberField(form.minimumOrder, t("adm-agr-minimum-order"))(
          _.placeholder <-- t("adm-agr-minimum-default"),
          _.suffix <-- unit
        )
      )
    )

  private def discountSection(s: Section, lang: Language): UI =
    val isCs                          = lang == Language.Cs
    val (title, hint, addLabel, pick) = s match
      case Section.Category =>
        (
          if isCs then "Slevy na kategorie produktů" else "Product category discounts",
          if isCs then "Přebíjí globální slevu pro všechny položky produktu v dané kategorii."
          else "Overrides the global discount for every charge of products in that category.",
          if isCs then "Přidat kategorii" else "Add category",
          if isCs then "Vyberte kategorii…" else "Select category…"
        )
      case Section.Material =>
        (
          if isCs then "Slevy na materiály" else "Material discounts",
          if isCs then "Přebíjí slevu kategorie i globální slevu u ceny materiálu."
          else "Overrides category and global discounts on the material charge.",
          if isCs then "Přidat materiál" else "Add material",
          if isCs then "Vyberte materiál…" else "Select material…"
        )
      case Section.Finish =>
        (
          if isCs then "Slevy na zušlechtění" else "Finish discounts",
          if isCs then "Přebíjí slevu kategorie i globální slevu u ceny zušlechtění."
          else "Overrides category and global discounts on the finish charge.",
          if isCs then "Přidat zušlechtění" else "Add finish",
          if isCs then "Vyberte zušlechtění…" else "Select finish…"
        )
    def row(r: DiscountRow): HtmlElement = rowBox(
      itemSelect(r.item, pick, s, lang),
      div(width := "130px", NumberField(r.percent, t("adm-agr-discount"))(_.hideLabel, _.small, _.suffix := "%")),
      removeButton(form.removeDiscount(s, r.key))
    )
    sectionBox(title, hint)(
      children <-- form.discounts(s).signal.split(_.key)((_, r, _) => row(r)),
      FormLayout.actions(Button(addLabel)(_.small, _.icon := Icon.Plus, onClick.run(form.addDiscount(s))))
    )

  private def fixedRatesSection(lang: Language): UI =
    val isCs                         = lang == Language.Cs
    def row(r: RateRow): HtmlElement = rowBox(
      itemSelect(r.item, if isCs then "Vyberte materiál…" else "Select material…", Section.Material, lang),
      r.special match
        case Some(rate) =>
          span(
            cls        := "mp-small",
            fontWeight := ("600"),
            s"${rate.productPrefix} — ${if isCs then "upravte v režimu JSON" else "edit in JSON mode"}"
          )
        case None =>
          UI.fragment(
            div(
              width := "160px",
              SelectField(r.kind, t("adm-agr-rate-kind"))(RateKind.values.toSeq, k => t(k.key))(_.hideLabel, _.small)
            ),
            div(
              width := "150px",
              NumberField(r.amount, t("adm-agr-rate-amount"))(
                _.hideLabel,
                _.small,
                _.placeholder := "0.00",
                _.suffix <-- unit
              )
            )
          )
      ,
      removeButton(form.removeRate(r.key))
    )
    sectionBox(
      if isCs then "Fixní sazby materiálů" else "Fixed material rates",
      unit.map(cur =>
        if isCs then s"Nahrazuje ceníkovou sazbu materiálu (v $cur); má přednost před všemi procentními slevami."
        else s"Replaces the pricelist material rate (in $cur); takes precedence over every percentage discount."
      )
    )(
      children <-- form.rates.signal.split(_.key)((_, r, _) => row(r)),
      FormLayout.actions(
        Button(if isCs then "Přidat fixní sazbu" else "Add fixed rate")(
          _.small,
          _.icon := Icon.Plus,
          onClick.run(form.addRate)
        )
      )
    )

  private def volumeSection(lang: Language): UI =
    val isCs = lang == Language.Cs
    sectionBox(
      if isCs then "Vlastní množstevní křivky" else "Custom volume curves",
      if isCs then "Pokud jsou nastaveny, zcela nahrazují množstevní slevy ceníku. Upravují se v režimu JSON."
      else "When set, they fully replace the pricelist volume discounts. Edit them in JSON mode."
    )(
      form.volumeCurves.combineLatest(state.catalog).render {
        case (None, _) =>
          span(
            cls := "mp-small",
            if isCs then "Používají se množstevní křivky ceníku." else "Uses the pricelist volume curves."
          )
        case (Some(curves), catalog) =>
          div(
            cls := "mp-stack-sm",
            curves.map(AgreementEditor.volumeCurveSummary(_, catalog, lang)),
            FormLayout.actions(
              Button(if isCs then "Vrátit na křivky ceníku" else "Revert to pricelist curves")(
                _.ghost,
                _.small,
                onClick.run(form.volumeCurves.set(None))
              )
            )
          )
      }
    )

  private def jsonSection(isCs: Boolean): UI =
    div(
      cls := "mp-stack-sm",
      span(
        cls := "mp-small",
        if isCs then
          "Celá smlouva ve formátu API (/api/v1/backoffice/pricing/agreements). Hodnoty se ověřují stejně jako na serveru."
        else
          "The whole agreement in its API wire format (/api/v1/backoffice/pricing/agreements). Values are validated exactly like on the server."
      ),
      TextArea(form.json, "JSON")(_.hideLabel, _.code, _.rows := 23),
      div(
        cls := "mp-stack-xs",
        span(cls := "mp-small", fontWeight := ("700"), if isCs then "Referenční tvary hodnot" else "Value shapes"),
        List(
          """"currency": {"CZK": {}}  ·  "target": {"TierDefault": {"tier": {"Gold": {}}}}""",
          """"categoryDiscounts": {"<category-id>": "12.5"}  (0–100 %)""",
          """"fixedMaterialRates": {"<material-id>": {"PerSheet": {"rate": "10"}}}  ·  PerUnit, PerSqMeter, PerLinearMeter, PerPerimeterMeter, FlatFee {"amount"}, TieredArea, ByDiscreteParam""",
          """"customVolumeCurves": [{"scope": {"categoryId": "<id>"}, "basis": {"FinishedUnits": {}}, "tiers": [{"minThreshold": "1", "maxThreshold": "99", "multiplier": "0.95"}]}]  ·  TotalPressSheets, TotalAreaSqM""",
          """"customVolumeCurves": null  (= pricelist curves)"""
        ).map(text => code(fontSize := "11px", color := inkSecondary, fontFamily := monoStack, text))
      )
    )
end AgreementEditor

private[admin] object AgreementEditor:

  private def customerName(c: CustomerView): String =
    c.company.map(_.legalName.value).getOrElse(s"${c.contact.firstName.value} ${c.contact.lastName.value}")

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

  def volumeCurveSummary(c: VolumeCurve, catalog: Option[ProductCatalog], lang: Language): UI =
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
      cls := "mp-row-wrap",
      span(cls := "mp-small", fontWeight := ("700"), s"$scope ($basis):"),
      UI.fragment(c.tiers.toList.map { t =>
        val range = s"${t.minThreshold}${t.maxThreshold.map(x => s"–$x").getOrElse("+")}"
        badge(s"$range × ${t.multiplier}", BadgeTone.Neutral)
      }*)
    )

  /** Read-only overview of every agreement rule, with catalog names resolved. */
  def renderSummary(a: CustomerPriceAgreement, catalog: Option[ProductCatalog], lang: Language): UI =
    val isCs                    = lang == Language.Cs
    def catName(id: CategoryId) = catalog.flatMap(_.categories.get(id)).map(_.name(lang)).getOrElse(id.value)
    def matName(id: MaterialId) = catalog.flatMap(_.materials.get(id)).map(_.name(lang)).getOrElse(id.value)
    def finName(id: FinishId)   = catalog.flatMap(_.finishes.get(id)).map(_.name(lang)).getOrElse(id.value)

    def group(title: String, items: List[UI]): UI =
      if items.isEmpty then UI.empty
      else
        div(
          cls := "mp-stack-xs",
          span(cls := "mp-small", fontWeight := ("700"), title),
          div(cls  := "mp-row-wrap", UI.fragment(items*))
        )

    val nothing =
      a.globalDiscount.isEmpty && a.minimumOrderOverride.isEmpty && a.categoryDiscounts.isEmpty && a.materialDiscounts.isEmpty &&
        a.finishDiscounts.isEmpty && a.fixedMaterialRates.isEmpty && a.customVolumeCurves.isEmpty

    div(
      cls := "mp-stack-sm",
      if nothing then
        span(
          cls := "mp-small",
          if isCs then "Smlouva zatím nemá žádná pravidla." else "This agreement has no rules yet."
        )
      else UI.empty,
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
      (a.customVolumeCurves match
        case Some(curves) =>
          div(
            cls := "mp-stack-xs",
            span(
              cls        := "mp-small",
              fontWeight := ("700"),
              if isCs then "Vlastní množstevní křivky" else "Custom volume curves"
            ),
            UI.fragment(curves.map(c => volumeCurveSummary(c, catalog, lang))*)
          )
        case None => UI.empty
      )
    )
