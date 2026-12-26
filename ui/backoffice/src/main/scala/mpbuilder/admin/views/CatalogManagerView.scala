package mpbuilder.admin.views

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Alert, Badge, Button, ButtonTone, Card, DataTable, TabItem, Tabs, Tone}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Tabbed Catalog & Capabilities Manager:
  *   - `Tabs` across all 6 catalog facets
  *   - Universal `DataTable` on every tab with search, quick filters, sorting, pagination,
  *     and full expandable row detail with Manager/Admin availability toggles
  */
object CatalogManagerView:

  private enum Tab:
    case Categories, Materials, Finishes, Methods, Rules, Showcases

  private def availabilityBadge(enabled: Boolean, isCs: Boolean): UI =
    Badge(
      if enabled then (if isCs then "Aktivní" else "Enabled")
      else (if isCs then "Neaktivní"
            else "Disabled"),
      if enabled then Tone.Success else Tone.Danger
    )

  private def availabilityColumn[T](enabledOf: T => Boolean, isCs: Boolean): DataTable.Column[T] =
    DataTable.Column[T](
      id = "status",
      header = if isCs then "Stav" else "Status",
      sortKey = Some(item => if enabledOf(item) then "0-enabled" else "1-disabled"),
      cell = item => availabilityBadge(enabledOf(item), isCs)
    )

  private def availabilityFilter[T](enabledOf: T => Boolean, isCs: Boolean): DataTable.FilterGroup[T] =
    DataTable.FilterGroup[T](
      id = "availability",
      label = if isCs then "Dostupnost" else "Availability",
      options = List(
        DataTable.FilterOption("enabled", if isCs then "Aktivní" else "Enabled", enabledOf),
        DataTable.FilterOption("disabled", if isCs then "Neaktivní" else "Disabled", item => !enabledOf(item))
      )
    )

  private def availabilityToggleButton(
      state: BackofficeState,
      enabled: Boolean,
      canManage: Boolean,
      onToggle: () => Unit < Async
  ): UI =
    if !canManage then UI.empty
    else
      Button(state.i18n.t(if enabled then "adm-cat-disable" else "adm-cat-enable")).small
        .tone(if enabled then ButtonTone.Danger else ButtonTone.Primary)
        .onClick(onToggle())
        .ui

  def render(state: BackofficeState): UI < Sync =
    for
      tabRef   <- Signal.initRef[Tab](Tab.Categories)
      catTable <- DataTable
        .makeState[CategoryId](defaultSort = Some(DataTable.SortSpec("name", ascending = true)), pageSize = 10)
      matTable <- DataTable
        .makeState[MaterialId](defaultSort = Some(DataTable.SortSpec("name", ascending = true)), pageSize = 10)
      finTable <- DataTable
        .makeState[FinishId](defaultSort = Some(DataTable.SortSpec("name", ascending = true)), pageSize = 10)
      pmTable <- DataTable
        .makeState[PrintingMethodId](defaultSort = Some(DataTable.SortSpec("name", ascending = true)), pageSize = 10)
      ruleTable <- DataTable
        .makeState[RuleId](defaultSort = Some(DataTable.SortSpec("id", ascending = true)), pageSize = 10)
      scTable <- DataTable
        .makeState[CategoryId](defaultSort = Some(DataTable.SortSpec("sortOrder", ascending = true)), pageSize = 25)
    yield
      val combined =
        tabRef
          .combineLatest(state.catalog)
          .combineLatest(state.ruleset)
          .combineLatest(state.auth)
          .combineLatest(state.i18n.language)

      combined.render { case ((((activeTab, catOpt), rulesOpt), authOpt), lang) =>
        val isCs      = lang == Language.Cs
        val canManage = state.canManage(authOpt)

        val tabs = List(
          TabItem(Tab.Categories, if isCs then "Kategorie" else "Categories", catOpt.map(_.categories.size)),
          TabItem(Tab.Materials, if isCs then "Materiály" else "Materials", catOpt.map(_.materials.size)),
          TabItem(Tab.Finishes, if isCs then "Zušlechtění" else "Finishes", catOpt.map(_.finishes.size)),
          TabItem(
            Tab.Methods,
            if isCs then "Tiskové metody" else "Print Methods",
            catOpt.map(_.printingMethods.size)
          ),
          TabItem(Tab.Rules, if isCs then "Pravidla" else "Rules", rulesOpt.map(_.rules.size)),
          TabItem(Tab.Showcases, if isCs then "Výloha e-shopu" else "Showcase", catOpt.map(_.showcases.size))
        )

        div.style(stackMd.width(100.pct))(
          // Header
          div.style(rowBetween.flexWrap(FlexWrap.wrap))(
            div.style(stackXs)(
              h1(state.i18n.t("adm-cat-title"))
                .style(Style.margin(0.px).fontSize(24.px).fontWeight(FontWeight.w800).color(ink)),
              p(state.i18n.t("adm-cat-subtitle")).style(mutedText.margin(0.px))
            ),
            div.style(rowSm)(
              catOpt.map(c => Badge(s"Catalog v${c.version.value}", Tone.Brand)).getOrElse(UI.empty),
              rulesOpt.map(r => Badge(s"Ruleset v${r.version.value}", Tone.Neutral)).getOrElse(UI.empty)
            )
          ),

          div.style(
            Style
              .padding(10.px, 14.px)
              .rounded(10.px)
              .bg(surfaceAlt)
              .border(1.px, Palette.border)
              .fontSize(12.px)
              .color(inkSecondary)
          )(
            state.i18n.t("adm-cat-inspect-note")
          ),

          Tabs("adm-catalog-tabs", state.i18n.t("adm-cat-title"), activeTab, tabRef.set)(tabs)
            .panel(
              (catOpt, activeTab) match
                case (None, _) =>
                  Card
                    .plain(span(if isCs then "Načítání katalogu..."
                    else "Loading catalog...").style(mutedText))
                    .ui

                case (Some(cat), Tab.Categories) =>
                  renderCategoriesTable(state, cat, catTable, canManage, lang)

                case (Some(cat), Tab.Materials) =>
                  renderMaterialsTable(state, cat, matTable, canManage, lang)

                case (Some(cat), Tab.Finishes) =>
                  renderFinishesTable(state, cat, finTable, canManage, lang)

                case (Some(cat), Tab.Methods) =>
                  renderMethodsTable(state, cat, pmTable, canManage, lang)

                case (Some(_), Tab.Rules) =>
                  renderRulesTable(state, rulesOpt.map(_.rules).getOrElse(Nil), ruleTable, canManage, lang)

                case (Some(cat), Tab.Showcases) =>
                  renderShowcasesTable(state, cat, scTable, canManage, lang)
            )
            .ui
        )
      }

  private def renderCategoriesTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: SignalRef[DataTable.State[CategoryId]],
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs = lang == Language.Cs
    val rows = cat.categories.values.toList

    val columns = List(
      DataTable.Column[ProductCategory](
        id = "name",
        header = if isCs then "Kategorie" else "Category",
        sortKey = Some(_.name(lang)),
        cell = pc =>
          div.style(Style.column.gap(2.px))(
            span(pc.name(lang)).style(Style.fontWeight(FontWeight.w700).color(ink)),
            span(pc.id.value).style(smallText)
          )
      ),
      availabilityColumn[ProductCategory](_.enabled, isCs),
      DataTable.Column[ProductCategory](
        id = "components",
        header = if isCs then "Komponenty" else "Components",
        numericSortKey = Some(pc => BigDecimal(pc.components.size)),
        alignRight = true,
        cell = pc => Badge(s"${pc.components.size}", Tone.Neutral)
      ),
      DataTable.Column[ProductCategory](
        id = "presets",
        header = if isCs then "Šablony" else "Presets",
        numericSortKey = Some(pc => BigDecimal(pc.presets.size)),
        alignRight = true,
        cell = pc => Badge(s"${pc.presets.size}", Tone.Brand)
      ),
      DataTable.Column[ProductCategory](
        id = "methods",
        header = if isCs then "Tiskové metody" else "Print Methods",
        numericSortKey = Some(pc => BigDecimal(pc.allowedPrintingMethodIds.size)),
        alignRight = true,
        cell = pc => span(pc.allowedPrintingMethodIds.size.toString).style(smallText)
      )
    )

    val filters = List(
      availabilityFilter[ProductCategory](_.enabled, isCs),
      DataTable.FilterGroup[ProductCategory](
        id = "presets",
        label = if isCs then "Šablony" else "Presets",
        options = List(
          DataTable.FilterOption("hasPresets", if isCs then "Se šablonami" else "With Presets", _.presets.nonEmpty),
          DataTable.FilterOption(
            "multiComp",
            if isCs then "Vícekomponentní" else "Multi-Component",
            _.components.size > 1
          )
        )
      )
    )

    DataTable.render[ProductCategory, CategoryId](
      tableId = "catalog.categories",
      title = Some(span(if isCs then "Kategorie produktů" else "Product Categories")),
      rows = rows,
      rowKey = _.id,
      columns = columns,
      state = tableState,
      searchPlaceholder = if isCs then "Hledat kategorii nebo ID..." else "Search category name or ID...",
      matchesSearch = (pc, q) =>
        pc.id.value.toLowerCase.contains(q) ||
          pc.name(Language.En).toLowerCase.contains(q) ||
          pc.name(Language.Cs).toLowerCase.contains(q),
      filterGroups = filters,
      detailTitle = Some(pc => pc.name(lang)),
      renderDetail = Some { pc =>
        div.style(stackMd)(
          div.cssClass("mp-detail-head")(
            div.cssClass("mp-detail-head-row")(
              h3(pc.name(lang)).style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
              availabilityToggleButton(
                state = state,
                enabled = pc.enabled,
                canManage = canManage,
                onToggle = () => state.upsertCategory(pc.copy(enabled = !pc.enabled))
              )
            ),
            div.cssClass("mp-detail-tags-row")(
              availabilityBadge(pc.enabled, isCs),
              Badge(pc.id.value, Tone.Neutral),
              Badge(s"${pc.components.size} ${if isCs then "komp." else "comp."}", Tone.Brand),
              Badge(s"${pc.presets.size} ${if isCs then "šablon" else "presets"}", Tone.Success)
            ),
            span(s"EN: ${pc.name(Language.En)} · CS: ${pc.name(Language.Cs)}").style(smallText)
          ),
          div.style(stackXs)(
            span(if isCs then "Komponenty" else "Component Templates").style(labelStyle),
            UI.fragment(
              pc.components.toList.map { comp =>
                div.style(Style.column.gap(4.px).padding(10.px).rounded(8.px).bg(surface).border(1.px, Palette.border))(
                  div.style(rowWrap)(
                    span(s"${comp.key.value} (${comp.label(lang)})")
                      .style(Style.fontWeight(FontWeight.w700).color(ink)),
                    if comp.required then Badge(if isCs then "Povinná" else "Required", Tone.Brand)
                    else Badge(if isCs then "Volitelná" else "Optional", Tone.Neutral),
                    if comp.printable then Badge(if isCs then "Tisknutelná" else "Printable", Tone.Success)
                    else UI.empty
                  ),
                  span(
                    s"${if isCs then "Povolené materiály" else "Allowed Materials"} (${comp.allowedMaterialIds.size}): ${comp.allowedMaterialIds.map(_.value).toList.sorted.mkString(", ")}"
                  ).style(smallText),
                  span(
                    s"${if isCs then "Povolená zušlechtění" else "Allowed Finishes"} (${comp.allowedFinishIds.size}): ${comp.allowedFinishIds.map(_.value).toList.sorted.mkString(", ")}"
                  ).style(smallText)
                )
              }*
            )
          ),
          if pc.presets.nonEmpty then
            div.style(stackXs)(
              span(if isCs then "Přednastavené šablony (Presets)" else "Product Presets").style(labelStyle),
              div.style(rowWrap)(
                pc.presets.map { pr =>
                  Badge(s"${pr.name(lang)} (${pr.id.value})", Tone.Brand)
                }*
              )
            )
          else UI.empty,
          div.style(rowWrap)(
            span(if isCs then "Povolené tiskové metody:" else "Allowed Print Methods:")
              .style(smallText.fontWeight(FontWeight.w700)),
            UI.fragment(
              pc.allowedPrintingMethodIds.toList.sortBy(_.value).map(id => Badge(id.value, Tone.Neutral))*
            )
          )
        )
      },
      emptyMessage = if isCs then "Žádné kategorie neodpovídají filtru." else "No categories match the current filter."
    )(using state.i18n)

  private def renderMaterialsTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: SignalRef[DataTable.State[MaterialId]],
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs = lang == Language.Cs
    val rows = cat.materials.values.toList

    val columns = List(
      DataTable.Column[Material](
        id = "name",
        header = if isCs then "Materiál" else "Material",
        sortKey = Some(_.name(lang)),
        cell = m =>
          div.style(Style.column.gap(2.px))(
            span(m.name(lang)).style(Style.fontWeight(FontWeight.w700).color(ink)),
            span(m.id.value).style(smallText)
          )
      ),
      availabilityColumn[Material](_.enabled, isCs),
      DataTable.Column[Material](
        id = "family",
        header = if isCs then "Skupina" else "Family",
        sortKey = Some(_.family.toString),
        cell = m => Badge(m.family.toString, Tone.Brand)
      ),
      DataTable.Column[Material](
        id = "weight",
        header = if isCs then "Gramáž / Tloušťka" else "Weight / Thickness",
        numericSortKey = Some(m => BigDecimal(m.weight.grammageGsm.getOrElse(0))),
        cell = m => Badge(formatMaterialWeight(m.weight), Tone.Success)
      ),
      DataTable.Column[Material](
        id = "coating",
        header = if isCs then "Povrch" else "Surface Coating",
        sortKey = Some(_.surfaceCoating.toString),
        cell = m => span(m.surfaceCoating.toString).style(smallText)
      ),
      DataTable.Column[Material](
        id = "formats",
        header = if isCs then "Formáty" else "Stock Formats",
        numericSortKey = Some(m => BigDecimal(m.stockFormats.size)),
        alignRight = true,
        cell = m => span(m.stockFormats.size.toString).style(smallText)
      )
    )

    val filters = List(
      availabilityFilter[Material](_.enabled, isCs),
      DataTable.FilterGroup[Material](
        id = "family",
        label = if isCs then "Skupina" else "Family",
        options = MaterialFamily.values.toList.map(f => DataTable.FilterOption(f.toString, f.toString, _.family == f))
      )
    )

    DataTable.render[Material, MaterialId](
      tableId = "catalog.materials",
      title = Some(span(if isCs then "Materiály a substráty" else "Materials & Substrates")),
      rows = rows,
      rowKey = _.id,
      columns = columns,
      state = tableState,
      searchPlaceholder =
        if isCs then "Hledat materiál, ID nebo vlastnost..." else "Search material name, ID, or property...",
      matchesSearch = (m, q) =>
        m.id.value.toLowerCase.contains(q) ||
          m.name(Language.En).toLowerCase.contains(q) ||
          m.name(Language.Cs).toLowerCase.contains(q) ||
          m.family.toString.toLowerCase.contains(q) ||
          m.surfaceCoating.toString.toLowerCase.contains(q),
      filterGroups = filters,
      detailTitle = Some(m => m.name(lang)),
      renderDetail = Some { m =>
        div.style(stackMd)(
          div.cssClass("mp-detail-head")(
            div.cssClass("mp-detail-head-row")(
              h3(m.name(lang)).style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
              availabilityToggleButton(
                state = state,
                enabled = m.enabled,
                canManage = canManage,
                onToggle = () => state.upsertMaterial(m.copy(enabled = !m.enabled))
              )
            ),
            div.cssClass("mp-detail-tags-row")(
              availabilityBadge(m.enabled, isCs),
              Badge(m.id.value, Tone.Neutral),
              Badge(m.family.toString, Tone.Brand),
              Badge(formatMaterialWeight(m.weight), Tone.Success),
              Badge(m.surfaceCoating.toString, Tone.Neutral)
            ),
            span(s"EN: ${m.name(Language.En)} · CS: ${m.name(Language.Cs)}").style(smallText)
          ),
          div.style(rowWrap)(
            span(if isCs then "Vlastnosti:" else "Properties:").style(smallText.fontWeight(FontWeight.w700)),
            UI.fragment(m.properties.toList.sortBy(_.toString).map(p => Badge(p.toString, Tone.Neutral))*)
          ),
          div.style(stackXs)(
            span(if isCs then "Dostupné formáty archů / rolí" else "Available Stock Formats").style(labelStyle),
            UI.fragment(
              m.stockFormats.toList.map { sf =>
                div.style(
                  Style
                    .padding(6.px, 10.px)
                    .rounded(8.px)
                    .bg(surface)
                    .border(1.px, Palette.border)
                    .fontSize(12.px)
                    .color(inkSecondary)
                )(
                  sf.toString
                )
              }*
            )
          )
        )
      },
      emptyMessage = if isCs then "Žádné materiály neodpovídají filtru." else "No materials match the current filter."
    )(using state.i18n)

  private def renderFinishesTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: SignalRef[DataTable.State[FinishId]],
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs = lang == Language.Cs
    val rows = cat.finishes.values.toList

    val columns = List(
      DataTable.Column[Finish](
        id = "name",
        header = if isCs then "Zušlechtění" else "Finish",
        sortKey = Some(_.name(lang)),
        cell = f =>
          div.style(Style.column.gap(2.px))(
            span(f.name(lang)).style(Style.fontWeight(FontWeight.w700).color(ink)),
            span(f.id.value).style(smallText)
          )
      ),
      availabilityColumn[Finish](_.enabled, isCs),
      DataTable.Column[Finish](
        id = "type",
        header = if isCs then "Typ" else "Finish Type",
        sortKey = Some(_.finishType.toString),
        cell = f => Badge(f.finishType.toString, Tone.Brand)
      ),
      DataTable.Column[Finish](
        id = "category",
        header = if isCs then "Kategorie" else "Category",
        sortKey = Some(_.finishType.category.toString),
        cell = f => Badge(finishCategoryLabel(f.finishType.category, lang), Tone.Neutral)
      ),
      DataTable.Column[Finish](
        id = "sidePolicy",
        header = if isCs then "Strany" else "Side Policy",
        sortKey = Some(_.sidePolicy.toString),
        cell = f => span(f.sidePolicy.toString).style(smallText)
      )
    )

    val filters = List(
      availabilityFilter[Finish](_.enabled, isCs),
      DataTable.FilterGroup[Finish](
        id = "category",
        label = if isCs then "Kategorie" else "Category",
        options = FinishCategory.values.toList.map(fc =>
          DataTable.FilterOption(fc.toString, finishCategoryLabel(fc, lang), _.finishType.category == fc)
        )
      )
    )

    DataTable.render[Finish, FinishId](
      tableId = "catalog.finishes",
      title = Some(span(if isCs then "Zušlechtění" else "Finishes")),
      rows = rows,
      rowKey = _.id,
      columns = columns,
      state = tableState,
      searchPlaceholder = if isCs then "Hledat zušlechtění nebo ID..." else "Search finish name, ID, or type...",
      matchesSearch = (f, q) =>
        f.id.value.toLowerCase.contains(q) ||
          f.name(Language.En).toLowerCase.contains(q) ||
          f.name(Language.Cs).toLowerCase.contains(q) ||
          f.finishType.toString.toLowerCase.contains(q),
      filterGroups = filters,
      detailTitle = Some(f => f.name(lang)),
      renderDetail = Some { f =>
        div.style(stackMd)(
          div.cssClass("mp-detail-head")(
            div.cssClass("mp-detail-head-row")(
              h3(f.name(lang)).style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
              availabilityToggleButton(
                state = state,
                enabled = f.enabled,
                canManage = canManage,
                onToggle = () => state.upsertFinish(f.copy(enabled = !f.enabled))
              )
            ),
            div.cssClass("mp-detail-tags-row")(
              availabilityBadge(f.enabled, isCs),
              Badge(f.id.value, Tone.Neutral),
              Badge(f.finishType.toString, Tone.Brand),
              Badge(finishCategoryLabel(f.finishType.category, lang), Tone.Neutral)
            ),
            span(s"EN: ${f.name(Language.En)} · CS: ${f.name(Language.Cs)}").style(smallText)
          ),
          div.style(stackXs)(
            span(s"${if isCs then "Pravidlo stran" else "Side Policy"}: ${f.sidePolicy}")
              .style(Style.fontSize(13.px).color(ink))
          )
        )
      },
      emptyMessage = if isCs then "Žádná zušlechtění neodpovídají filtru." else "No finishes match the current filter."
    )(using state.i18n)

  private def renderMethodsTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: SignalRef[DataTable.State[PrintingMethodId]],
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs = lang == Language.Cs
    val rows = cat.printingMethods.values.toList

    val columns = List(
      DataTable.Column[PrintingMethod](
        id = "name",
        header = if isCs then "Tisková metoda" else "Print Method",
        sortKey = Some(_.name(lang)),
        cell = pm =>
          div.style(Style.column.gap(2.px))(
            span(pm.name(lang)).style(Style.fontWeight(FontWeight.w700).color(ink)),
            span(pm.id.value).style(smallText)
          )
      ),
      availabilityColumn[PrintingMethod](_.enabled, isCs),
      DataTable.Column[PrintingMethod](
        id = "process",
        header = if isCs then "Technologie" else "Process Type",
        sortKey = Some(_.processType.toString),
        cell = pm => Badge(pm.processType.toString, Tone.Brand)
      ),
      DataTable.Column[PrintingMethod](
        id = "duplex",
        header = if isCs then "Oboustranný tisk" else "Duplex",
        sortKey = Some(pm => if pm.supportsDoubleSided then "Duplex" else "Simplex"),
        cell = pm =>
          if pm.supportsDoubleSided then Badge("Duplex", Tone.Success)
          else Badge("Simplex", Tone.Warning)
      ),
      DataTable.Column[PrintingMethod](
        id = "colors",
        header = if isCs then "Max barev / stranu" else "Max Colors / Side",
        numericSortKey = Some(pm => BigDecimal(pm.maxColorsPerSide.getOrElse(0))),
        alignRight = true,
        cell = pm => span(pm.maxColorsPerSide.map(_.toString).getOrElse("∞")).style(smallText)
      )
    )

    val filters = List(
      availabilityFilter[PrintingMethod](_.enabled, isCs),
      DataTable.FilterGroup[PrintingMethod](
        id = "process",
        label = if isCs then "Technologie" else "Process",
        options = PrintingProcessType.values.toList.map(pt =>
          DataTable.FilterOption(pt.toString, pt.toString, _.processType == pt)
        )
      ),
      DataTable.FilterGroup[PrintingMethod](
        id = "duplex",
        label = if isCs then "Strany" else "Siding",
        options = List(
          DataTable.FilterOption("duplex", "Duplex", _.supportsDoubleSided),
          DataTable.FilterOption("simplex", "Simplex", !_.supportsDoubleSided)
        )
      )
    )

    DataTable.render[PrintingMethod, PrintingMethodId](
      tableId = "catalog.printingMethods",
      title = Some(span(if isCs then "Tiskové metody" else "Print Methods")),
      rows = rows,
      rowKey = _.id,
      columns = columns,
      state = tableState,
      searchPlaceholder =
        if isCs then "Hledat tiskovou metodu nebo technologii..." else "Search print method or process...",
      matchesSearch = (pm, q) =>
        pm.id.value.toLowerCase.contains(q) ||
          pm.name(Language.En).toLowerCase.contains(q) ||
          pm.name(Language.Cs).toLowerCase.contains(q) ||
          pm.processType.toString.toLowerCase.contains(q),
      filterGroups = filters,
      detailTitle = Some(pm => pm.name(lang)),
      renderDetail = Some { pm =>
        div.style(stackMd)(
          div.cssClass("mp-detail-head")(
            div.cssClass("mp-detail-head-row")(
              h3(pm.name(lang)).style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
              availabilityToggleButton(
                state = state,
                enabled = pm.enabled,
                canManage = canManage,
                onToggle = () => state.upsertPrintingMethod(pm.copy(enabled = !pm.enabled))
              )
            ),
            div.cssClass("mp-detail-tags-row")(
              availabilityBadge(pm.enabled, isCs),
              Badge(pm.id.value, Tone.Neutral),
              Badge(pm.processType.toString, Tone.Brand),
              if pm.supportsDoubleSided then Badge("Duplex Supported", Tone.Success)
              else Badge("Single-Sided Only", Tone.Warning),
              pm.maxColorsPerSide.map(c => Badge(s"Max $c colors/side", Tone.Neutral)).getOrElse(UI.empty)
            ),
            span(s"EN: ${pm.name(Language.En)} · CS: ${pm.name(Language.Cs)}").style(smallText)
          )
        )
      },
      emptyMessage =
        if isCs then "Žádné tiskové metody neodpovídají filtru." else "No print methods match the current filter."
    )(using state.i18n)

  private def renderRulesTable(
      state: BackofficeState,
      rules: List[CompatibilityRule],
      tableState: SignalRef[DataTable.State[RuleId]],
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs = lang == Language.Cs

    val columns = List(
      DataTable.Column[CompatibilityRule](
        id = "id",
        header = if isCs then "ID pravidla" else "Rule ID",
        sortKey = Some(_.id.value),
        cell = r => span(r.id.value).style(Style.fontWeight(FontWeight.w700).color(ink))
      ),
      availabilityColumn[CompatibilityRule](_.enabled, isCs),
      DataTable.Column[CompatibilityRule](
        id = "severity",
        header = if isCs then "Závažnost" else "Severity",
        sortKey = Some(_.severity.toString),
        cell = r => Badge(r.severity.toString, if r.severity == RuleSeverity.Error then Tone.Danger else Tone.Warning)
      ),
      DataTable.Column[CompatibilityRule](
        id = "scope",
        header = if isCs then "Rozsah" else "Scope",
        sortKey = Some(_.scope.toString),
        cell = r => Badge(r.scope.toString, Tone.Neutral)
      ),
      DataTable.Column[CompatibilityRule](
        id = "reason",
        header = if isCs then "Důvod / Zpráva" else "Reason",
        sortKey = Some(_.reason(lang)),
        cell = r => span(r.reason(lang)).style(Style.fontSize(12.px).color(inkSecondary))
      )
    )

    val filters = List(
      availabilityFilter[CompatibilityRule](_.enabled, isCs),
      DataTable.FilterGroup[CompatibilityRule](
        id = "severity",
        label = if isCs then "Závažnost" else "Severity",
        options = RuleSeverity.values.toList.map(s => DataTable.FilterOption(s.toString, s.toString, _.severity == s))
      )
    )

    DataTable.render[CompatibilityRule, RuleId](
      tableId = "catalog.rules",
      title = Some(span(if isCs then "Pravidla kompatibility" else "Compatibility Rules")),
      rows = rules,
      rowKey = _.id,
      columns = columns,
      state = tableState,
      searchPlaceholder = if isCs then "Hledat pravidlo nebo důvod..." else "Search rule ID, scope, or reason...",
      matchesSearch = (r, q) =>
        r.id.value.toLowerCase.contains(q) ||
          r.reason(Language.En).toLowerCase.contains(q) ||
          r.reason(Language.Cs).toLowerCase.contains(q) ||
          r.scope.toString.toLowerCase.contains(q),
      filterGroups = filters,
      detailTitle = Some(r => r.id.value),
      renderDetail = Some { r =>
        div.style(stackMd)(
          div.cssClass("mp-detail-head")(
            div.cssClass("mp-detail-head-row")(
              h3(r.id.value).style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
              availabilityToggleButton(
                state = state,
                enabled = r.enabled,
                canManage = canManage,
                onToggle = () => state.upsertRule(r.copy(enabled = !r.enabled))
              )
            ),
            div.cssClass("mp-detail-tags-row")(
              availabilityBadge(r.enabled, isCs),
              Badge(r.severity.toString, if r.severity == RuleSeverity.Error then Tone.Danger else Tone.Warning),
              Badge(r.scope.toString, Tone.Neutral)
            )
          ),
          if !r.enabled then Alert(state.i18n.t("adm-cat-rule-disabled-hint")).warning.small.ui
          else UI.empty,
          div.style(stackXs)(
            span(s"EN: ${r.reason(Language.En)}").style(Style.fontSize(13.px).color(ink)),
            span(s"CS: ${r.reason(Language.Cs)}").style(smallText)
          ),
          div.style(
            Style
              .padding(10.px, 12.px)
              .rounded(8.px)
              .bg(surface)
              .border(1.px, Palette.border)
              .fontSize(12.px)
              .color(inkSecondary)
          )(
            s"WHEN: ${r.when}  ⟹  MUST HOLD: ${r.mustHold}"
          )
        )
      },
      emptyMessage =
        if isCs then "Žádná pravidla neodpovídají filtru." else "No compatibility rules match the current filter."
    )(using state.i18n)

  private def renderShowcasesTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: SignalRef[DataTable.State[CategoryId]],
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs = lang == Language.Cs
    val rows = cat.showcases.values.toList

    def catName(sc: ShowcaseListing): String =
      cat.categories.get(sc.categoryId).map(_.name(lang)).getOrElse(sc.categoryId.value)

    val columns = List(
      DataTable.Column[ShowcaseListing](
        id = "sortOrder",
        header = "#",
        numericSortKey = Some(sc => BigDecimal(sc.sortOrder)),
        cell = sc => Badge(s"#${sc.sortOrder}", Tone.Neutral)
      ),
      DataTable.Column[ShowcaseListing](
        id = "category",
        header = if isCs then "Produkt" else "Product",
        sortKey = Some(catName),
        cell = sc =>
          div.style(Style.column.gap(2.px))(
            span(catName(sc)).style(Style.fontWeight(FontWeight.w700).color(ink)),
            span(sc.categoryId.value).style(smallText)
          )
      ),
      availabilityColumn[ShowcaseListing](_.enabled, isCs),
      DataTable.Column[ShowcaseListing](
        id = "group",
        header = if isCs then "Sekce" else "Group",
        sortKey = Some(sc => catalogGroupLabel(sc.group, lang)),
        cell = sc => Badge(catalogGroupLabel(sc.group, lang), Tone.Brand)
      ),
      DataTable.Column[ShowcaseListing](
        id = "tagline",
        header = if isCs then "Podtitulek" else "Tagline",
        sortKey = Some(_.tagline(lang)),
        cell = sc => span(sc.tagline(lang)).style(Style.fontSize(12.px).color(inkSecondary))
      )
    )

    val filters = List(
      availabilityFilter[ShowcaseListing](_.enabled, isCs),
      DataTable.FilterGroup[ShowcaseListing](
        id = "group",
        label = if isCs then "Sekce výlohy" else "Catalog Group",
        options = CatalogGroup.values.toList.map(g =>
          DataTable.FilterOption(g.toString, catalogGroupLabel(g, lang), _.group == g)
        )
      )
    )

    DataTable.render[ShowcaseListing, CategoryId](
      tableId = "catalog.showcase",
      title = Some(span(if isCs then "Výloha e-shopu" else "Storefront Showcase")),
      rows = rows,
      rowKey = _.categoryId,
      columns = columns,
      state = tableState,
      searchPlaceholder =
        if isCs then "Hledat produkt, sekci nebo popis..." else "Search product, group, or tagline...",
      matchesSearch = (sc, q) =>
        catName(sc).toLowerCase.contains(q) ||
          sc.categoryId.value.toLowerCase.contains(q) ||
          sc.tagline(Language.En).toLowerCase.contains(q) ||
          sc.tagline(Language.Cs).toLowerCase.contains(q),
      filterGroups = filters,
      detailTitle = Some(catName),
      renderDetail = Some { sc =>
        val parentDisabled = cat.categories.get(sc.categoryId).exists(!_.enabled)
        div.style(stackMd)(
          div.cssClass("mp-detail-head")(
            div.cssClass("mp-detail-head-row")(
              h3(catName(sc)).style(Style.margin(0.px).fontSize(17.px).fontWeight(FontWeight.w800).color(ink)),
              availabilityToggleButton(
                state = state,
                enabled = sc.enabled,
                canManage = canManage,
                onToggle = () => state.upsertShowcaseListing(sc.copy(enabled = !sc.enabled))
              )
            ),
            div.cssClass("mp-detail-tags-row")(
              availabilityBadge(sc.enabled, isCs),
              Badge(s"#${sc.sortOrder}", Tone.Neutral),
              Badge(catalogGroupLabel(sc.group, lang), Tone.Brand),
              Badge(sc.categoryId.value, Tone.Neutral)
            )
          ),
          if parentDisabled then Alert(state.i18n.t("adm-cat-category-disabled-hint")).warning.small.ui
          else UI.empty,
          div.style(stackXs)(
            span(s"Tagline EN: ${sc.tagline(Language.En)}")
              .style(Style.fontSize(13.px).fontWeight(FontWeight.w600).color(ink)),
            span(s"Tagline CS: ${sc.tagline(Language.Cs)}").style(smallText),
            p(sc.detailedDescription(lang))
              .style(Style.margin(4.px, 0.px, 0.px, 0.px).fontSize(13.px).color(inkSecondary).lineHeight(1.5))
          )
        )
      },
      emptyMessage =
        if isCs then "Žádné karty výlohy neodpovídají filtru." else "No showcase listings match the current filter."
    )(using state.i18n)
