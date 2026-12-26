package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.admin.pricing.AgreementForm
import mpbuilder.admin.pricing.AgreementForm.{ItemField, Mode, RateKind, Section, TargetKind}
import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.ProductCatalog
import mpbuilder.customers.CustomerView
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Button, ChoiceGroup, FormLayout, IconButton, NumberField, SelectField, TextArea}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Full B2B price agreement editor: a structured form (target, global terms, category / material /
  * finish discounts, fixed material rates) and a JSON mode covering every field of the aggregate,
  * including custom volume curves and advanced rate models the form only displays.
  */
object AgreementEditorView:

  private def customerName(c: CustomerView): String =
    c.company.map(_.legalName.value).getOrElse(s"${c.contact.firstName.value} ${c.contact.lastName.value}")

  def render(
      state: BackofficeState,
      form: AgreementForm,
      original: Option[CustomerPriceAgreement],
      lang: Language,
      onSaved: => Unit < Async,
      onCancel: => Unit < Async
  ): UI =
    given AppI18n[Language] = state.i18n
    val t                   = state.i18n.t(_: String)
    val isCs                = lang == Language.Cs
    val unit                = form.currency.raw.map(_.toString)

    def sectionBox(title: String, hint: UI)(body: UI*): UI =
      div.style(Style.column.gap(10.px).padding(14.px).rounded(12.px).bg(surface).border(1.px, Palette.border))(
        div.style(stackXs)(
          span(title).style(Style.fontSize(14.px).fontWeight(FontWeight.w700).color(ink)),
          span(hint).style(smallText)
        ),
        UI.fragment(body*)
      )

    // Aligned at the top: a message under one field must not move the others
    val rowStyle = Style.row.gap(8.px).align(Alignment.start).flexWrap(FlexWrap.wrap)

    /** The names of the catalog's items by id. */
    def names(s: Section): Signal[Seq[(String, String)]] =
      state.catalog.map { cat =>
        val all = s match
          case Section.Category => cat.toList.flatMap(_.categories.values).map(c => c.id.value -> c.name(lang))
          case Section.Material => cat.toList.flatMap(_.materials.values).map(m => m.id.value -> m.name(lang))
          case Section.Finish   => cat.toList.flatMap(_.finishes.values).map(f => f.id.value -> f.name(lang))
        all.sortBy(_._2)
      }

    def itemSelect(field: ItemField, label: String, s: Section): UI =
      val known = names(s)
      // Without a basis the longest option sets the width and the rest of the row wraps
      div.style(Style.flexGrow(1).flexBasis(180.px).minWidth(0.px))(
        SelectField
          .optional(field, label, empty = Some(label))(
            // An item that has left the catalog stays selectable
            known
              .combineLatest(field.raw)
              .map((all, chosen) => chosen.filterNot(id => all.exists(_._1 == id)).toSeq ++ all.map(_._1))
          )(id =>
            known.map(
              _.collectFirst { case (`id`, name) => s"$name · $id" }
                .getOrElse(s"$id (${if isCs then "není v katalogu" else "not in catalog"})")
            )
          )
          .hideLabel
          .small
          .ui
      )

    def removeButton(run: => Unit < Async): UI =
      IconButton(Icon.Close, t("adm-agr-remove")).small.danger.onClick(run).ui

    // ── Sections ─────────────────────────────────────────────────────────────

    val targetSection: UI =
      sectionBox(
        if isCs then "Cíl smlouvy" else "Agreement target",
        if isCs then "Smlouva pro konkrétního zákazníka má přednost před výchozí smlouvou jeho hladiny."
        else "A customer-specific agreement takes precedence over the default for the customer's tier."
      )(
        FormLayout.row(
          SelectField(form.targetKind, t("adm-agr-target-kind"))(TargetKind.values.toSeq) {
            case TargetKind.Tier     => t("adm-agr-target-tier")
            case TargetKind.Customer => t("adm-agr-target-customer")
          }.ui,
          form.targetKind.raw.render {
            case TargetKind.Tier =>
              SelectField(form.tier, t("adm-agr-tier"))(CustomerTier.values.toSeq)(_.toString).ui: UI
            case TargetKind.Customer =>
              SelectField
                .optional(form.customerPort, t("adm-agr-customer"))(
                  state.customers.map(_.sortBy(customerName).map(_.id))
                )(id =>
                  state.customers.map(
                    _.find(_.id == id).fold(id.value)(c => s"${customerName(c)} (${id.value})")
                  )
                )
                .required
                .ui: UI
          },
          SelectField(form.currency, t("adm-set-f-currency"))(Currency.values.toSeq)(_.toString).ui
        )
      )

    val globalSection: UI =
      sectionBox(
        if isCs then "Globální podmínky" else "Global terms",
        if isCs then
          "Globální sleva platí pro všechny proměnné položky, pokud ji nepřebije specifičtější sleva. Jednorázové přípravné poplatky se nezlevňují."
        else
          "The global discount applies to every variable charge unless a more specific discount overrides it. One-time setup fees are never discounted."
      )(
        FormLayout.row(
          NumberField(form.globalDiscount, t("adm-agr-global-discount")).placeholder("—").suffix("%").ui,
          NumberField(form.minimumOrder, t("adm-agr-minimum-order"))
            .placeholder(t("adm-agr-minimum-default"))
            .suffix(unit)
            .ui
        )
      )

    def discountSection(s: Section): UI =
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
      sectionBox(title, hint)(
        form
          .discounts(s)
          .render(rows =>
            UI.fragment(
              rows.map { row =>
                div.style(rowStyle)(
                  itemSelect(row.item, pick, s),
                  div.style(Style.width(130.px))(
                    NumberField(row.percent, t("adm-agr-discount")).hideLabel.small.suffix("%").ui
                  ),
                  removeButton(form.removeDiscount(s, row.key))
                )
              }*
            )
          ),
        FormLayout.actions(Button(addLabel).small.icon(Icon.Plus).onClick(form.addDiscount(s)).ui)
      )

    val fixedRatesSection: UI =
      sectionBox(
        if isCs then "Fixní sazby materiálů" else "Fixed material rates",
        unit.render(cur =>
          span(
            if isCs then s"Nahrazuje ceníkovou sazbu materiálu (v $cur); má přednost před všemi procentními slevami."
            else s"Replaces the pricelist material rate (in $cur); takes precedence over every percentage discount."
          )
        )
      )(
        form.rates.render(rows =>
          UI.fragment(
            rows.map { row =>
              div.style(rowStyle)(
                itemSelect(row.item, if isCs then "Vyberte materiál…" else "Select material…", Section.Material),
                row.special match
                  case Some(rate) =>
                    span(s"${rate.productPrefix} — ${if isCs then "upravte v režimu JSON" else "edit in JSON mode"}")
                      .style(smallText.fontWeight(FontWeight.w600))
                  case None =>
                    UI.fragment(
                      div.style(Style.width(160.px))(
                        SelectField(row.kind, t("adm-agr-rate-kind"))(RateKind.values.toSeq)(k =>
                          t(k.key)
                        ).hideLabel.small.ui
                      ),
                      div.style(Style.width(150.px))(
                        NumberField(row.amount, t("adm-agr-rate-amount")).hideLabel.small
                          .placeholder("0.00")
                          .suffix(unit)
                          .ui
                      )
                    )
                ,
                removeButton(form.removeRate(row.key))
              )
            }*
          )
        ),
        FormLayout.actions(
          Button(if isCs then "Přidat fixní sazbu" else "Add fixed rate").small
            .icon(Icon.Plus)
            .onClick(form.addRate)
            .ui
        )
      )

    val volumeSection: UI =
      sectionBox(
        if isCs then "Vlastní množstevní křivky" else "Custom volume curves",
        if isCs then "Pokud jsou nastaveny, zcela nahrazují množstevní slevy ceníku. Upravují se v režimu JSON."
        else "When set, they fully replace the pricelist volume discounts. Edit them in JSON mode."
      )(
        form.volumeCurves.combineLatest(state.catalog).render {
          case (None, _) =>
            span(if isCs then "Používají se množstevní křivky ceníku." else "Uses the pricelist volume curves.").style(
              smallText
            )
          case (Some(curves), catalog) =>
            div.style(stackSm)(
              UI.fragment(curves.map(c => volumeCurveSummary(c, catalog, lang))*),
              FormLayout.actions(
                Button(if isCs then "Vrátit na křivky ceníku" else "Revert to pricelist curves").ghost.small
                  .onClick(form.volumeCurves.set(None))
                  .ui
              )
            )
        }
      )

    val jsonSection: UI =
      div.style(stackSm)(
        span(
          if isCs then
            "Celá smlouva ve formátu API (/api/v1/backoffice/pricing/agreements). Hodnoty se ověřují stejně jako na serveru."
          else
            "The whole agreement in its API wire format (/api/v1/backoffice/pricing/agreements). Values are validated exactly like on the server."
        ).style(smallText),
        TextArea(form.json, "JSON").hideLabel.code.rows(23).ui,
        div.style(stackXs)(
          span(if isCs then "Referenční tvary hodnot" else "Value shapes")
            .style(smallText.fontWeight(FontWeight.w700)),
          UI.fragment(
            List(
              """"currency": {"CZK": {}}  ·  "target": {"TierDefault": {"tier": {"Gold": {}}}}""",
              """"categoryDiscounts": {"<category-id>": "12.5"}  (0–100 %)""",
              """"fixedMaterialRates": {"<material-id>": {"PerSheet": {"rate": "10"}}}  ·  PerUnit, PerSqMeter, PerLinearMeter, PerPerimeterMeter, FlatFee {"amount"}, TieredArea, ByDiscreteParam""",
              """"customVolumeCurves": [{"scope": {"categoryId": "<id>"}, "basis": {"FinishedUnits": {}}, "tiers": [{"minThreshold": "1", "maxThreshold": "99", "multiplier": "0.95"}]}]  ·  TotalPressSheets, TotalAreaSqM""",
              """"customVolumeCurves": null  (= pricelist curves)"""
            ).map(t => code(t).style(Style.fontSize(11.px).color(inkSecondary).fontFamily(FontFamily.Monospace)))*
          )
        )
      )

    // ── Assembly ─────────────────────────────────────────────────────────────

    form.mode.render { mode =>
      div.style(stackMd)(
        div.style(rowBetween.flexWrap(FlexWrap.wrap))(
          ChoiceGroup(
            FieldPort.of[Mode]("agreement-editor-mode", form.mode, form.switchTo),
            if isCs then "Režim editoru" else "Editor mode"
          )(Seq(Mode.Fields, Mode.Json)) {
            case Mode.Fields => if isCs then "Formulář" else "Form"
            case Mode.Json   => "JSON"
          }.segmented.hideLabel.ui,
          span(
            if isCs then "Priorita: fixní sazba > materiál / zušlechtění > kategorie > globální"
            else "Precedence: fixed rate > material / finish > category > global"
          ).style(smallText)
        ),
        FormLayout.form(form.submit(original)(onSaved))(
          mode match
            case Mode.Fields =>
              div.style(stackMd)(
                targetSection,
                globalSection,
                discountSection(Section.Category),
                discountSection(Section.Material),
                discountSection(Section.Finish),
                fixedRatesSection,
                volumeSection
              )
            case Mode.Json => jsonSection
          ,
          FormLayout.actions(
            Button(t("adm-pri-agr-create")).primary.small.submit.busy(form.form(mode).busy).ui,
            Button(t("adm-cat-cancel")).ghost.small.onClick(onCancel).ui
          )
        )
      )
    }
  end render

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
    div.style(rowWrap)(
      span(s"$scope ($basis):").style(smallText.fontWeight(FontWeight.w700)),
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
        div.style(stackXs)(
          span(title).style(smallText.fontWeight(FontWeight.w700)),
          div.style(rowWrap)(UI.fragment(items*))
        )

    val nothing =
      a.globalDiscount.isEmpty && a.minimumOrderOverride.isEmpty && a.categoryDiscounts.isEmpty && a.materialDiscounts.isEmpty &&
        a.finishDiscounts.isEmpty && a.fixedMaterialRates.isEmpty && a.customVolumeCurves.isEmpty

    div.style(stackSm)(
      if nothing then
        span(if isCs then "Smlouva zatím nemá žádná pravidla." else "This agreement has no rules yet.").style(smallText)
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
      a.customVolumeCurves match
        case Some(curves) =>
          div.style(stackXs)(
            span(if isCs then "Vlastní množstevní křivky" else "Custom volume curves")
              .style(smallText.fontWeight(FontWeight.w700)),
            UI.fragment(curves.map(c => volumeCurveSummary(c, catalog, lang))*)
          )
        case None => UI.empty
    )
