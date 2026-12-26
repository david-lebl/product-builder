package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.{mapDistinct, prompt}
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** A list of records with search, filters, sorting and pages, and the selected one next to it.
  *
  * It is made of other components: [[SearchField]], [[CheckboxGroup]] or (for more than `multiSelectThreshold` options)
  * [[MultiSelect]], [[Pagination]] and [[SplitLayout]].
  *
  *   - `renderDetail` opens the clicked row in the pane next to the list; Enter does the same for a focused row.
  *   - `createConfig` adds a button that opens a form for a new record in that pane.
  *   - `onOpenFullScreen` adds a button to the pane that leads to a page of the record.
  *
  * Toolbar, filters, list and side pane are separate regions, each on its own part of the [[State]]: typing in a search
  * re-renders the list only, never the search box or an open form.
  */
object DataTable:

  final case class Column[T](
      id: String,
      header: String,
      cell: T => UI,
      sortKey: Option[T => String] = None,
      numericSortKey: Option[T => BigDecimal] = None,
      alignRight: Boolean = false
  ):
    def isSortable: Boolean = sortKey.isDefined || numericSortKey.isDefined

  final case class FilterOption[T](
      id: String,
      label: String,
      predicate: T => Boolean
  )

  final case class FilterGroup[T](
      id: String,
      label: String,
      options: List[FilterOption[T]]
  )

  final case class SortSpec(
      columnId: String,
      ascending: Boolean
  )

  /** Configuration for creating a new item inside the DataTable side detail pane. */
  final case class CreateConfig(
      buttonLabel: Prop[String],
      title: UI,
      renderForm: (() => Unit < Async) => UI
  )

  final case class State[K](
      search: String = "",
      activeFilters: Map[String, Set[String]] = Map.empty,
      filterSearch: Map[String, String] = Map.empty,
      openDropdown: Option[String] = None,
      sort: Option[SortSpec] = None,
      page: Int = 0,
      pageSize: Int = 10,
      selectedKey: Option[K] = None,
      isCreating: Boolean = false
  )

  private val PageSizes = Seq(10, 25, 50)

  def makeState[K](
      defaultSort: Option[SortSpec] = None,
      pageSize: Int = 10
  ): SignalRef[State[K]] < Sync =
    Signal.initRef(State[K](sort = defaultSort, pageSize = pageSize))

  /** @param tableId
    *   stable, page-unique id of this table (e.g. `orders.intake`), under which per-table UI preferences such as the
    *   master/detail split ratio ([[SplitRatio]]) are remembered
    */
  def render[T, K](
      tableId: String,
      rows: List[T],
      rowKey: T => K,
      columns: List[Column[T]],
      state: SignalRef[State[K]],
      searchPlaceholder: String,
      matchesSearch: (T, String) => Boolean,
      title: Option[UI] = None,
      subtitle: Option[UI] = None,
      filterGroups: List[FilterGroup[T]] = Nil,
      renderDetail: Option[T => UI] = None,
      detailTitle: Option[T => String] = None,
      onRowSelect: Option[T => Unit < Async] = None,
      onOpenFullScreen: Option[T => Unit < Async] = None,
      createConfig: Option[CreateConfig] = None,
      headerExtra: UI = UI.empty,
      emptyMessage: String = "No items found",
      multiSelectThreshold: Int = 5
  )(using i18n: AppI18n[?]): UI =
    val idPrefix = tableId.replace('.', '-')

    /** A region that follows only `slice` of the state, and the language. */
    def region[A](slice: State[K] => A)(build: (A, KitLabels) => UI): UI =
      given CanEqual[A, A] = CanEqual.derived
      state
        .mapDistinct(slice)
        .combineLatest(i18n.locale)
        .prompt
        .render((a, locale) => build(a, KitLabels.of(locale)))

    def closeSidePane: Unit < Async =
      state.updateAndGet(_.copy(selectedKey = None, isCreating = false)).unit

    def selectedRow(st: State[K]): Option[T] =
      if st.isCreating then None else st.selectedKey.flatMap(k => rows.find(r => rowKey(r) == k))
    def showsSidePane(st: State[K]): Boolean =
      (st.isCreating && createConfig.isDefined) || (selectedRow(st).isDefined && renderDetail.isDefined)

    def filter(group: FilterGroup[T]): UI =
      val name   = group.options.map(o => o.id -> o.label).toMap
      val ids    = group.options.map(_.id)
      val chosen = FieldPort.of[Set[String]](
        s"$idPrefix-filter-${group.id}",
        state.mapDistinct(_.activeFilters.getOrElse(group.id, Set.empty)),
        next =>
          state.updateAndGet { cur =>
            val filters =
              if next.isEmpty then cur.activeFilters - group.id else cur.activeFilters + (group.id -> next)
            cur.copy(activeFilters = filters, page = 0)
          }.unit
      )
      if ids.size <= multiSelectThreshold then CheckboxGroup(chosen, group.label)(ids)(name).hideLabel.pills.small.ui
      else
        val picker = MultiSelect.Handle.of(
          state.mapDistinct(_.filterSearch.getOrElse(group.id, "")),
          state.mapDistinct(_.openDropdown.contains(group.id))
        )(
          query => state.updateAndGet(cur => cur.copy(filterSearch = cur.filterSearch + (group.id -> query))).unit,
          open => state.updateAndGet(_.copy(openDropdown = Option.when(open)(group.id))).unit
        )
        MultiSelect(chosen, picker, group.label)(ids)(name).hideLabel.small
          .placeholder(i18n.locale.map(l => KitLabels.of(l).filterGroup(group.label)))
          .ui

    val filterBar: UI =
      if filterGroups.isEmpty then UI.empty
      else
        div.cssClass("mp-dt-header-filters")(
          UI.fragment(filterGroups.map { group =>
            div.cssClass("mp-dt-filter-group")(
              span(s"${group.label}:").cssClass("mp-dt-filter-label"),
              filter(group)
            )
          }*),
          region(_.activeFilters.values.exists(_.nonEmpty)) { (anyActive, labels) =>
            if anyActive then
              Button(labels.clearFilters).ghost.extraSmall
                .onClick(
                  state.updateAndGet(
                    _.copy(activeFilters = Map.empty, filterSearch = Map.empty, openDropdown = None, page = 0)
                  )
                )
                .ui
            else UI.empty
          }
        )

    def renderList(st: State[K], labels: KitLabels): UI =
      // 1. Apply search filter
      val q           = st.search.trim.toLowerCase
      val afterSearch =
        if q.isEmpty then rows
        else rows.filter(r => matchesSearch(r, q))

      // 2. Apply active multi-select group filters (OR within group, AND across groups)
      val filtered = filterGroups.foldLeft(afterSearch) { (acc, group) =>
        val selectedIds = st.activeFilters.getOrElse(group.id, Set.empty)
        if selectedIds.isEmpty then acc
        else
          val activeOpts = group.options.filter(o => selectedIds.contains(o.id))
          if activeOpts.isEmpty then acc
          else acc.filter(row => activeOpts.exists(_.predicate(row)))
      }

      // 3. Apply sorting
      val sorted = st.sort match
        case None                       => filtered
        case Some(SortSpec(colId, asc)) =>
          columns.find(_.id == colId) match
            case Some(col) if col.numericSortKey.isDefined =>
              val keyFn = col.numericSortKey.get
              val base  = filtered.sortBy(keyFn)
              if asc then base else base.reverse
            case Some(col) if col.sortKey.isDefined =>
              val keyFn = col.sortKey.get
              val base  = filtered.sortBy(r => keyFn(r).toLowerCase)
              if asc then base else base.reverse
            case _ => filtered

      // 4. Pagination
      val pageRows = Pagination.slice(sorted, st.page, st.pageSize)
      val colCount = columns.size.max(1)

      val isRowClickable = renderDetail.isDefined || onRowSelect.isDefined

      val headerCells: List[UI] =
        columns.map { col =>
          val activeSort = st.sort.filter(_.columnId == col.id)
          val indicator  = activeSort match
            case Some(SortSpec(_, true))  => " ↑"
            case Some(SortSpec(_, false)) => " ↓"
            case None if col.isSortable   => " ↕"
            case _                        => ""
          val alignStyle =
            if col.alignRight then Style.textAlign(TextAlign.right)
            else Style.textAlign(TextAlign.left)

          val cell = th.cssClass("mp-dt-th").style(alignStyle)
          activeSort.fold(cell)(s => cell.aria("sort", if s.ascending then "ascending" else "descending"))(
            if col.isSortable then
              button
                .cssClass("mp-dt-th-btn")
                .style(
                  if col.alignRight then Style.justify(Justification.end)
                  else Style.justify(Justification.start)
                )
                .onClick(
                  state.updateAndGet { cur =>
                    val nextSort = cur.sort match
                      case Some(SortSpec(id, true)) if id == col.id  => Some(SortSpec(col.id, ascending = false))
                      case Some(SortSpec(id, false)) if id == col.id => None
                      case _                                         => Some(SortSpec(col.id, ascending = true))
                    cur.copy(sort = nextSort, page = 0)
                  }.unit
                )(s"${col.header}$indicator")
            else span(col.header)
          )
        }

      val headerRow: UI = tr(UI.fragment(headerCells*))

      val dataRows: Seq[UI] =
        if pageRows.isEmpty then
          List(
            tr(
              td.colspan(colCount)
                .cssClass("mp-dt-td")
                .style(Style.textAlign(TextAlign.center).padding(28.px, 16.px).color(inkMuted))(
                  emptyMessage
                )
            )
          )
        else
          pageRows.map { row =>
            val key        = rowKey(row)
            val isSelected = !st.isCreating && renderDetail.isDefined && st.selectedKey.contains(key)
            val rowClass   =
              if isSelected then "mp-dt-row mp-dt-row-selected"
              else if isRowClickable then "mp-dt-row"
              else ""

            val handleClick: Unit < Async =
              if renderDetail.isDefined then
                for
                  nextSt <- state.updateAndGet { cur =>
                    if !cur.isCreating && cur.selectedKey.contains(key) then cur.copy(selectedKey = None)
                    else cur.copy(selectedKey = Some(key), isCreating = false)
                  }
                  _ <- (onRowSelect, nextSt.selectedKey) match
                    case (Some(cb), Some(_)) => cb(row)
                    case _                   => Kyo.unit
                yield ()
              else
                onRowSelect match
                  case Some(cb) => cb(row)
                  case None     => Kyo.unit

            val rowCells: List[UI] =
              columns.map { col =>
                val alignStyle =
                  if col.alignRight then Style.textAlign(TextAlign.right)
                  else Style.textAlign(TextAlign.left)
                td.cssClass("mp-dt-td").style(alignStyle)(col.cell(row))
              }

            val line = tr.cssClass(rowClass).onClick(handleClick)
            (if isRowClickable then line.tabIndex(0).data("mp-activate", "true").aria("selected", isSelected.toString)
             else line) (UI.fragment(rowCells*))
          }

      UI.fragment(
        // Table Body
        div.cssClass("mp-dt-table-scroll")(
          UI.table.cssClass("mp-dt-table")(
            tbody(
              UI.fragment((headerRow +: dataRows)*)
            )
          )
        ),

        Pagination(sorted.size, st.page, st.pageSize)(page => state.updateAndGet(_.copy(page = page)).unit)
          .sizes(PageSizes, size => state.updateAndGet(_.copy(pageSize = size, page = 0)).unit)
          .ui
      )
    end renderList

    // External Header Bar (cleanly outside the Master-Detail surface)
    // Title/description block has flex: 1 1 0 & min-width: 0 so descriptions wrap cleanly
    // instead of pushing search/actions to a new line.
    val topToolbar: UI = div.cssClass("mp-dt-header-top")(
      title match
        case Some(t) =>
          div.cssClass("mp-dt-title-block")(
            h2(t).style(Style.margin(0.px).fontSize(20.px).fontWeight(FontWeight.w800).color(ink).lineHeight(1.25)),
            subtitle.map(sub => span(sub).style(smallText.lineHeight(1.4))).getOrElse(UI.empty)
          )
        case None => div.cssClass("mp-dt-title-block")(),
      div.cssClass("mp-dt-controls")(
        div.cssClass("mp-dt-search")(
          SearchField(
            FieldPort.of[String](
              s"$idPrefix-search",
              state.mapDistinct(_.search),
              v => state.updateAndGet(_.copy(search = v, page = 0)).unit
            ),
            searchPlaceholder
          ).placeholder(searchPlaceholder).small.ui
        ),
        headerExtra,
        createConfig match
          case Some(cfg) =>
            region(_.isCreating) { (isCreating, _) =>
              Button(cfg.buttonLabel).small
                .icon(if isCreating then Icon.Close else Icon.Plus)
                .tone(if isCreating then ButtonTone.Secondary else ButtonTone.Primary)
                .onClick(
                  state.updateAndGet { cur =>
                    if cur.isCreating then cur.copy(isCreating = false)
                    else cur.copy(isCreating = true, selectedKey = None)
                  }
                )
                .ui
            }
          case None => UI.empty
      )
    )

    def sidePane(st: State[K], labels: KitLabels): UI =
      if st.isCreating then
        createConfig.fold(UI.empty)(cfg =>
          SplitLayout.pane(h3.cssClass("mp-dt-pane-title")(cfg.title), closeSidePane)(
            cfg.renderForm(() => closeSidePane)
          )
        )
      else
        (selectedRow(st), renderDetail) match
          case (Some(row), Some(detail)) =>
            SplitLayout.pane(
              span(detailTitle.map(_(row)).getOrElse(labels.detail)),
              closeSidePane,
              onOpenFullScreen
                .map(open => Button(labels.fullView).ghost.small.icon(Icon.ExternalLink).onClick(open(row)).ui)
                .toSeq*
            )(detail(row))
          case _ => UI.empty

    KitDom.keepKeys()
    div.cssClass("mp-dt-root")(
      topToolbar,
      SplitLayout(tableId, state.mapDistinct(showsSidePane).prompt)(
        UI.fragment(filterBar, region(identity)(renderList))
      )(
        region(st => Option.when(showsSidePane(st))((st.selectedKey, st.isCreating))) {
          case (Some((key, isCreating)), labels) =>
            sidePane(State(selectedKey = key, isCreating = isCreating), labels)
          case (None, _) => UI.empty
        }
      )
    )
  end render
