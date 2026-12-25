package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.components.SignalOps.{mapDistinct, prompt}
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Universal responsive Master-Detail DataTable component (Vaadin Master-Detail style)
  * for Storefront & Backoffice views.
  *
  * Features:
  *   - External header toolbar above the Master-Detail surface: wrapping headline/subtitle on
  *     the left (`min-width: 0`) so descriptions wrap instead of pushing Search onto a new line;
  *     Search, extra controls, and Add button cleanly aligned on the right.
  *   - Single unified Master-Detail surface container (not two separate cards) with a draggable
  *     and keyboard-accessible vertical resizable splitter (`mp-dt-splitter`) between Master & Detail; the chosen
  *     ratio is kept per table (`tableId`) in the persisted [[SplitRatio]], so it survives row changes, views and
  *     reloads.
  *   - Multi-select filters with NO counts:
  *       - `<= multiSelectThreshold` (default 5) options: checkbox toggles
  *       - `> multiSelectThreshold` options: searchable multi-select tag textfield + dropdown checklist
  *   - Responsive Master-Detail:
  *       - Desktop (> 960px): 100% width table when unselected; resizable side-by-side split
  *         with independently scrollable single-column detail pane when a row is selected or creating.
  *       - Mobile (<= 960px): hides table & splitter and opens detail/create pane full-width with Back button.
  *   - Optional `onOpenFullScreen` adds a `⤢ Full View` navigation button in the detail bar.
  *   - Optional `createConfig` opens the new-item form directly inside the detail pane.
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

    def toggleFilterOption(groupId: String, optId: String): Unit < Async =
      state.updateAndGet { cur =>
        val curSet  = cur.activeFilters.getOrElse(groupId, Set.empty)
        val nextSet = if curSet.contains(optId) then curSet - optId else curSet + optId
        val nextMap =
          if nextSet.isEmpty then cur.activeFilters - groupId else cur.activeFilters + (groupId -> nextSet)
        cur.copy(activeFilters = nextMap, page = 0)
      }.unit

    def closeSidePane: Unit < Async =
      state.updateAndGet(_.copy(selectedKey = None, isCreating = false)).unit

    def selectedRow(st: State[K]): Option[T] =
      if st.isCreating then None else st.selectedKey.flatMap(k => rows.find(r => rowKey(r) == k))
    def showsSidePane(st: State[K]): Boolean =
      (st.isCreating && createConfig.isDefined) || (selectedRow(st).isDefined && renderDetail.isDefined)

    def checkBox(checked: Boolean): UI =
      span(if checked then "✓" else "")
        .cssClass(if checked then "mp-dt-check-box mp-dt-check-box-checked" else "mp-dt-check-box")

    // Multi-select checkboxes (no counts)
    def checkFilter(group: FilterGroup[T]): UI =
      region(_.activeFilters.getOrElse(group.id, Set.empty)) { (selectedIds, _) =>
        UI.fragment(
          group.options.map { opt =>
            val checked = selectedIds.contains(opt.id)
            button
              .cssClass(if checked then "mp-dt-check mp-dt-check-active" else "mp-dt-check")
              .onClick(toggleFilterOption(group.id, opt.id))(checkBox(checked), span(opt.label))
          }*
        )
      }

    // Tags of the chosen options, and a search box with a dropdown checklist
    def searchFilter(group: FilterGroup[T]): UI =
      def filterLabel: Signal[String] = i18n.locale.map(l => KitLabels.of(l).filterGroup(group.label))
      val port                        = FieldPort.of[String](
        s"$idPrefix-filter-${group.id}",
        state.mapDistinct(_.filterSearch.getOrElse(group.id, "")),
        v =>
          state.updateAndGet { cur =>
            cur.copy(
              filterSearch = cur.filterSearch + (group.id -> v),
              openDropdown = if v.isEmpty then cur.openDropdown else Some(group.id)
            )
          }.unit
      )
      UI.fragment(
        region(_.activeFilters.getOrElse(group.id, Set.empty)) { (selectedIds, labels) =>
          UI.fragment(
            group.options
              .filter(o => selectedIds.contains(o.id))
              .map { opt =>
                span.cssClass("mp-dt-ms-tag")(
                  span(opt.label),
                  button
                    .cssClass("mp-dt-ms-tag-remove")
                    .aria("label", labels.clearField(opt.label))
                    .onClick(toggleFilterOption(group.id, opt.id))("×")
                )
              }*
          )
        },
        div.cssClass("mp-dt-ms-wrap")(
          SearchField(port, filterLabel)
            .placeholder(
              state
                .mapDistinct(_.activeFilters.contains(group.id))
                .combineLatest(i18n.locale)
                .map((hasChoice, l) =>
                  if hasChoice then KitLabels.of(l).filterAdd else KitLabels.of(l).filterGroup(group.label)
                )
            )
            .small
            .action(region(_.openDropdown.contains(group.id)) { (isOpen, labels) =>
              FieldChrome.boxButton(
                if isOpen then Icon.ChevronUp else Icon.ChevronDown,
                labels.filterGroup(group.label),
                state
                  .updateAndGet(cur =>
                    cur.copy(openDropdown = if cur.openDropdown.contains(group.id) then None else Some(group.id))
                  )
                  .unit
              )
            })
            .ui,
          region(st =>
            Option.when(st.openDropdown.contains(group.id))(
              (st.filterSearch.getOrElse(group.id, ""), st.activeFilters.getOrElse(group.id, Set.empty))
            )
          ) {
            case (Some((search, selectedIds)), labels) => filterMenu(group, search, selectedIds, labels)
            case (None, _)                             => UI.empty
          }
        )
      )

    def filterMenu(group: FilterGroup[T], search: String, selectedIds: Set[String], labels: KitLabels): UI =
      val q        = search.trim.toLowerCase
      val matching = group.options.filter(_.label.toLowerCase.contains(q))
      div.cssClass("mp-dt-ms-menu")(
        if matching.isEmpty then span(labels.noOptions).style(smallText.padding(6.px, 8.px))
        else
          UI.fragment(
            matching.map { opt =>
              button
                .cssClass("mp-dt-ms-option")
                .onClick(toggleFilterOption(group.id, opt.id))(checkBox(selectedIds.contains(opt.id)), span(opt.label))
            }*
          )
        ,
        div.style(rowBetween.padding(6.px, 4.px, 2.px, 4.px).borderTop(1.px, Palette.border))(
          if selectedIds.nonEmpty then
            Button(labels.clear).ghost.extraSmall
              .onClick(state.updateAndGet(cur => cur.copy(activeFilters = cur.activeFilters - group.id, page = 0)))
              .ui
          else span(""),
          Button(labels.done).primary.extraSmall
            .onClick(
              state.updateAndGet(cur => cur.copy(openDropdown = None, filterSearch = cur.filterSearch - group.id))
            )
            .ui
        )
      )

    val filterBar: UI =
      if filterGroups.isEmpty then UI.empty
      else
        div.cssClass("mp-dt-header-filters")(
          UI.fragment(filterGroups.map { group =>
            div.cssClass("mp-dt-filter-group")(
              span(s"${group.label}:").cssClass("mp-dt-filter-label"),
              if group.options.size <= multiSelectThreshold then checkFilter(group) else searchFilter(group)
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
      val pageSize   = st.pageSize.max(1)
      val total      = sorted.size
      val totalPages = ((total + pageSize - 1) / pageSize).max(1)
      val safePage   = st.page.max(0).min(totalPages - 1)
      val startIdx   = safePage * pageSize
      val pageRows   = sorted.slice(startIdx, startIdx + pageSize)
      val colCount   = columns.size.max(1)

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

          th.cssClass("mp-dt-th")
            .style(alignStyle)(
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

      val dataRows: List[UI] =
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

            tr.cssClass(rowClass).onClick(handleClick)(UI.fragment(rowCells*))
          }

      UI.fragment(
        // Table Body
        div.cssClass("mp-dt-table-scroll")(
          UI.table.cssClass("mp-dt-table")(
            tbody(
              UI.fragment((headerRow :: dataRows)*)
            )
          )
        ),

        // Pagination Footer
        if total > 0 then
          val fromNum = startIdx + 1
          val toNum   = (startIdx + pageRows.size).min(total)
          div.cssClass("mp-dt-pager")(
            span(
              labels.showing(fromNum, toNum, total)
            ).style(smallText),
            div.style(Style.row.align(Alignment.center).gap(8.px).flexWrap(FlexWrap.wrap))(
              div.style(Style.row.align(Alignment.center).gap(4.px))(
                span(labels.perPage).style(smallText),
                UI.fragment(
                  List(10, 25, 50).map { ps =>
                    Button(ps.toString).ghost.extraSmall
                      .pressed(pageSize == ps)
                      .onClick(state.updateAndGet(_.copy(pageSize = ps, page = 0)))
                      .ui
                  }*
                )
              ),
              if totalPages > 1 then
                div.style(Style.row.align(Alignment.center).gap(6.px))(
                  Button(labels.prev).small
                    .disabled(safePage <= 0)
                    .onClick(state.updateAndGet(cur => cur.copy(page = (cur.page - 1).max(0))))
                    .ui,
                  span(s"${safePage + 1} / $totalPages").style(smallText.fontWeight(FontWeight.w700)),
                  Button(labels.next).small
                    .disabled(safePage >= totalPages - 1)
                    .onClick(state.updateAndGet(cur => cur.copy(page = (cur.page + 1).min(totalPages - 1))))
                    .ui
                )
              else UI.empty
            )
          )
        else UI.empty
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

    // Draggable & Keyboard-Accessible Resizable Splitter between Master and Detail
    def splitter(labels: KitLabels): UI =
      SplitRatio.current(tableId).render { pct =>
        div
          .cssClass("mp-dt-splitter")
          .role("separator")
          .tabIndex(0)
          .aria("orientation", "vertical")
          .aria("valuemin", SplitRatio.MinPct.toString)
          .aria("valuemax", SplitRatio.MaxPct.toString)
          .aria("valuenow", pct.toString)
          .aria("label", labels.resizePanes)
          .data("mp-dt-splitter", tableId)
          .onKeyDown { ev =>
            ev.key match
              case UI.Keyboard.ArrowLeft                => SplitRatio.adjust(tableId, -SplitRatio.StepPct)
              case UI.Keyboard.ArrowRight               => SplitRatio.adjust(tableId, SplitRatio.StepPct)
              case UI.Keyboard.Home | UI.Keyboard.Enter => SplitRatio.reset(tableId)
              case _                                    => Kyo.unit
          }(
            div.cssClass("mp-dt-splitter-grip")()
          )
      }

    def backButton(labels: KitLabels): UI =
      Button(labels.back).small.icon(Icon.ArrowLeft).layout("mp-dt-mobile-back").onClick(closeSidePane).ui
    def closeButton(labels: KitLabels): UI = IconButton(Icon.Close, labels.close).small.onClick(closeSidePane).ui

    // Integrated Right Detail / Create Pane (scrollable single-column body on desktop; full-screen on mobile)
    def sidePane(st: State[K], labels: KitLabels): UI =
      if st.isCreating then
        createConfig match
          case Some(cfg) =>
            div
              .cssClass("mp-dt-detail-pane")
              .data("mp-dt-detail", "true")(
                div.cssClass("mp-dt-detail-header")(
                  div.style(rowSm)(
                    backButton(labels),
                    h3(cfg.title).style(Style.margin(0.px).fontSize(15.px).fontWeight(FontWeight.w800).color(ink))
                  ),
                  closeButton(labels)
                ),
                div.cssClass("mp-dt-detail-body")(
                  cfg.renderForm(() => closeSidePane)
                )
              )
          case None => UI.empty
      else
        (selectedRow(st), renderDetail) match
          case (Some(row), Some(detailFn)) =>
            val paneHeading = detailTitle.map(_(row)).getOrElse(labels.detail)
            div
              .cssClass("mp-dt-detail-pane")
              .data("mp-dt-detail", "true")(
                div.cssClass("mp-dt-detail-header")(
                  div.style(rowSm.minWidth(0.px))(
                    backButton(labels),
                    span(paneHeading).style(Style.fontSize(12.px).fontWeight(FontWeight.w700).color(inkMuted))
                  ),
                  div.style(rowXs.flexShrink(0.0))(
                    onOpenFullScreen match
                      case Some(openFull) =>
                        Button(labels.fullView).ghost.small.onClick(openFull(row)).ui
                      case None => UI.empty,
                    closeButton(labels)
                  )
                ),
                div.cssClass("mp-dt-detail-body")(
                  detailFn(row)
                )
              )
          case _ => UI.empty

    div.cssClass("mp-dt-root")(
      topToolbar,
      div
        .cssClass("mp-dt-split")
        .data("mp-dt-split-root", "true")(
          region(showsSidePane) { (isSplit, _) =>
            val content = UI.fragment(filterBar, region(identity)(renderList))
            if isSplit then
              div
                .cssClass("mp-dt-list-pane mp-dt-list-pane-split")
                .data("mp-dt-master", "true")(content)
                .style(SplitRatio.current(tableId).map(pct => Style.flexBasis(pct.pct)))
            else div.cssClass("mp-dt-list-pane").data("mp-dt-master", "true")(content)
          },
          region(st => Option.when(showsSidePane(st))((st.selectedKey, st.isCreating))) {
            case (Some((key, isCreating)), labels) =>
              UI.fragment(splitter(labels), sidePane(State(selectedKey = key, isCreating = isCreating), labels))
            case (None, _) => UI.empty
          }
        )
    )
  end render
