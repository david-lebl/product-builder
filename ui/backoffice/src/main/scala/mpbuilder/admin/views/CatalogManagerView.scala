package mpbuilder.admin.views

import com.raquo.laminar.api.L.{Button as _, *}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.BackofficeState
import mpbuilder.catalog.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.Badges.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.kit.components.{Button, DataTable, TabBar}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Tabbed Catalog & Capabilities Manager:
  *   - Underline `TabBar` across all 6 catalog facets
  *   - Universal `DataTable` on every tab with search, quick filters, sorting, pagination,
  *     and full expandable row detail with Manager/Admin availability toggles
  */
object CatalogManagerView:

  private enum Tab derives CanEqual:
    case Categories, Materials, Finishes, Methods, Rules, Showcases

  private def availabilityBadge(enabled: Boolean, isCs: Boolean): Node =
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
      onToggle: () => UIO[Unit]
  ): Node =
    if !canManage then emptyNode
    else if enabled then Button(state.i18n.t("adm-cat-disable"), onToggle()).danger.small.ui
    else Button(state.i18n.t("adm-cat-enable"), onToggle()).primary.small.ui

  /** A showcase listing with the category it presents. */
  private final case class ShowcaseRow(listing: ShowcaseListing, category: Option[ProductCategory]):
    def name(lang: Language): String = category.fold(listing.categoryId.value)(_.name(lang))

  def render(state: BackofficeState): HtmlElement =
    val tab       = VarRef(Tab.Categories)
    val canManage = state.auth.mapDistinct(state.canManage)
    val rules     = state.ruleset.map(_.toList.flatMap(_.rules)).distinct

    def rows[T](of: ProductCatalog => List[T]): Signal[List[T]] = state.catalog.map(_.toList.flatMap(of)).distinct

    val categories = categoriesTable(state, rows(_.categories.values.toList), canManage)
    val materials  = materialsTable(state, rows(_.materials.values.toList), canManage)
    val finishes   = finishesTable(state, rows(_.finishes.values.toList), canManage)
    val methods    = methodsTable(state, rows(_.printingMethods.values.toList), canManage)
    val ruleTable  = rulesTable(state, rules, canManage)
    val showcases  = showcasesTable(
      state,
      rows(cat => cat.showcases.values.toList.map(sc => ShowcaseRow(sc, cat.categories.get(sc.categoryId)))),
      canManage
    )

    val loading = div(cls := "mp-card", span(mutedText, child.text <-- state.i18n.t("adm-cat-loading")))

    div(
      stackMd,
      width := "100%",
      div(
        rowBetween,
        flexWrap := "wrap",
        div(
          stackXs,
          h1(
            margin     := "0",
            fontSize   := "24px",
            fontWeight := "800",
            color      := ink,
            child.text <-- state.i18n.t("adm-cat-title")
          ),
          p(mutedText, margin := "0", child.text <-- state.i18n.t("adm-cat-subtitle"))
        ),
        div(
          rowSm,
          child.maybe <-- version(state, "adm-cat-version", state.catalog.map(_.map(_.version)), BadgeTone.Brand),
          child.maybe <-- version(
            state,
            "adm-cat-ruleset-version",
            state.ruleset.map(_.map(_.version)),
            BadgeTone.Neutral
          )
        )
      ),
      div(
        padding         := "10px 14px",
        borderRadius    := "10px",
        backgroundColor := surfaceAlt,
        border          := s"1px solid ${Palette.edge}",
        fontSize        := "12px",
        color           := inkSecondary,
        child.text <-- state.i18n.t("adm-cat-inspect-note")
      ),
      child <-- tab.signal.combineWithFn(state.catalog.signal, state.ruleset.signal, state.i18n.language)(
        (active, catalog, ruleset, lang) =>
          val isCs = lang == Language.Cs
          TabBar.render[Tab](
            items = List(
              TabBar
                .TabItem(Tab.Categories, if isCs then "Kategorie" else "Categories", catalog.map(_.categories.size)),
              TabBar.TabItem(Tab.Materials, if isCs then "Materiály" else "Materials", catalog.map(_.materials.size)),
              TabBar.TabItem(Tab.Finishes, if isCs then "Zušlechtění" else "Finishes", catalog.map(_.finishes.size)),
              TabBar.TabItem(
                Tab.Methods,
                if isCs then "Tiskové metody" else "Print Methods",
                catalog.map(_.printingMethods.size)
              ),
              TabBar.TabItem(Tab.Rules, if isCs then "Pravidla" else "Rules", ruleset.map(_.rules.size)),
              TabBar.TabItem(
                Tab.Showcases,
                if isCs then "Výloha e-shopu" else "Showcase",
                catalog.map(_.showcases.size)
              )
            ),
            active = active,
            onSelect = tab.set
          )
      ),
      child <-- state.catalog.mapDistinct(_.isDefined).combineWithFn(tab.signal)(_ -> _).map {
        case (false, _)             => loading
        case (true, Tab.Categories) => categories
        case (true, Tab.Materials)  => materials
        case (true, Tab.Finishes)   => finishes
        case (true, Tab.Methods)    => methods
        case (true, Tab.Rules)      => ruleTable
        case (true, Tab.Showcases)  => showcases
      }
    )

  private def version(
      state: BackofficeState,
      key: String,
      of: Signal[Option[Version]],
      tone: BadgeTone
  ): Signal[Option[Node]] =
    of.distinct.map(_.map(v => reactiveBadge(state.i18n.t(key, Map("version" -> v.value)), tone)))

  /** The detail pane of one row: display only, so it follows the row, the role and the language as a whole. */
  private def detail[T](state: BackofficeState, row: Signal[T], canManage: Signal[Boolean])(
      view: (BackofficeState, T, Boolean, Language) => HtmlElement
  ): HtmlElement =
    div(
      display.contents,
      child <-- row.distinct.combineWithFn(canManage, state.i18n.language)((item, manages, lang) =>
        view(state, item, manages, lang)
      )
    )

  private def categoriesTable(
      state: BackofficeState,
      rows: Signal[List[ProductCategory]],
      canManage: Signal[Boolean]
  ): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n

    def columns(lang: Language): List[DataTable.Column[ProductCategory]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.Column[ProductCategory](
          id = "name",
          header = if isCs then "Kategorie" else "Category",
          sortKey = Some(_.name(lang)),
          cell = pc =>
            div(
              flexDirection.column,
              gap := "2px",
              span(fontWeight := "700", color := ink, pc.name(lang)),
              span(smallText, pc.id.value)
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
          cell = pc => span(smallText, pc.allowedPrintingMethodIds.size.toString)
        )
      )

    def filters(lang: Language): List[DataTable.FilterGroup[ProductCategory]] =
      val isCs = lang == Language.Cs
      List(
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
      title = Some(state.i18n.t("adm-cat-categories-title")),
      rows = rows,
      rowKey = _.id,
      columns = i18n.language.map(columns),
      state = DataTable.makeState(Some(DataTable.SortSpec("name", ascending = true)), pageSize = 10),
      searchPlaceholder = state.i18n.t("adm-cat-categories-search"),
      matchesSearch = (pc, q) =>
        pc.id.value.toLowerCase.contains(q) ||
          pc.name(Language.En).toLowerCase.contains(q) ||
          pc.name(Language.Cs).toLowerCase.contains(q),
      filterGroups = i18n.language.map(filters),
      detailTitle = Some(pc => state.i18n.language.map(pc.name(_))),
      renderDetail = Some((_, row) => detail(state, row, canManage)(categoryDetail)),
      emptyMessage = state.i18n.t("adm-cat-categories-empty")
    )

  private def categoryDetail(
      state: BackofficeState,
      pc: ProductCategory,
      canManage: Boolean,
      lang: Language
  ): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      stackMd,
      div(
        cls := "mp-detail-head",
        div(
          cls := "mp-detail-head-row",
          h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, pc.name(lang)),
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
        span(smallText, s"EN: ${pc.name(Language.En)} · CS: ${pc.name(Language.Cs)}")
      ),
      div(
        stackXs,
        span(labelStyle, if isCs then "Komponenty" else "Component Templates"),
        pc.components.toList.map { comp =>
          div(
            flexDirection.column,
            gap             := "4px",
            padding         := "10px",
            borderRadius    := "8px",
            backgroundColor := surface,
            border          := s"1px solid ${Palette.edge}",
            div(
              rowWrap,
              span(fontWeight := "700", color := ink, s"${comp.key.value} (${comp.label(lang)})"),
              if comp.required then badge(if isCs then "Povinná" else "Required", BadgeTone.Brand)
              else badge(if isCs then "Volitelná" else "Optional", BadgeTone.Neutral),
              if comp.printable then badge(if isCs then "Tisknutelná" else "Printable", BadgeTone.Emerald)
              else emptyNode
            ),
            span(
              smallText,
              s"${if isCs then "Povolené materiály" else "Allowed Materials"} (${comp.allowedMaterialIds.size}): ${comp.allowedMaterialIds.map(_.value).toList.sorted.mkString(", ")}"
            ),
            span(
              smallText,
              s"${if isCs then "Povolená zušlechtění" else "Allowed Finishes"} (${comp.allowedFinishIds.size}): ${comp.allowedFinishIds.map(_.value).toList.sorted.mkString(", ")}"
            )
          )
        }
      ),
      if pc.presets.nonEmpty then
        div(
          stackXs,
          span(labelStyle, if isCs then "Přednastavené šablony (Presets)" else "Product Presets"),
          div(
            rowWrap,
            pc.presets.map { pr =>
              badge(s"${pr.name(lang)} (${pr.id.value})", BadgeTone.Brand)
            }
          )
        )
      else emptyNode,
      div(
        rowWrap,
        span(smallText, fontWeight := "700", if isCs then "Povolené tiskové metody:" else "Allowed Print Methods:"),
        pc.allowedPrintingMethodIds.toList.sortBy(_.value).map(id => badge(id.value, BadgeTone.Neutral))
      )
    )

  private def materialsTable(
      state: BackofficeState,
      rows: Signal[List[Material]],
      canManage: Signal[Boolean]
  ): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n

    def columns(lang: Language): List[DataTable.Column[Material]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.Column[Material](
          id = "name",
          header = if isCs then "Materiál" else "Material",
          sortKey = Some(_.name(lang)),
          cell = m =>
            div(
              flexDirection.column,
              gap := "2px",
              span(fontWeight := "700", color := ink, m.name(lang)),
              span(smallText, m.id.value)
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
          cell = m => span(smallText, m.surfaceCoating.toString)
        ),
        DataTable.Column[Material](
          id = "formats",
          header = if isCs then "Formáty" else "Stock Formats",
          numericSortKey = Some(m => BigDecimal(m.stockFormats.size)),
          alignRight = true,
          cell = m => span(smallText, m.stockFormats.size.toString)
        )
      )

    def filters(lang: Language): List[DataTable.FilterGroup[Material]] =
      val isCs = lang == Language.Cs
      List(
        availabilityFilter[Material](_.enabled, isCs),
        DataTable.FilterGroup[Material](
          id = "family",
          label = if isCs then "Skupina" else "Family",
          options = MaterialFamily.values.toList.map(f => DataTable.FilterOption(f.toString, f.toString, _.family == f))
        )
      )

    DataTable.render[Material, MaterialId](
      tableId = "catalog.materials",
      title = Some(state.i18n.t("adm-cat-materials-title")),
      rows = rows,
      rowKey = _.id,
      columns = i18n.language.map(columns),
      state = DataTable.makeState(Some(DataTable.SortSpec("name", ascending = true)), pageSize = 10),
      searchPlaceholder = state.i18n.t("adm-cat-materials-search"),
      matchesSearch = (m, q) =>
        m.id.value.toLowerCase.contains(q) ||
          m.name(Language.En).toLowerCase.contains(q) ||
          m.name(Language.Cs).toLowerCase.contains(q) ||
          m.family.toString.toLowerCase.contains(q) ||
          m.surfaceCoating.toString.toLowerCase.contains(q),
      filterGroups = i18n.language.map(filters),
      detailTitle = Some(m => state.i18n.language.map(m.name(_))),
      renderDetail = Some((_, row) => detail(state, row, canManage)(materialDetail)),
      emptyMessage = state.i18n.t("adm-cat-materials-empty")
    )

  private def materialDetail(state: BackofficeState, m: Material, canManage: Boolean, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      stackMd,
      div(
        cls := "mp-detail-head",
        div(
          cls := "mp-detail-head-row",
          h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, m.name(lang)),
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
        span(smallText, s"EN: ${m.name(Language.En)} · CS: ${m.name(Language.Cs)}")
      ),
      div(
        rowWrap,
        span(smallText, fontWeight := "700", if isCs then "Vlastnosti:" else "Properties:"),
        m.properties.toList.sortBy(_.toString).map(p => badge(p.toString, BadgeTone.Neutral))
      ),
      div(
        stackXs,
        span(labelStyle, if isCs then "Dostupné formáty archů / rolí" else "Available Stock Formats"),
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
        }
      )
    )

  private def finishesTable(
      state: BackofficeState,
      rows: Signal[List[Finish]],
      canManage: Signal[Boolean]
  ): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n

    def columns(lang: Language): List[DataTable.Column[Finish]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.Column[Finish](
          id = "name",
          header = if isCs then "Zušlechtění" else "Finish",
          sortKey = Some(_.name(lang)),
          cell = f =>
            div(
              flexDirection.column,
              gap := "2px",
              span(fontWeight := "700", color := ink, f.name(lang)),
              span(smallText, f.id.value)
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
          cell = f => span(smallText, f.sidePolicy.toString)
        )
      )

    def filters(lang: Language): List[DataTable.FilterGroup[Finish]] =
      val isCs = lang == Language.Cs
      List(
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
      title = Some(state.i18n.t("adm-cat-finishes-title")),
      rows = rows,
      rowKey = _.id,
      columns = i18n.language.map(columns),
      state = DataTable.makeState(Some(DataTable.SortSpec("name", ascending = true)), pageSize = 10),
      searchPlaceholder = state.i18n.t("adm-cat-finishes-search"),
      matchesSearch = (f, q) =>
        f.id.value.toLowerCase.contains(q) ||
          f.name(Language.En).toLowerCase.contains(q) ||
          f.name(Language.Cs).toLowerCase.contains(q) ||
          f.finishType.toString.toLowerCase.contains(q),
      filterGroups = i18n.language.map(filters),
      detailTitle = Some(f => state.i18n.language.map(f.name(_))),
      renderDetail = Some((_, row) => detail(state, row, canManage)(finishDetail)),
      emptyMessage = state.i18n.t("adm-cat-finishes-empty")
    )

  private def finishDetail(state: BackofficeState, f: Finish, canManage: Boolean, lang: Language): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      stackMd,
      div(
        cls := "mp-detail-head",
        div(
          cls := "mp-detail-head-row",
          h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, f.name(lang)),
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
        span(smallText, s"EN: ${f.name(Language.En)} · CS: ${f.name(Language.Cs)}")
      ),
      div(
        stackXs,
        span(
          fontSize := "13px",
          color    := ink,
          s"${if isCs then "Pravidlo stran" else "Side Policy"}: ${f.sidePolicy}"
        )
      )
    )

  private def methodsTable(
      state: BackofficeState,
      rows: Signal[List[PrintingMethod]],
      canManage: Signal[Boolean]
  ): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n

    def columns(lang: Language): List[DataTable.Column[PrintingMethod]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.Column[PrintingMethod](
          id = "name",
          header = if isCs then "Tisková metoda" else "Print Method",
          sortKey = Some(_.name(lang)),
          cell = pm =>
            div(
              flexDirection.column,
              gap := "2px",
              span(fontWeight := "700", color := ink, pm.name(lang)),
              span(smallText, pm.id.value)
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
          cell = pm => span(smallText, pm.maxColorsPerSide.map(_.toString).getOrElse("∞"))
        )
      )

    def filters(lang: Language): List[DataTable.FilterGroup[PrintingMethod]] =
      val isCs = lang == Language.Cs
      List(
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
      title = Some(state.i18n.t("adm-cat-methods-title")),
      rows = rows,
      rowKey = _.id,
      columns = i18n.language.map(columns),
      state = DataTable.makeState(Some(DataTable.SortSpec("name", ascending = true)), pageSize = 10),
      searchPlaceholder = state.i18n.t("adm-cat-methods-search"),
      matchesSearch = (pm, q) =>
        pm.id.value.toLowerCase.contains(q) ||
          pm.name(Language.En).toLowerCase.contains(q) ||
          pm.name(Language.Cs).toLowerCase.contains(q) ||
          pm.processType.toString.toLowerCase.contains(q),
      filterGroups = i18n.language.map(filters),
      detailTitle = Some(pm => state.i18n.language.map(pm.name(_))),
      renderDetail = Some((_, row) => detail(state, row, canManage)(methodDetail)),
      emptyMessage = state.i18n.t("adm-cat-methods-empty")
    )

  private def methodDetail(
      state: BackofficeState,
      pm: PrintingMethod,
      canManage: Boolean,
      lang: Language
  ): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      stackMd,
      div(
        cls := "mp-detail-head",
        div(
          cls := "mp-detail-head-row",
          h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, pm.name(lang)),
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
          pm.maxColorsPerSide.map(c => badge(s"Max $c colors/side", BadgeTone.Neutral)).getOrElse(emptyNode)
        ),
        span(smallText, s"EN: ${pm.name(Language.En)} · CS: ${pm.name(Language.Cs)}")
      )
    )

  private def rulesTable(
      state: BackofficeState,
      rows: Signal[List[CompatibilityRule]],
      canManage: Signal[Boolean]
  ): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n

    def columns(lang: Language): List[DataTable.Column[CompatibilityRule]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.Column[CompatibilityRule](
          id = "id",
          header = if isCs then "ID pravidla" else "Rule ID",
          sortKey = Some(_.id.value),
          cell = r => span(fontWeight := "700", color := ink, r.id.value)
        ),
        availabilityColumn[CompatibilityRule](_.enabled, isCs),
        DataTable.Column[CompatibilityRule](
          id = "severity",
          header = if isCs then "Závažnost" else "Severity",
          sortKey = Some(_.severity.toString),
          cell = r =>
            badge(r.severity.toString, if r.severity == RuleSeverity.Error then BadgeTone.Rose else BadgeTone.Amber)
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

    def filters(lang: Language): List[DataTable.FilterGroup[CompatibilityRule]] =
      val isCs = lang == Language.Cs
      List(
        availabilityFilter[CompatibilityRule](_.enabled, isCs),
        DataTable.FilterGroup[CompatibilityRule](
          id = "severity",
          label = if isCs then "Závažnost" else "Severity",
          options = RuleSeverity.values.toList.map(s => DataTable.FilterOption(s.toString, s.toString, _.severity == s))
        )
      )

    DataTable.render[CompatibilityRule, RuleId](
      tableId = "catalog.rules",
      title = Some(state.i18n.t("adm-cat-rules-title")),
      rows = rows,
      rowKey = _.id,
      columns = i18n.language.map(columns),
      state = DataTable.makeState(Some(DataTable.SortSpec("id", ascending = true)), pageSize = 10),
      searchPlaceholder = state.i18n.t("adm-cat-rules-search"),
      matchesSearch = (r, q) =>
        r.id.value.toLowerCase.contains(q) ||
          r.reason(Language.En).toLowerCase.contains(q) ||
          r.reason(Language.Cs).toLowerCase.contains(q) ||
          r.scope.toString.toLowerCase.contains(q),
      filterGroups = i18n.language.map(filters),
      detailTitle = Some(r => r.id.value),
      renderDetail = Some((_, row) => detail(state, row, canManage)(ruleDetail)),
      emptyMessage = state.i18n.t("adm-cat-rules-empty")
    )

  private def ruleDetail(
      state: BackofficeState,
      r: CompatibilityRule,
      canManage: Boolean,
      lang: Language
  ): HtmlElement =
    val isCs = lang == Language.Cs
    div(
      stackMd,
      div(
        cls := "mp-detail-head",
        div(
          cls := "mp-detail-head-row",
          h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, r.id.value),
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
          child.text <-- state.i18n.t("adm-cat-rule-disabled-hint")
        )
      else emptyNode,
      div(
        stackXs,
        span(fontSize := "13px", color := ink, s"EN: ${r.reason(Language.En)}"),
        span(smallText, s"CS: ${r.reason(Language.Cs)}")
      ),
      div(
        padding         := "10px 12px",
        borderRadius    := "8px",
        backgroundColor := surface,
        border          := s"1px solid ${Palette.edge}",
        fontSize        := "12px",
        color           := inkSecondary,
        s"WHEN: ${r.when}  ⟹  MUST HOLD: ${r.mustHold}"
      )
    )

  private def showcasesTable(
      state: BackofficeState,
      rows: Signal[List[ShowcaseRow]],
      canManage: Signal[Boolean]
  ): HtmlElement =
    given i18n: AppI18n[Language] = state.i18n

    def columns(lang: Language): List[DataTable.Column[ShowcaseRow]] =
      val isCs = lang == Language.Cs
      List(
        DataTable.Column[ShowcaseRow](
          id = "sortOrder",
          header = "#",
          numericSortKey = Some(sc => BigDecimal(sc.listing.sortOrder)),
          cell = sc => badge(s"#${sc.listing.sortOrder}", BadgeTone.Neutral)
        ),
        DataTable.Column[ShowcaseRow](
          id = "category",
          header = if isCs then "Produkt" else "Product",
          sortKey = Some(_.name(lang)),
          cell = sc =>
            div(
              flexDirection.column,
              gap := "2px",
              span(fontWeight := "700", color := ink, sc.name(lang)),
              span(smallText, sc.listing.categoryId.value)
            )
        ),
        availabilityColumn[ShowcaseRow](_.listing.enabled, isCs),
        DataTable.Column[ShowcaseRow](
          id = "group",
          header = if isCs then "Sekce" else "Group",
          sortKey = Some(sc => catalogGroupLabel(sc.listing.group, lang)),
          cell = sc => badge(catalogGroupLabel(sc.listing.group, lang), BadgeTone.Brand)
        ),
        DataTable.Column[ShowcaseRow](
          id = "tagline",
          header = if isCs then "Podtitulek" else "Tagline",
          sortKey = Some(_.listing.tagline(lang)),
          cell = sc => span(fontSize := "12px", color := inkSecondary, sc.listing.tagline(lang))
        )
      )

    def filters(lang: Language): List[DataTable.FilterGroup[ShowcaseRow]] =
      val isCs = lang == Language.Cs
      List(
        availabilityFilter[ShowcaseRow](_.listing.enabled, isCs),
        DataTable.FilterGroup[ShowcaseRow](
          id = "group",
          label = if isCs then "Sekce výlohy" else "Catalog Group",
          options = CatalogGroup.values.toList.map(g =>
            DataTable.FilterOption(g.toString, catalogGroupLabel(g, lang), _.listing.group == g)
          )
        )
      )

    DataTable.render[ShowcaseRow, CategoryId](
      tableId = "catalog.showcase",
      title = Some(state.i18n.t("adm-cat-showcases-title")),
      rows = rows,
      rowKey = _.listing.categoryId,
      columns = i18n.language.map(columns),
      state = DataTable.makeState(Some(DataTable.SortSpec("sortOrder", ascending = true)), pageSize = 25),
      searchPlaceholder = state.i18n.t("adm-cat-showcases-search"),
      matchesSearch = (sc, q) =>
        (sc.name(Language.En).toLowerCase.contains(q) || sc.name(Language.Cs).toLowerCase.contains(q)) ||
          sc.listing.categoryId.value.toLowerCase.contains(q) ||
          sc.listing.tagline(Language.En).toLowerCase.contains(q) ||
          sc.listing.tagline(Language.Cs).toLowerCase.contains(q),
      filterGroups = i18n.language.map(filters),
      detailTitle = Some(row => state.i18n.language.map(row.name)),
      renderDetail = Some((_, row) => detail(state, row, canManage)(showcaseDetail)),
      emptyMessage = state.i18n.t("adm-cat-showcases-empty")
    )

  private def showcaseDetail(state: BackofficeState, sc: ShowcaseRow, canManage: Boolean, lang: Language): HtmlElement =
    val isCs           = lang == Language.Cs
    val parentDisabled = sc.category.exists(!_.enabled)
    div(
      stackMd,
      div(
        cls := "mp-detail-head",
        div(
          cls := "mp-detail-head-row",
          h3(margin := "0", fontSize := "17px", fontWeight := "800", color := ink, sc.name(lang)),
          availabilityToggleButton(
            state = state,
            enabled = sc.listing.enabled,
            canManage = canManage,
            onToggle = () => state.upsertShowcaseListing(sc.listing.copy(enabled = !sc.listing.enabled))
          )
        ),
        div(
          cls := "mp-detail-tags-row",
          availabilityBadge(sc.listing.enabled, isCs),
          badge(s"#${sc.listing.sortOrder}", BadgeTone.Neutral),
          badge(catalogGroupLabel(sc.listing.group, lang), BadgeTone.Brand),
          badge(sc.listing.categoryId.value, BadgeTone.Neutral)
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
          child.text <-- state.i18n.t("adm-cat-category-disabled-hint")
        )
      else emptyNode,
      div(
        stackXs,
        span(fontSize := "13px", fontWeight := "600", color := ink, s"Tagline EN: ${sc.listing.tagline(Language.En)}"),
        span(smallText, s"Tagline CS: ${sc.listing.tagline(Language.Cs)}"),
        p(
          margin     := "4px 0 0 0",
          fontSize   := "13px",
          color      := inkSecondary,
          lineHeight := "1.5",
          sc.listing.detailedDescription(lang)
        )
      )
    )
