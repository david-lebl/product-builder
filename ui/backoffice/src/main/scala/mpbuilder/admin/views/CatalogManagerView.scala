package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{DataTable, TabBar}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Tabbed Catalog & Capabilities Manager:
  *   - Underline `TabBar` across all 6 catalog facets
  *   - Universal `DataTable` on every tab with search, quick filters, sorting, pagination,
  *     and full expandable row detail with Manager/Admin availability toggles
  */
object CatalogManagerView:

  private enum Tab:
    case Categories, Materials, Finishes, Methods, Rules, Showcases

  private def availabilityBadge(enabled: Boolean, isCs: Boolean): UI =
    badge(
      if enabled then (if isCs then "Aktivní" else "Enabled")
      else (if isCs then "Neaktivní"
            else "Disabled"),
      if enabled then BadgeTone.Emerald else BadgeTone.Rose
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
      onToggle: () => IO[Unit]
  ): UI =
    if !canManage then UI.empty
    else
      button(
        cls := (if enabled then "mp-btn mp-btn-danger mp-btn-sm" else "mp-btn mp-btn-primary mp-btn-sm"),
        onClick.run(onToggle()),
        if enabled then state.i18n.t("adm-cat-disable") else state.i18n.t("adm-cat-enable")
      )

  def render(state: BackofficeState): IO[UI] =
    for
      tabRef   <- Ref.init[Tab](Tab.Categories)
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
          TabBar.TabItem(Tab.Categories, if isCs then "Kategorie" else "Categories", catOpt.map(_.categories.size)),
          TabBar.TabItem(Tab.Materials, if isCs then "Materiály" else "Materials", catOpt.map(_.materials.size)),
          TabBar.TabItem(Tab.Finishes, if isCs then "Zušlechtění" else "Finishes", catOpt.map(_.finishes.size)),
          TabBar.TabItem(
            Tab.Methods,
            if isCs then "Tiskové metody" else "Print Methods",
            catOpt.map(_.printingMethods.size)
          ),
          TabBar.TabItem(Tab.Rules, if isCs then "Pravidla" else "Rules", rulesOpt.map(_.rules.size)),
          TabBar.TabItem(Tab.Showcases, if isCs then "Výloha e-shopu" else "Showcase", catOpt.map(_.showcases.size))
        )

        div(
          cls   := "mp-stack-md",
          width := "100%", // Header
          div(
            cls      := "mp-row-between",
            flexWrap := "wrap",
            div(
              cls := "mp-stack-xs",
              h1(
                margin     := "0px",
                fontSize   := "24px",
                fontWeight := ("800"),
                color      := ink,
                state.i18n.t("adm-cat-title")
              ),
              p(cls := "mp-muted", margin := "0px", state.i18n.t("adm-cat-subtitle"))
            ),
            div(
              cls := "mp-row-sm",
              catOpt.map(c => badge(s"Catalog v${c.version.value}", BadgeTone.Brand)).getOrElse(UI.empty),
              rulesOpt.map(r => badge(s"Ruleset v${r.version.value}", BadgeTone.Neutral)).getOrElse(UI.empty)
            )
          ),
          div(
            padding         := "10px 14px",
            borderRadius    := "10px",
            backgroundColor := surfaceAlt,
            border          := s"1px solid ${Palette.borderDefault}",
            fontSize        := "12px",
            color           := inkSecondary,
            state.i18n.t("adm-cat-inspect-note")
          ), // Underline TabBar
          TabBar.render[Tab](
            items = tabs,
            active = activeTab,
            onSelect = t => tabRef.set(t)
          ),
          ( // Tab Content
            (catOpt, activeTab) match
              case (None, _) =>
                div(
                  cls := "mp-card",
                  span(
                    cls := "mp-muted",
                    if isCs then "Načítání katalogu..."
                    else "Loading catalog..."
                  )
                )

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
        )
      }

  private def renderCategoriesTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: Ref[DataTable.State[CategoryId]],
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
          div(
            flexDirection.column,
            gap := "2px",
            span(fontWeight := ("700"), color := ink, pc.name(lang)),
            span(cls        := "mp-small", pc.id.value)
          )
      ),
      availabilityColumn[ProductCategory](_.enabled, isCs),
      DataTable.Column[ProductCategory](
        id = "components",
        header = if isCs then "Komponenty" else "Components",
        numericSortKey = Some(pc => BigDecimal(pc.components.size)),
        alignRight = true,
        cell = pc => badge(s"${pc.components.size}", BadgeTone.Neutral)
      ),
      DataTable.Column[ProductCategory](
        id = "presets",
        header = if isCs then "Šablony" else "Presets",
        numericSortKey = Some(pc => BigDecimal(pc.presets.size)),
        alignRight = true,
        cell = pc => badge(s"${pc.presets.size}", BadgeTone.Brand)
      ),
      DataTable.Column[ProductCategory](
        id = "methods",
        header = if isCs then "Tiskové metody" else "Print Methods",
        numericSortKey = Some(pc => BigDecimal(pc.allowedPrintingMethodIds.size)),
        alignRight = true,
        cell = pc => span(cls := "mp-small", pc.allowedPrintingMethodIds.size.toString)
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
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, pc.name(lang)),
              availabilityToggleButton(
                state = state,
                enabled = pc.enabled,
                canManage = canManage,
                onToggle = () => state.upsertCategory(pc.copy(enabled = !pc.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(pc.enabled, isCs),
              badge(pc.id.value, BadgeTone.Neutral),
              badge(s"${pc.components.size} ${if isCs then "komp." else "comp."}", BadgeTone.Brand),
              badge(s"${pc.presets.size} ${if isCs then "šablon" else "presets"}", BadgeTone.Emerald)
            ),
            span(cls := "mp-small", s"EN: ${pc.name(Language.En)} · CS: ${pc.name(Language.Cs)}")
          ),
          div(
            cls := "mp-stack-xs",
            span(cls := "mp-label", if isCs then "Komponenty" else "Component Templates"),
            UI.fragment(
              pc.components.toList.map { comp =>
                div(
                  flexDirection.column,
                  gap             := "4px",
                  padding         := "10px",
                  borderRadius    := "8px",
                  backgroundColor := surface,
                  border          := s"1px solid ${Palette.borderDefault}",
                  div(
                    cls := "mp-row-wrap",
                    span(fontWeight := ("700"), color := ink, s"${comp.key.value} (${comp.label(lang)})"),
                    if comp.required then badge(if isCs then "Povinná" else "Required", BadgeTone.Brand)
                    else badge(if isCs then "Volitelná" else "Optional", BadgeTone.Neutral),
                    if comp.printable then badge(if isCs then "Tisknutelná" else "Printable", BadgeTone.Emerald)
                    else UI.empty
                  ),
                  span(
                    cls := "mp-small",
                    s"${if isCs then "Povolené materiály" else "Allowed Materials"} (${comp.allowedMaterialIds.size}): ${comp.allowedMaterialIds.map(_.value).toList.sorted.mkString(", ")}"
                  ),
                  span(
                    cls := "mp-small",
                    s"${if isCs then "Povolená zušlechtění" else "Allowed Finishes"} (${comp.allowedFinishIds.size}): ${comp.allowedFinishIds.map(_.value).toList.sorted.mkString(", ")}"
                  )
                )
              }*
            )
          ),
          if pc.presets.nonEmpty then
            div(
              cls := "mp-stack-xs",
              span(cls := "mp-label", if isCs then "Přednastavené šablony (Presets)" else "Product Presets"),
              div(
                cls := "mp-row-wrap",
                pc.presets.map { pr =>
                  badge(s"${pr.name(lang)} (${pr.id.value})", BadgeTone.Brand)
                }
              )
            )
          else UI.empty,
          div(
            cls := "mp-row-wrap",
            span(
              cls        := "mp-small",
              fontWeight := ("700"),
              if isCs then "Povolené tiskové metody:" else "Allowed Print Methods:"
            ),
            UI.fragment(
              pc.allowedPrintingMethodIds.toList.sortBy(_.value).map(id => badge(id.value, BadgeTone.Neutral))*
            )
          )
        )
      },
      emptyMessage = if isCs then "Žádné kategorie neodpovídají filtru." else "No categories match the current filter.",
      locale = Languages.toLocale(lang)
    )

  private def renderMaterialsTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: Ref[DataTable.State[MaterialId]],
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
          div(
            flexDirection.column,
            gap := "2px",
            span(fontWeight := ("700"), color := ink, m.name(lang)),
            span(cls        := "mp-small", m.id.value)
          )
      ),
      availabilityColumn[Material](_.enabled, isCs),
      DataTable.Column[Material](
        id = "family",
        header = if isCs then "Skupina" else "Family",
        sortKey = Some(_.family.toString),
        cell = m => badge(m.family.toString, BadgeTone.Brand)
      ),
      DataTable.Column[Material](
        id = "weight",
        header = if isCs then "Gramáž / Tloušťka" else "Weight / Thickness",
        numericSortKey = Some(m => BigDecimal(m.weight.grammageGsm.getOrElse(0))),
        cell = m => badge(formatMaterialWeight(m.weight), BadgeTone.Emerald)
      ),
      DataTable.Column[Material](
        id = "coating",
        header = if isCs then "Povrch" else "Surface Coating",
        sortKey = Some(_.surfaceCoating.toString),
        cell = m => span(cls := "mp-small", m.surfaceCoating.toString)
      ),
      DataTable.Column[Material](
        id = "formats",
        header = if isCs then "Formáty" else "Stock Formats",
        numericSortKey = Some(m => BigDecimal(m.stockFormats.size)),
        alignRight = true,
        cell = m => span(cls := "mp-small", m.stockFormats.size.toString)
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
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, m.name(lang)),
              availabilityToggleButton(
                state = state,
                enabled = m.enabled,
                canManage = canManage,
                onToggle = () => state.upsertMaterial(m.copy(enabled = !m.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(m.enabled, isCs),
              badge(m.id.value, BadgeTone.Neutral),
              badge(m.family.toString, BadgeTone.Brand),
              badge(formatMaterialWeight(m.weight), BadgeTone.Emerald),
              badge(m.surfaceCoating.toString, BadgeTone.Neutral)
            ),
            span(cls := "mp-small", s"EN: ${m.name(Language.En)} · CS: ${m.name(Language.Cs)}")
          ),
          div(
            cls := "mp-row-wrap",
            span(cls := "mp-small", fontWeight := ("700"), if isCs then "Vlastnosti:" else "Properties:"),
            UI.fragment(m.properties.toList.sortBy(_.toString).map(p => badge(p.toString, BadgeTone.Neutral))*)
          ),
          div(
            cls := "mp-stack-xs",
            span(cls := "mp-label", if isCs then "Dostupné formáty archů / rolí" else "Available Stock Formats"),
            UI.fragment(
              m.stockFormats.toList.map { sf =>
                div(
                  padding         := "6px 10px",
                  borderRadius    := "8px",
                  backgroundColor := surface,
                  border          := s"1px solid ${Palette.borderDefault}",
                  fontSize        := "12px",
                  color           := inkSecondary,
                  sf.toString
                )
              }*
            )
          )
        )
      },
      emptyMessage = if isCs then "Žádné materiály neodpovídají filtru." else "No materials match the current filter.",
      locale = Languages.toLocale(lang)
    )

  private def renderFinishesTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: Ref[DataTable.State[FinishId]],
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
          div(
            flexDirection.column,
            gap := "2px",
            span(fontWeight := ("700"), color := ink, f.name(lang)),
            span(cls        := "mp-small", f.id.value)
          )
      ),
      availabilityColumn[Finish](_.enabled, isCs),
      DataTable.Column[Finish](
        id = "type",
        header = if isCs then "Typ" else "Finish Type",
        sortKey = Some(_.finishType.toString),
        cell = f => badge(f.finishType.toString, BadgeTone.Brand)
      ),
      DataTable.Column[Finish](
        id = "category",
        header = if isCs then "Kategorie" else "Category",
        sortKey = Some(_.finishType.category.toString),
        cell = f => badge(finishCategoryLabel(f.finishType.category, lang), BadgeTone.Neutral)
      ),
      DataTable.Column[Finish](
        id = "sidePolicy",
        header = if isCs then "Strany" else "Side Policy",
        sortKey = Some(_.sidePolicy.toString),
        cell = f => span(cls := "mp-small", f.sidePolicy.toString)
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
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, f.name(lang)),
              availabilityToggleButton(
                state = state,
                enabled = f.enabled,
                canManage = canManage,
                onToggle = () => state.upsertFinish(f.copy(enabled = !f.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(f.enabled, isCs),
              badge(f.id.value, BadgeTone.Neutral),
              badge(f.finishType.toString, BadgeTone.Brand),
              badge(finishCategoryLabel(f.finishType.category, lang), BadgeTone.Neutral)
            ),
            span(cls := "mp-small", s"EN: ${f.name(Language.En)} · CS: ${f.name(Language.Cs)}")
          ),
          div(
            cls := "mp-stack-xs",
            span(
              fontSize := "13px",
              color    := ink,
              s"${if isCs then "Pravidlo stran" else "Side Policy"}: ${f.sidePolicy}"
            )
          )
        )
      },
      emptyMessage = if isCs then "Žádná zušlechtění neodpovídají filtru." else "No finishes match the current filter.",
      locale = Languages.toLocale(lang)
    )

  private def renderMethodsTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: Ref[DataTable.State[PrintingMethodId]],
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
          div(
            flexDirection.column,
            gap := "2px",
            span(fontWeight := ("700"), color := ink, pm.name(lang)),
            span(cls        := "mp-small", pm.id.value)
          )
      ),
      availabilityColumn[PrintingMethod](_.enabled, isCs),
      DataTable.Column[PrintingMethod](
        id = "process",
        header = if isCs then "Technologie" else "Process Type",
        sortKey = Some(_.processType.toString),
        cell = pm => badge(pm.processType.toString, BadgeTone.Brand)
      ),
      DataTable.Column[PrintingMethod](
        id = "duplex",
        header = if isCs then "Oboustranný tisk" else "Duplex",
        sortKey = Some(pm => if pm.supportsDoubleSided then "Duplex" else "Simplex"),
        cell = pm =>
          if pm.supportsDoubleSided then badge("Duplex", BadgeTone.Emerald)
          else badge("Simplex", BadgeTone.Amber)
      ),
      DataTable.Column[PrintingMethod](
        id = "colors",
        header = if isCs then "Max barev / stranu" else "Max Colors / Side",
        numericSortKey = Some(pm => BigDecimal(pm.maxColorsPerSide.getOrElse(0))),
        alignRight = true,
        cell = pm => span(cls := "mp-small", pm.maxColorsPerSide.map(_.toString).getOrElse("∞"))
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
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, pm.name(lang)),
              availabilityToggleButton(
                state = state,
                enabled = pm.enabled,
                canManage = canManage,
                onToggle = () => state.upsertPrintingMethod(pm.copy(enabled = !pm.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(pm.enabled, isCs),
              badge(pm.id.value, BadgeTone.Neutral),
              badge(pm.processType.toString, BadgeTone.Brand),
              if pm.supportsDoubleSided then badge("Duplex Supported", BadgeTone.Emerald)
              else badge("Single-Sided Only", BadgeTone.Amber),
              pm.maxColorsPerSide.map(c => badge(s"Max $c colors/side", BadgeTone.Neutral)).getOrElse(UI.empty)
            ),
            span(cls := "mp-small", s"EN: ${pm.name(Language.En)} · CS: ${pm.name(Language.Cs)}")
          )
        )
      },
      emptyMessage =
        if isCs then "Žádné tiskové metody neodpovídají filtru." else "No print methods match the current filter.",
      locale = Languages.toLocale(lang)
    )

  private def renderRulesTable(
      state: BackofficeState,
      rules: List[CompatibilityRule],
      tableState: Ref[DataTable.State[RuleId]],
      canManage: Boolean,
      lang: Language
  ): UI =
    val isCs = lang == Language.Cs

    val columns = List(
      DataTable.Column[CompatibilityRule](
        id = "id",
        header = if isCs then "ID pravidla" else "Rule ID",
        sortKey = Some(_.id.value),
        cell = r => span(fontWeight := ("700"), color := ink, r.id.value)
      ),
      availabilityColumn[CompatibilityRule](_.enabled, isCs),
      DataTable.Column[CompatibilityRule](
        id = "severity",
        header = if isCs then "Závažnost" else "Severity",
        sortKey = Some(_.severity.toString),
        cell =
          r => badge(r.severity.toString, if r.severity == RuleSeverity.Error then BadgeTone.Rose else BadgeTone.Amber)
      ),
      DataTable.Column[CompatibilityRule](
        id = "scope",
        header = if isCs then "Rozsah" else "Scope",
        sortKey = Some(_.scope.toString),
        cell = r => badge(r.scope.toString, BadgeTone.Neutral)
      ),
      DataTable.Column[CompatibilityRule](
        id = "reason",
        header = if isCs then "Důvod / Zpráva" else "Reason",
        sortKey = Some(_.reason(lang)),
        cell = r => span(fontSize := "12px", color := inkSecondary, r.reason(lang))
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
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, r.id.value),
              availabilityToggleButton(
                state = state,
                enabled = r.enabled,
                canManage = canManage,
                onToggle = () => state.upsertRule(r.copy(enabled = !r.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(r.enabled, isCs),
              badge(r.severity.toString, if r.severity == RuleSeverity.Error then BadgeTone.Rose else BadgeTone.Amber),
              badge(r.scope.toString, BadgeTone.Neutral)
            )
          ),
          if !r.enabled then
            div(
              padding         := "8px 12px",
              borderRadius    := "8px",
              backgroundColor := amberSoft,
              border          := s"1px solid ${amberBorder}",
              fontSize        := "12px",
              color           := amberInk,
              state.i18n.t("adm-cat-rule-disabled-hint")
            )
          else UI.empty,
          div(
            cls := "mp-stack-xs",
            span(fontSize := "13px", color := ink, s"EN: ${r.reason(Language.En)}"),
            span(cls      := "mp-small", s"CS: ${r.reason(Language.Cs)}")
          ),
          div(
            padding         := "10px 12px",
            borderRadius    := "8px",
            backgroundColor := surface,
            border          := s"1px solid ${Palette.borderDefault}",
            fontSize        := "12px",
            color           := inkSecondary,
            s"WHEN: ${r.when}  ⟹  MUST HOLD: ${r.mustHold}"
          )
        )
      },
      emptyMessage =
        if isCs then "Žádná pravidla neodpovídají filtru." else "No compatibility rules match the current filter.",
      locale = Languages.toLocale(lang)
    )

  private def renderShowcasesTable(
      state: BackofficeState,
      cat: ProductCatalog,
      tableState: Ref[DataTable.State[CategoryId]],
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
        cell = sc => badge(s"#${sc.sortOrder}", BadgeTone.Neutral)
      ),
      DataTable.Column[ShowcaseListing](
        id = "category",
        header = if isCs then "Produkt" else "Product",
        sortKey = Some(catName),
        cell = sc =>
          div(
            flexDirection.column,
            gap := "2px",
            span(fontWeight := ("700"), color := ink, catName(sc)),
            span(cls        := "mp-small", sc.categoryId.value)
          )
      ),
      availabilityColumn[ShowcaseListing](_.enabled, isCs),
      DataTable.Column[ShowcaseListing](
        id = "group",
        header = if isCs then "Sekce" else "Group",
        sortKey = Some(sc => catalogGroupLabel(sc.group, lang)),
        cell = sc => badge(catalogGroupLabel(sc.group, lang), BadgeTone.Brand)
      ),
      DataTable.Column[ShowcaseListing](
        id = "tagline",
        header = if isCs then "Podtitulek" else "Tagline",
        sortKey = Some(_.tagline(lang)),
        cell = sc => span(fontSize := "12px", color := inkSecondary, sc.tagline(lang))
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
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, catName(sc)),
              availabilityToggleButton(
                state = state,
                enabled = sc.enabled,
                canManage = canManage,
                onToggle = () => state.upsertShowcaseListing(sc.copy(enabled = !sc.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(sc.enabled, isCs),
              badge(s"#${sc.sortOrder}", BadgeTone.Neutral),
              badge(catalogGroupLabel(sc.group, lang), BadgeTone.Brand),
              badge(sc.categoryId.value, BadgeTone.Neutral)
            )
          ),
          if parentDisabled then
            div(
              padding         := "8px 12px",
              borderRadius    := "8px",
              backgroundColor := amberSoft,
              border          := s"1px solid ${amberBorder}",
              fontSize        := "12px",
              color           := amberInk,
              state.i18n.t("adm-cat-category-disabled-hint")
            )
          else UI.empty,
          div(
            cls := "mp-stack-xs",
            span(fontSize := "13px", fontWeight := ("600"), color := ink, s"Tagline EN: ${sc.tagline(Language.En)}"),
            span(cls      := "mp-small", s"Tagline CS: ${sc.tagline(Language.Cs)}"),
            p(
              margin     := "4px 0px 0px 0px",
              fontSize   := "13px",
              color      := inkSecondary,
              lineHeight := "1.5",
              sc.detailedDescription(lang)
            )
          )
        )
      },
      emptyMessage =
        if isCs then "Žádné karty výlohy neodpovídají filtru." else "No showcase listings match the current filter.",
      locale = Languages.toLocale(lang)
    )
