package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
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
  */
object DataTable:

  final case class Column[T](
      id: String,
      header: String,
      cell: T => Node,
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
      buttonLabel: Node,
      title: Node,
      renderForm: (() => UIO[Unit]) => Node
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
  ): VarRef[State[K]] =
    VarRef(State[K](sort = defaultSort, pageSize = pageSize))

  /** @param tableId
    *   stable, page-unique id of this table (e.g. `orders.intake`), under which per-table UI preferences such as the
    *   master/detail split ratio ([[SplitRatio]]) are remembered
    */
  def render[T, K](
      tableId: String,
      rows: List[T],
      rowKey: T => K,
      columns: List[Column[T]],
      state: VarRef[State[K]],
      searchPlaceholder: String,
      matchesSearch: (T, String) => Boolean,
      title: Option[Node] = None,
      subtitle: Option[Node] = None,
      filterGroups: List[FilterGroup[T]] = Nil,
      renderDetail: Option[T => Node] = None,
      detailTitle: Option[T => String] = None,
      onRowSelect: Option[T => UIO[Unit]] = None,
      onOpenFullScreen: Option[T => UIO[Unit]] = None,
      createConfig: Option[CreateConfig] = None,
      headerExtra: Node = emptyNode,
      emptyMessage: String = "No items found",
      multiSelectThreshold: Int = 5,
      locale: Locale = Locale("en")
  ): Node =
    val labels = KitLabels.of(locale)

    div(
      display.contents,
      child <-- state.map({ st =>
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

        // 5. Detail / Create side pane state
        val selectedRow: Option[T] =
          if st.isCreating then None
          else st.selectedKey.flatMap(k => rows.find(r => rowKey(r) == k))
        val showCreatePane = st.isCreating && createConfig.isDefined
        val showDetailPane = showCreatePane || (selectedRow.isDefined && renderDetail.isDefined)
        val isRowClickable = renderDetail.isDefined || onRowSelect.isDefined

        def toggleFilterOption(groupId: String, optId: String): UIO[Unit] =
          state.updateAndGet { cur =>
            val curSet  = cur.activeFilters.getOrElse(groupId, Set.empty)
            val nextSet = if curSet.contains(optId) then curSet - optId else curSet + optId
            val nextMap =
              if nextSet.isEmpty then cur.activeFilters - groupId else cur.activeFilters + (groupId -> nextSet)
            cur.copy(activeFilters = nextMap, page = 0)
          }.unit

        def closeSidePane: UIO[Unit] =
          state.updateAndGet(_.copy(selectedKey = None, isCreating = false)).unit

        def renderFilterGroup(group: FilterGroup[T]): Node =
          val selectedIds = st.activeFilters.getOrElse(group.id, Set.empty)

          if group.options.size <= multiSelectThreshold then
            // Multi-select checkboxes (no counts)
            div(
              cls := "mp-dt-filter-group",
              span(cls := "mp-dt-filter-label", s"${group.label}:"),
              group.options.map { opt =>
                val checked = selectedIds.contains(opt.id)
                button(
                  cls := (if checked then "mp-dt-check mp-dt-check-active" else "mp-dt-check"),
                  onClick.run(toggleFilterOption(group.id, opt.id)),
                  span(
                    cls := (if checked then "mp-dt-check-box mp-dt-check-box-checked" else "mp-dt-check-box"),
                    if checked then "✓" else ""
                  ),
                  span(opt.label)
                )
              }
            )
          else
            // Multi-select searchable textfield + dropdown checklist (> 5 options)
            val isOpen       = st.openDropdown.contains(group.id)
            val searchTxt    = st.filterSearch.getOrElse(group.id, "")
            val qOpt         = searchTxt.trim.toLowerCase
            val matchingOpts =
              if qOpt.isEmpty then group.options
              else group.options.filter(_.label.toLowerCase.contains(qOpt))
            val selectedOpts = group.options.filter(o => selectedIds.contains(o.id))

            div(
              cls := "mp-dt-filter-group",
              span(cls := "mp-dt-filter-label", s"${group.label}:"),
              div(
                cls := "mp-dt-ms-wrap",
                div(
                  cls := "mp-dt-ms-box",
                  selectedOpts.map { opt =>
                    span(
                      cls := "mp-dt-ms-tag",
                      span(opt.label),
                      button(
                        backgroundColor := "transparent",
                        border          := "0 none transparent",
                        color           := brandDark,
                        padding         := "0 2px",
                        cursor          := "pointer",
                        fontSize        := "11px",
                        fontWeight      := "800",
                        onClick.run(toggleFilterOption(group.id, opt.id)),
                        "×"
                      )
                    )
                  },
                  input(
                    cls         := "mp-dt-ms-input",
                    value       := searchTxt,
                    placeholder := (if selectedOpts.isEmpty then labels.filterGroup(group.label)
                                    else labels.filterAdd),
                    onInput.mapToValue.runWith({ v =>
                      state.updateAndGet { cur =>
                        cur.copy(
                          filterSearch = cur.filterSearch + (group.id -> v),
                          openDropdown = Some(group.id)
                        )
                      }.unit
                    })
                  ),
                  button(
                    backgroundColor := "transparent",
                    border          := "0 none transparent",
                    color           := inkMuted,
                    padding         := "2px 4px",
                    cursor          := "pointer",
                    fontSize        := "11px",
                    fontWeight      := "700",
                    onClick.run(state.updateAndGet { cur =>
                      val nextOpen = if cur.openDropdown.contains(group.id) then None else Some(group.id)
                      cur.copy(openDropdown = nextOpen)
                    }.unit),
                    if isOpen then "▴" else "▾"
                  )
                ),
                if isOpen then
                  div(
                    cls := "mp-dt-ms-menu",
                    if matchingOpts.isEmpty then span(smallText, padding := "6px 8px", labels.noOptions)
                    else
                      div(
                        display.contents,
                        matchingOpts.map { opt =>
                          val checked = selectedIds.contains(opt.id)
                          button(
                            cls := "mp-dt-ms-option",
                            onClick.run(toggleFilterOption(group.id, opt.id)),
                            span(
                              cls := (if checked then "mp-dt-check-box mp-dt-check-box-checked"
                                      else "mp-dt-check-box"),
                              if checked then "✓" else ""
                            ),
                            span(opt.label)
                          )
                        }
                      )
                    ,
                    div(
                      rowBetween,
                      padding   := "6px 4px 2px 4px",
                      borderTop := s"1px solid ${Palette.edge}",
                      if selectedIds.nonEmpty then
                        button(
                          cls      := "mp-btn mp-btn-ghost mp-btn-sm",
                          padding  := "2px 8px",
                          fontSize := "11px",
                          onClick.run(
                            state
                              .updateAndGet(cur => cur.copy(activeFilters = cur.activeFilters - group.id, page = 0))
                              .unit
                          ),
                          labels.clear
                        )
                      else span(""),
                      button(
                        cls      := "mp-btn mp-btn-primary mp-btn-sm",
                        padding  := "2px 10px",
                        fontSize := "11px",
                        onClick.run(
                          state
                            .updateAndGet(cur =>
                              cur.copy(openDropdown = None, filterSearch = cur.filterSearch - group.id)
                            )
                            .unit
                        ),
                        labels.done
                      )
                    )
                  )
                else emptyNode
              )
            )

        val headerCells: List[Node] =
          columns.map { col =>
            val activeSort = st.sort.filter(_.columnId == col.id)
            val indicator  = activeSort match
              case Some(SortSpec(_, true))  => " ↑"
              case Some(SortSpec(_, false)) => " ↓"
              case None if col.isSortable   => " ↕"
              case _                        => ""
            val alignStyle =
              if col.alignRight then Seq(textAlign := "right")
              else Seq(textAlign                   := "left")

            th(
              cls := "mp-dt-th",
              alignStyle,
              if col.isSortable then
                button(
                  cls := "mp-dt-th-btn",
                  if col.alignRight then Seq(justifyContent := "flex-end")
                  else Seq(justifyContent                   := "flex-start"),
                  onClick.run(state.updateAndGet { cur =>
                    val nextSort = cur.sort match
                      case Some(SortSpec(id, true)) if id == col.id  => Some(SortSpec(col.id, ascending = false))
                      case Some(SortSpec(id, false)) if id == col.id => None
                      case _                                         => Some(SortSpec(col.id, ascending = true))
                    cur.copy(sort = nextSort, page = 0)
                  }.unit),
                  s"${col.header}$indicator"
                )
              else span(col.header)
            )
          }

        val headerRow: Node = tr(headerCells)

        val dataRows: List[Node] =
          if pageRows.isEmpty then
            List(
              tr(
                td(
                  colSpan   := colCount,
                  cls       := "mp-dt-td",
                  textAlign := "center",
                  padding   := "28px 16px",
                  color     := inkMuted,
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

              val handleClick: UIO[Unit] =
                if renderDetail.isDefined then
                  for
                    nextSt <- state.updateAndGet { cur =>
                      if !cur.isCreating && cur.selectedKey.contains(key) then cur.copy(selectedKey = None)
                      else cur.copy(selectedKey = Some(key), isCreating = false)
                    }
                    _ <- (onRowSelect, nextSt.selectedKey) match
                      case (Some(cb), Some(_)) => cb(row)
                      case _                   => ZIO.unit
                  yield ()
                else
                  onRowSelect match
                    case Some(cb) => cb(row)
                    case None     => ZIO.unit

              val rowCells: List[Node] =
                columns.map { col =>
                  val alignStyle =
                    if col.alignRight then Seq(textAlign := "right")
                    else Seq(textAlign                   := "left")
                  td(cls := "mp-dt-td", alignStyle, col.cell(row))
                }

              tr(cls := rowClass, onClick.run(handleClick), rowCells)
            }

        val anyFilterActive = st.activeFilters.values.exists(_.nonEmpty)

        // External Header Bar (cleanly outside the Master-Detail surface)
        // Title/description block has flex: 1 1 0 & min-width: 0 so descriptions wrap cleanly
        // instead of pushing search/actions to a new line.
        val topToolbar: Node = div(
          cls := "mp-dt-header-top",
          title match
            case Some(t) =>
              div(
                cls := "mp-dt-title-block",
                h2(margin := "0", fontSize := "20px", fontWeight := "800", color := ink, lineHeight := "1.25", t),
                subtitle.map(sub => span(smallText, lineHeight := "1.4", sub)).getOrElse(emptyNode)
              )
            case None => div(cls := "mp-dt-title-block"),
          div(
            cls := "mp-dt-controls",
            input(
              typ         := "search",
              cls         := "mp-input",
              width       := "230px",
              minWidth    := "160px",
              maxWidth    := "300px",
              padding     := "7px 11px",
              fontSize    := "13px",
              value       := st.search,
              placeholder := searchPlaceholder,
              onInput.mapToValue.runWith(v => state.updateAndGet(_.copy(search = v, page = 0)).unit)
            ),
            headerExtra,
            createConfig match
              case Some(cfg) =>
                button(
                  cls := (if showCreatePane then "mp-btn mp-btn-secondary mp-btn-sm"
                          else "mp-btn mp-btn-primary mp-btn-sm"),
                  whiteSpace := "nowrap",
                  onClick.run(state.updateAndGet { cur =>
                    if cur.isCreating then cur.copy(isCreating = false)
                    else cur.copy(isCreating = true, selectedKey = None)
                  }.unit),
                  cfg.buttonLabel
                )
              case None => emptyNode
          )
        )

        val masterPaneContent: Node = div(
          display.contents,
          if filterGroups.nonEmpty then
            div(
              cls := "mp-dt-header-filters",
              filterGroups.map(renderFilterGroup),
              if anyFilterActive then
                button(
                  cls      := "mp-btn mp-btn-ghost mp-btn-sm",
                  padding  := "3px 8px",
                  fontSize := "12px",
                  color    := brand,
                  onClick.run(
                    state
                      .updateAndGet(
                        _.copy(activeFilters = Map.empty, filterSearch = Map.empty, openDropdown = None, page = 0)
                      )
                      .unit
                  ),
                  labels.clearFilters
                )
              else emptyNode
            )
          else emptyNode,
          div(cls := "mp-dt-table-scroll", table(cls := "mp-dt-table", tbody(headerRow :: dataRows))),
          if total > 0 then
            val fromNum = startIdx + 1
            val toNum   = (startIdx + pageRows.size).min(total)
            div(
              cls := "mp-dt-pager",
              span(smallText, labels.showing(fromNum, toNum, total)),
              div(
                flexDirection.row,
                alignItems := "center",
                gap        := "8px",
                flexWrap   := "wrap",
                div(
                  flexDirection.row,
                  alignItems := "center",
                  gap        := "4px",
                  span(smallText, labels.perPage),
                  List(10, 25, 50).map { ps =>
                    button(
                      cls := (if pageSize == ps then "mp-btn mp-btn-primary mp-btn-sm"
                              else "mp-btn mp-btn-ghost mp-btn-sm"),
                      padding  := "3px 8px",
                      fontSize := "12px",
                      onClick.run(state.updateAndGet(_.copy(pageSize = ps, page = 0)).unit),
                      ps.toString
                    )
                  }
                ),
                if totalPages > 1 then
                  div(
                    flexDirection.row,
                    alignItems := "center",
                    gap        := "6px",
                    button(
                      cls      := "mp-btn mp-btn-secondary mp-btn-sm",
                      disabled := (safePage <= 0),
                      onClick.run(state.updateAndGet(cur => cur.copy(page = (cur.page - 1).max(0))).unit),
                      labels.prev
                    ),
                    span(smallText, fontWeight := "700", s"${safePage + 1} / $totalPages"),
                    button(
                      cls      := "mp-btn mp-btn-secondary mp-btn-sm",
                      disabled := (safePage >= totalPages - 1),
                      onClick.run(state.updateAndGet(cur => cur.copy(page = (cur.page + 1).min(totalPages - 1))).unit),
                      labels.next
                    )
                  )
                else emptyNode
              )
            )
          else emptyNode
        )

        // Draggable & Keyboard-Accessible Resizable Splitter between Master and Detail
        val splitter: Node =
          if showDetailPane then
            div(
              display.contents,
              child <-- SplitRatio
                .current(tableId)
                .map({ pct =>
                  div(
                    cls                        := "mp-dt-splitter",
                    role                       := "separator",
                    tabIndex                   := 0,
                    aria.orientation           := "vertical",
                    aria.valueMin              := SplitRatio.MinPct.toDouble,
                    aria.valueMax              := SplitRatio.MaxPct.toDouble,
                    aria.valueNow              := pct.toDouble,
                    aria.label                 := labels.resizePanes,
                    dataAttr("mp-dt-splitter") := tableId,
                    onKeyDown.runWith({ ev =>
                      ev.key match
                        case "ArrowLeft"      => SplitRatio.adjust(tableId, -SplitRatio.StepPct)
                        case "ArrowRight"     => SplitRatio.adjust(tableId, SplitRatio.StepPct)
                        case "Home" | "Enter" => SplitRatio.reset(tableId)
                        case _                => ZIO.unit
                    }),
                    div(cls := "mp-dt-splitter-grip")
                  )
                })
            )
          else emptyNode

        // Integrated Right Detail / Create Pane (scrollable single-column body on desktop; full-screen on mobile)
        val sidePane: Node =
          if showCreatePane then
            createConfig match
              case Some(cfg) =>
                div(
                  cls                      := "mp-dt-detail-pane",
                  dataAttr("mp-dt-detail") := "true",
                  div(
                    cls := "mp-dt-detail-header",
                    div(
                      rowSm,
                      button(
                        cls := "mp-btn mp-btn-secondary mp-btn-sm mp-dt-mobile-back",
                        onClick.run(closeSidePane),
                        Icons(Icons.Icon.ArrowLeft, 15),
                        span(labels.back)
                      ),
                      h3(margin := "0", fontSize := "15px", fontWeight := "800", color := ink, cfg.title)
                    ),
                    button(
                      cls        := "mp-icon-btn mp-icon-btn-sm",
                      aria.label := labels.close,
                      onClick.run(closeSidePane),
                      Icons(Icons.Icon.Close, 16)
                    )
                  ),
                  div(cls := "mp-dt-detail-body", cfg.renderForm(() => closeSidePane))
                )
              case None => emptyNode
          else
            (selectedRow, renderDetail) match
              case (Some(row), Some(detailFn)) =>
                val paneHeading = detailTitle.map(_(row)).getOrElse(labels.detail)
                div(
                  cls                      := "mp-dt-detail-pane",
                  dataAttr("mp-dt-detail") := "true",
                  div(
                    cls := "mp-dt-detail-header",
                    div(
                      rowSm,
                      minWidth := "0",
                      button(
                        cls := "mp-btn mp-btn-secondary mp-btn-sm mp-dt-mobile-back",
                        onClick.run(closeSidePane),
                        Icons(Icons.Icon.ArrowLeft, 15),
                        span(labels.back)
                      ),
                      span(fontSize := "12px", fontWeight := "700", color := inkMuted, paneHeading)
                    ),
                    div(
                      rowXs,
                      flexShrink := 0.0,
                      onOpenFullScreen match
                        case Some(openFull) =>
                          button(
                            cls        := "mp-btn mp-btn-ghost mp-btn-sm",
                            padding    := "4px 9px",
                            fontSize   := "12px",
                            whiteSpace := "nowrap",
                            onClick.run(openFull(row)),
                            labels.fullView
                          )
                        case None => emptyNode,
                      button(
                        cls        := "mp-icon-btn mp-icon-btn-sm",
                        aria.label := labels.close,
                        onClick.run(closeSidePane),
                        Icons(Icons.Icon.Close, 16)
                      )
                    )
                  ),
                  div(cls := "mp-dt-detail-body", detailFn(row))
                )
              case _ => emptyNode

        div(
          cls := "mp-dt-root",
          topToolbar,
          div(
            cls                          := "mp-dt-split",
            dataAttr("mp-dt-split-root") := "true",
            if showDetailPane then
              div(
                cls                      := "mp-dt-list-pane mp-dt-list-pane-split",
                dataAttr("mp-dt-master") := "true",
                flexBasis <-- SplitRatio.current(tableId).map(pct => s"$pct%"),
                masterPaneContent
              )
            else div(cls := "mp-dt-list-pane", dataAttr("mp-dt-master") := "true", masterPaneContent),
            splitter,
            sidePane
          )
        )
      })
    )
