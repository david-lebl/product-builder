package mpbuilder.admin.views

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Button as _, Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{
  Alert,
  Badge,
  Button,
  ButtonTone,
  Card,
  ConfirmDialog,
  DataTable,
  Fact,
  Facts,
  TableSort,
  TableState,
  Tabs,
  Tone
}
import mpbuilder.ui.kit.form.FieldPort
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

    def key: String = s"adm-cat-tab-${toString.toLowerCase}"

  private val tabsId = "adm-cat-tab"

  private def availabilityBadge(enabled: Boolean, isCs: Boolean): UI =
    Badge(if enabled then (if isCs then "Aktivní" else "Enabled")
    else (if isCs then "Neaktivní"
          else "Disabled"))(_.tone := (if enabled then Tone.Success else Tone.Danger))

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

  /** What disabling changes for customers, in words. */
  private enum Disabling(val titleKey: String, val messageKey: String):
    case Item extends Disabling("adm-cat-disable-title", "adm-cat-disable-item")
    case Rule extends Disabling("adm-cat-disable-rule-title", "adm-cat-disable-rule")

  /** Disabling changes the live shop, so it asks first; enabling does not. */
  private def availabilityToggleButton(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      name: String,
      enabled: Boolean,
      canManage: Boolean,
      onToggle: UIO[Unit],
      disabling: Disabling = Disabling.Item
  ): UI =
    val t = state.i18n.t(_: String)
    if !canManage then UI.empty
    else if enabled then
      val confirmDisable = dialog.open(
        ConfirmDialog.Config(
          title = t(disabling.titleKey),
          message = state.i18n.t(disabling.messageKey, Map("name" -> name)),
          confirmLabel = t("adm-cat-disable"),
          cancelLabel = t("adm-cat-cancel"),
          tone = ButtonTone.Danger,
          onConfirm = _ => onToggle
        )
      )
      Button(t("adm-cat-disable"))(_.danger, _.small, onClick.run(confirmDisable))
    else Button(t("adm-cat-enable"))(_.primary, _.small, onClick.run(onToggle))

  def render(state: BackofficeState): UIO[UI] =
    for
      dialog    <- ConfirmDialog.Handle.make
      tabRef    <- VarRef.make[Tab](Tab.Categories)
      catTable  <- TableState.init[CategoryId](sort = Some(TableSort("name", ascending = true)), pageSize = 10)
      matTable  <- TableState.init[MaterialId](sort = Some(TableSort("name", ascending = true)), pageSize = 10)
      finTable  <- TableState.init[FinishId](sort = Some(TableSort("name", ascending = true)), pageSize = 10)
      pmTable   <- TableState.init[PrintingMethodId](sort = Some(TableSort("name", ascending = true)), pageSize = 10)
      ruleTable <- TableState.init[RuleId](sort = Some(TableSort("id", ascending = true)), pageSize = 10)
      scTable   <- TableState.init[CategoryId](sort = Some(TableSort("sortOrder", ascending = true)), pageSize = 25)
    yield
      val combined =
        tabRef
          .combineLatest(state.catalog)
          .combineLatest(state.ruleset)
          .combineLatest(state.auth)
          .combineLatest(state.i18n.language)

      // In its own region: the search and the selected row of a table are kept by its `TableState`
      val content: UI =
        combined.render { case ((((activeTab, catOpt), rulesOpt), authOpt), lang) =>
          val canManage = state.canManage(authOpt)

          (catOpt, activeTab) match
            case (None, _) =>
              LoadingViews.list(state.i18n.t("adm-loading-catalog"))

            case (Some(cat), Tab.Categories) =>
              renderCategoriesTable(state, dialog, cat, catTable, canManage, lang)

            case (Some(cat), Tab.Materials) =>
              renderMaterialsTable(state, dialog, cat, matTable, canManage, lang)

            case (Some(cat), Tab.Finishes) =>
              renderFinishesTable(state, dialog, cat, finTable, canManage, lang)

            case (Some(cat), Tab.Methods) =>
              renderMethodsTable(state, dialog, cat, pmTable, canManage, lang)

            case (Some(_), Tab.Rules) =>
              renderRulesTable(state, dialog, rulesOpt.map(_.rules).getOrElse(Nil), ruleTable, canManage, lang)

            case (Some(cat), Tab.Showcases) =>
              renderShowcasesTable(state, dialog, cat, scTable, canManage, lang)
        }

      val t = state.i18n.t(_: String)

      def count(tab: Tab): Signal[Option[Int]] =
        def ofCatalog(size: ProductCatalog => Int) = state.catalog.mapDistinct(_.map(size))
        tab match
          case Tab.Categories => ofCatalog(_.categories.size)
          case Tab.Materials  => ofCatalog(_.materials.size)
          case Tab.Finishes   => ofCatalog(_.finishes.size)
          case Tab.Methods    => ofCatalog(_.printingMethods.size)
          case Tab.Rules      => state.ruleset.mapDistinct(_.map(_.rules.size))
          case Tab.Showcases  => ofCatalog(_.showcases.size)

      div(
        cls   := "mp-stack-md",
        width := "100%",
        div(
          cls      := "mp-row-between",
          flexWrap := "wrap",
          div(
            cls := "mp-stack-xs",
            h1(margin := "0px", fontSize    := "24px", fontWeight := "800", color := ink, t("adm-cat-title")),
            p(cls     := "mp-muted", margin := "0px", t("adm-cat-subtitle"))
          ),
          div(
            cls := "mp-row-sm",
            state.catalog
              .mapDistinct(_.map(_.version.value))
              .render(_.map(v => Badge(s"Catalog v$v")(_.tone := Tone.Info))),
            state.ruleset.mapDistinct(_.map(_.version.value)).render(_.map(v => Badge(s"Ruleset v$v")()))
          )
        ),
        Alert(Tone.Neutral, t("adm-cat-inspect-note"))(_.text <-- t("adm-cat-inspect-future"))(using state.i18n),
        Tabs(FieldPort.over(tabsId, tabRef), t("adm-cat-title"))(Tab.values.toSeq, tab => t(tab.key))(_.count(count)),
        div(Tabs.panel(tabsId), content),
        dialog.render(using state.i18n)
      )

  private def ids(all: Set[String]): String =
    if all.isEmpty then "—" else all.toList.sorted.mkString(", ")

  private def renderCategoriesTable(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      cat: ProductCatalog,
      tableState: VarRef[TableState[CategoryId]],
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
        cell = pc => Badge(s"${pc.components.size}")()
      ),
      DataTable.Column[ProductCategory](
        id = "presets",
        header = if isCs then "Šablony" else "Presets",
        numericSortKey = Some(pc => BigDecimal(pc.presets.size)),
        alignRight = true,
        cell = pc => Badge(s"${pc.presets.size}")(_.tone := Tone.Info)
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

    DataTable("catalog.categories", rows)(_.id, columns, tableState)(
      _.title(if isCs then "Kategorie produktů" else "Product Categories"),
      _.search(if isCs then "Hledat kategorii nebo ID..." else "Search category name or ID...")((pc, q) =>
        pc.id.value.toLowerCase.contains(q) ||
          pc.name(Language.En).toLowerCase.contains(q) ||
          pc.name(Language.Cs).toLowerCase.contains(q)
      ),
      _.filters(filters*),
      _.detailTitle(pc => pc.name(lang)),
      _.detail { pc =>
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, pc.name(lang)),
              availabilityToggleButton(
                state = state,
                dialog = dialog,
                name = pc.name(lang),
                enabled = pc.enabled,
                canManage = canManage,
                onToggle = state.upsertCategory(pc.copy(enabled = !pc.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(pc.enabled, isCs),
              Badge(pc.id.value)(),
              Badge(s"${pc.components.size} ${if isCs then "komp." else "comp."}")(_.tone := Tone.Info),
              Badge(s"${pc.presets.size} ${if isCs then "šablon" else "presets"}")(_.tone := Tone.Success)
            ),
            span(cls := "mp-small", s"EN: ${pc.name(Language.En)} · CS: ${pc.name(Language.Cs)}")
          ),
          div(
            cls := "mp-stack-xs",
            span(cls := "mp-label", if isCs then "Komponenty" else "Component Templates"),
            UI.fragment(
              pc.components.toList.map { comp =>
                Card(
                  _.section,
                  _.tight,
                  _.title(s"${comp.key.value} (${comp.label(lang)})"),
                  _.actions(
                    UI.fragment(
                      if comp.required then Badge(if isCs then "Povinná" else "Required")(_.tone := Tone.Info)
                      else Badge(if isCs then "Volitelná" else "Optional")(),
                      if comp.printable then Badge(if isCs then "Tisknutelná" else "Printable")(_.tone := Tone.Success)
                      else UI.empty
                    )
                  )
                )(
                  Facts()(
                    Fact(
                      s"${if isCs then "Povolené materiály" else "Allowed Materials"} (${comp.allowedMaterialIds.size})"
                    )(
                      ids(comp.allowedMaterialIds.map(_.value))
                    ),
                    Fact(
                      s"${if isCs then "Povolená zušlechtění" else "Allowed Finishes"} (${comp.allowedFinishIds.size})"
                    )(
                      ids(comp.allowedFinishIds.map(_.value))
                    )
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
                  Badge(s"${pr.name(lang)} (${pr.id.value})")(_.tone := Tone.Info)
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
              pc.allowedPrintingMethodIds.toList.sortBy(_.value).map(id => Badge(id.value)())*
            )
          )
        )
      },
      _.emptyText(if isCs then "Žádné kategorie neodpovídají filtru." else "No categories match the current filter.")
    )(using state.i18n)

  private def renderMaterialsTable(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      cat: ProductCatalog,
      tableState: VarRef[TableState[MaterialId]],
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
        cell = m => Badge(m.family.toString)(_.tone := Tone.Info)
      ),
      DataTable.Column[Material](
        id = "weight",
        header = if isCs then "Gramáž / Tloušťka" else "Weight / Thickness",
        numericSortKey = Some(m => BigDecimal(m.weight.grammageGsm.getOrElse(0))),
        cell = m => Badge(formatMaterialWeight(m.weight))(_.tone := Tone.Success)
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

    DataTable("catalog.materials", rows)(_.id, columns, tableState)(
      _.title(if isCs then "Materiály a substráty" else "Materials & Substrates"),
      _.search(if isCs then "Hledat materiál, ID nebo vlastnost..." else "Search material name, ID, or property...")(
        (m, q) =>
          m.id.value.toLowerCase.contains(q) ||
            m.name(Language.En).toLowerCase.contains(q) ||
            m.name(Language.Cs).toLowerCase.contains(q) ||
            m.family.toString.toLowerCase.contains(q) ||
            m.surfaceCoating.toString.toLowerCase.contains(q)
      ),
      _.filters(filters*),
      _.detailTitle(m => m.name(lang)),
      _.detail { m =>
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, m.name(lang)),
              availabilityToggleButton(
                state = state,
                dialog = dialog,
                name = m.name(lang),
                enabled = m.enabled,
                canManage = canManage,
                onToggle = state.upsertMaterial(m.copy(enabled = !m.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(m.enabled, isCs),
              Badge(m.id.value)(),
              Badge(m.family.toString)(_.tone := Tone.Info),
              Badge(formatMaterialWeight(m.weight))(_.tone := Tone.Success),
              Badge(m.surfaceCoating.toString)()
            ),
            span(cls := "mp-small", s"EN: ${m.name(Language.En)} · CS: ${m.name(Language.Cs)}")
          ),
          div(
            cls := "mp-row-wrap",
            span(cls := "mp-small", fontWeight := ("700"), if isCs then "Vlastnosti:" else "Properties:"),
            UI.fragment(m.properties.toList.sortBy(_.toString).map(p => Badge(p.toString)())*)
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
                  border          := s"1px solid ${Palette.edge}",
                  fontSize        := "12px",
                  color           := inkSecondary,
                  sf.toString
                )
              }*
            )
          )
        )
      },
      _.emptyText(if isCs then "Žádné materiály neodpovídají filtru." else "No materials match the current filter.")
    )(using state.i18n)

  private def renderFinishesTable(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      cat: ProductCatalog,
      tableState: VarRef[TableState[FinishId]],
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
        cell = f => Badge(f.finishType.toString)(_.tone := Tone.Info)
      ),
      DataTable.Column[Finish](
        id = "category",
        header = if isCs then "Kategorie" else "Category",
        sortKey = Some(_.finishType.category.toString),
        cell = f => Badge(finishCategoryLabel(f.finishType.category, lang))()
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

    DataTable("catalog.finishes", rows)(_.id, columns, tableState)(
      _.title(if isCs then "Zušlechtění" else "Finishes"),
      _.search(if isCs then "Hledat zušlechtění nebo ID..." else "Search finish name, ID, or type...")((f, q) =>
        f.id.value.toLowerCase.contains(q) ||
          f.name(Language.En).toLowerCase.contains(q) ||
          f.name(Language.Cs).toLowerCase.contains(q) ||
          f.finishType.toString.toLowerCase.contains(q)
      ),
      _.filters(filters*),
      _.detailTitle(f => f.name(lang)),
      _.detail { f =>
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, f.name(lang)),
              availabilityToggleButton(
                state = state,
                dialog = dialog,
                name = f.name(lang),
                enabled = f.enabled,
                canManage = canManage,
                onToggle = state.upsertFinish(f.copy(enabled = !f.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(f.enabled, isCs),
              Badge(f.id.value)(),
              Badge(f.finishType.toString)(_.tone := Tone.Info),
              Badge(finishCategoryLabel(f.finishType.category, lang))()
            ),
            span(cls := "mp-small", s"EN: ${f.name(Language.En)} · CS: ${f.name(Language.Cs)}")
          ),
          Facts()(Fact(if isCs then "Pravidlo stran" else "Side Policy")(f.sidePolicy.toString))
        )
      },
      _.emptyText(if isCs then "Žádná zušlechtění neodpovídají filtru." else "No finishes match the current filter.")
    )(using state.i18n)

  private def renderMethodsTable(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      cat: ProductCatalog,
      tableState: VarRef[TableState[PrintingMethodId]],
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
        cell = pm => Badge(pm.processType.toString)(_.tone := Tone.Info)
      ),
      DataTable.Column[PrintingMethod](
        id = "duplex",
        header = if isCs then "Oboustranný tisk" else "Duplex",
        sortKey = Some(pm => if pm.supportsDoubleSided then "Duplex" else "Simplex"),
        cell = pm =>
          if pm.supportsDoubleSided then Badge("Duplex")(_.tone := Tone.Success)
          else Badge("Simplex")(_.tone := Tone.Warning)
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

    DataTable("catalog.printingMethods", rows)(_.id, columns, tableState)(
      _.title(if isCs then "Tiskové metody" else "Print Methods"),
      _.search(if isCs then "Hledat tiskovou metodu nebo technologii..." else "Search print method or process...")(
        (pm, q) =>
          pm.id.value.toLowerCase.contains(q) ||
            pm.name(Language.En).toLowerCase.contains(q) ||
            pm.name(Language.Cs).toLowerCase.contains(q) ||
            pm.processType.toString.toLowerCase.contains(q)
      ),
      _.filters(filters*),
      _.detailTitle(pm => pm.name(lang)),
      _.detail { pm =>
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, pm.name(lang)),
              availabilityToggleButton(
                state = state,
                dialog = dialog,
                name = pm.name(lang),
                enabled = pm.enabled,
                canManage = canManage,
                onToggle = state.upsertPrintingMethod(pm.copy(enabled = !pm.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(pm.enabled, isCs),
              Badge(pm.id.value)(),
              Badge(pm.processType.toString)(_.tone := Tone.Info),
              if pm.supportsDoubleSided then Badge("Duplex Supported")(_.tone := Tone.Success)
              else Badge("Single-Sided Only")(_.tone := Tone.Warning),
              pm.maxColorsPerSide.map(c => Badge(s"Max $c colors/side")()).getOrElse(UI.empty)
            ),
            span(cls := "mp-small", s"EN: ${pm.name(Language.En)} · CS: ${pm.name(Language.Cs)}")
          )
        )
      },
      _.emptyText(if isCs then "Žádné tiskové metody neodpovídají filtru."
      else "No print methods match the current filter.")
    )(using state.i18n)

  private def renderRulesTable(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      rules: List[CompatibilityRule],
      tableState: VarRef[TableState[RuleId]],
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
        cell = r =>
          Badge(r.severity.toString)(_.tone := (if r.severity == RuleSeverity.Error then Tone.Danger else Tone.Warning))
      ),
      DataTable.Column[CompatibilityRule](
        id = "scope",
        header = if isCs then "Rozsah" else "Scope",
        sortKey = Some(_.scope.toString),
        cell = r => Badge(r.scope.toString)()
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

    DataTable("catalog.rules", rules)(_.id, columns, tableState)(
      _.title(if isCs then "Pravidla kompatibility" else "Compatibility Rules"),
      _.search(if isCs then "Hledat pravidlo nebo důvod..." else "Search rule ID, scope, or reason...")((r, q) =>
        r.id.value.toLowerCase.contains(q) ||
          r.reason(Language.En).toLowerCase.contains(q) ||
          r.reason(Language.Cs).toLowerCase.contains(q) ||
          r.scope.toString.toLowerCase.contains(q)
      ),
      _.filters(filters*),
      _.detailTitle(r => r.id.value),
      _.detail { r =>
        div(
          cls := "mp-stack-md",
          div(
            cls := "mp-detail-head",
            div(
              cls := "mp-detail-head-row",
              h3(margin := "0px", fontSize := "17px", fontWeight := ("800"), color := ink, r.id.value),
              availabilityToggleButton(
                state = state,
                dialog = dialog,
                name = r.id.value,
                enabled = r.enabled,
                canManage = canManage,
                onToggle = state.upsertRule(r.copy(enabled = !r.enabled)),
                disabling = Disabling.Rule
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(r.enabled, isCs),
              Badge(r.severity.toString)(_.tone := (if r.severity == RuleSeverity.Error then Tone.Danger
                                                    else Tone.Warning)),
              Badge(r.scope.toString)()
            )
          ),
          if !r.enabled then Alert(Tone.Warning, state.i18n.t("adm-cat-rule-disabled-hint"))()(using state.i18n)
          else UI.empty,
          Facts()(
            Fact(if isCs then "Důvod (EN)" else "Reason (EN)")(r.reason(Language.En)),
            Fact(if isCs then "Důvod (CS)" else "Reason (CS)")(r.reason(Language.Cs)),
            Fact(if isCs then "Podmínka" else "When")(r.when.toString),
            Fact(if isCs then "Musí platit" else "Must hold")(r.mustHold.toString)
          )
        )
      },
      _.emptyText(if isCs then "Žádná pravidla neodpovídají filtru."
      else "No compatibility rules match the current filter.")
    )(using state.i18n)

  private def renderShowcasesTable(
      state: BackofficeState,
      dialog: ConfirmDialog.Handle,
      cat: ProductCatalog,
      tableState: VarRef[TableState[CategoryId]],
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
        cell = sc => Badge(s"#${sc.sortOrder}")()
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
        cell = sc => Badge(catalogGroupLabel(sc.group, lang))(_.tone := Tone.Info)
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

    DataTable("catalog.showcase", rows)(_.categoryId, columns, tableState)(
      _.title(if isCs then "Výloha e-shopu" else "Storefront Showcase"),
      _.search(if isCs then "Hledat produkt, sekci nebo popis..." else "Search product, group, or tagline...")(
        (sc, q) =>
          catName(sc).toLowerCase.contains(q) ||
            sc.categoryId.value.toLowerCase.contains(q) ||
            sc.tagline(Language.En).toLowerCase.contains(q) ||
            sc.tagline(Language.Cs).toLowerCase.contains(q)
      ),
      _.filters(filters*),
      _.detailTitle(catName),
      _.detail { sc =>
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
                dialog = dialog,
                name = catName(sc),
                enabled = sc.enabled,
                canManage = canManage,
                onToggle = state.upsertShowcaseListing(sc.copy(enabled = !sc.enabled))
              )
            ),
            div(
              cls := "mp-detail-tags-row",
              availabilityBadge(sc.enabled, isCs),
              Badge(s"#${sc.sortOrder}")(),
              Badge(catalogGroupLabel(sc.group, lang))(_.tone := Tone.Info),
              Badge(sc.categoryId.value)()
            )
          ),
          if parentDisabled then Alert(Tone.Warning, state.i18n.t("adm-cat-category-disabled-hint"))()(using state.i18n)
          else UI.empty,
          Facts()(
            Fact(if isCs then "Podtitulek (EN)" else "Tagline (EN)")(sc.tagline(Language.En)),
            Fact(if isCs then "Podtitulek (CS)" else "Tagline (CS)")(sc.tagline(Language.Cs)),
            Fact(if isCs then "Popis" else "Description")(sc.detailedDescription(lang))
          )
        )
      },
      _.emptyText(if isCs then "Žádné karty výlohy neodpovídají filtru."
      else "No showcase listings match the current filter.")
    )(using state.i18n)
