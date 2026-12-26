package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.IO
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run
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
      buttonLabel: Live[String],
      title: UI,
      renderForm: (() => IO[Unit]) => UI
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
  ): IO[Ref[State[K]]] =
    Ref.init(State[K](sort = defaultSort, pageSize = pageSize))

  /** @param tableId
    *   stable, page-unique id of this table (e.g. `orders.intake`), under which per-table UI preferences such as the
    *   master/detail split ratio ([[SplitRatio]]) are remembered
    */
  def render[T, K](
      tableId: String,
      rows: List[T],
      rowKey: T => K,
      columns: List[Column[T]],
      state: Ref[State[K]],
      searchPlaceholder: Live[String],
      matchesSearch: (T, String) => Boolean,
      title: Option[UI] = None,
      subtitle: Option[UI] = None,
      filterGroups: List[FilterGroup[T]] = Nil,
      renderDetail: Option[T => UI] = None,
      detailTitle: Option[T => String] = None,
      onRowSelect: Option[T => IO[Unit]] = None,
      onOpenFullScreen: Option[T => IO[Unit]] = None,
      createConfig: Option[CreateConfig] = None,
      headerExtra: UI = UI.empty,
      emptyMessage: String = "No items found",
      multiSelectThreshold: Int = 5
  )(using i18n: AppI18n[?]): UI =
    // Several regions, so that typing into the search box or into a form in the side pane is not disturbed by the rest.
    def label(text: KitLabels => String): Signal[String] = i18n.locale.map(l => text(KitLabels.of(l)))

    val isRowClickable = renderDetail.isDefined || onRowSelect.isDefined

    val pane: Signal[Pane[K]] = state.signal.map { st =>
      if st.isCreating then if createConfig.isDefined then Pane.Create else Pane.Closed
      else
        st.selectedKey
          .filter(k => renderDetail.isDefined && rows.exists(r => rowKey(r) == k))
          .fold(Pane.Closed)(Pane.Detail(_))
    }.distinct
    val hasPane = pane.map(_ != Pane.Closed).distinct

    def toggleFilterOption(groupId: String, optId: String): IO[Unit] =
      state.update { cur =>
        val curSet  = cur.activeFilters.getOrElse(groupId, Set.empty)
        val nextSet = if curSet.contains(optId) then curSet - optId else curSet + optId
        val nextMap =
          if nextSet.isEmpty then cur.activeFilters - groupId else cur.activeFilters + (groupId -> nextSet)
        cur.copy(activeFilters = nextMap, page = 0)
      }

    def closeSidePane: IO[Unit] = state.update(_.copy(selectedKey = None, isCreating = false))

    // Integrated Checkbox & Multi-Select Filters Bar at top of master pane
    def filterBar(
        activeFilters: Map[String, Set[String]],
        filterSearch: Map[String, String],
        openDropdown: Option[String]
    ): UI =
      def renderFilterGroup(group: FilterGroup[T]): UI =
        val selectedIds = activeFilters.getOrElse(group.id, Set.empty)

        if group.options.size <= multiSelectThreshold then
          // Multi-select checkboxes (no counts)
          div(
            cls := "mp-dt-filter-group",
            span(cls := "mp-dt-filter-label", s"${group.label}:"),
            UI.fragment(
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
              }*
            )
          )
        else
          // Multi-select searchable textfield + dropdown checklist (> 5 options)
          val isOpen       = openDropdown.contains(group.id)
          val searchTxt    = filterSearch.getOrElse(group.id, "")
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
                UI.fragment(
                  selectedOpts.map { opt =>
                    span(
                      cls := "mp-dt-ms-tag",
                      span(opt.label),
                      button(
                        backgroundColor := "transparent",
                        border          := s"0 none transparent",
                        color           := brandDark,
                        padding         := "0 2px",
                        cursor          := "pointer",
                        fontSize        := "11px",
                        fontWeight      := "800",
                        onClick.run(toggleFilterOption(group.id, opt.id)),
                        "×"
                      )
                    )
                  }*
                ),
                input(
                  cls := "mp-dt-ms-input",
                  bindValue(searchTxt),
                  placeholder <-- label(l => if selectedOpts.isEmpty then l.filterGroup(group.label) else l.filterAdd),
                  onInput.mapToValue.runWith({ v =>
                    state.update { cur =>
                      cur.copy(
                        filterSearch = cur.filterSearch + (group.id -> v),
                        openDropdown = Some(group.id)
                      )
                    }
                  })
                ),
                button(
                  backgroundColor := "transparent",
                  border          := s"0 none transparent",
                  color           := inkMuted,
                  padding         := "2px 4px",
                  cursor          := "pointer",
                  fontSize        := "11px",
                  fontWeight      := "700",
                  onClick.run(state.update { cur =>
                    val nextOpen = if cur.openDropdown.contains(group.id) then None else Some(group.id)
                    cur.copy(openDropdown = nextOpen)
                  }),
                  if isOpen then "▴" else "▾"
                )
              ),
              if isOpen then
                div(
                  cls := "mp-dt-ms-menu",
                  if matchingOpts.isEmpty then span(cls := "mp-small", padding := "6px 8px", label(_.noOptions))
                  else
                    UI.fragment(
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
                      }*
                    )
                  ,
                  div(
                    cls       := "mp-row-between",
                    padding   := "6px 4px 2px 4px",
                    borderTop := s"1px solid ${Palette.borderDefault}",
                    if selectedIds.nonEmpty then
                      Button(label(_.clear))(
                        _.ghost,
                        _.extraSmall,
                        onClick.run(
                          state.update(cur => cur.copy(activeFilters = cur.activeFilters - group.id, page = 0))
                        )
                      )
                    else span(""),
                    Button(label(_.done))(
                      _.primary,
                      _.extraSmall,
                      onClick.run(
                        state.update(cur => cur.copy(openDropdown = None, filterSearch = cur.filterSearch - group.id))
                      )
                    )
                  )
                )
              else UI.empty
            )
          )

      div(
        cls := "mp-dt-header-filters",
        UI.fragment(filterGroups.map(renderFilterGroup)*),
        if activeFilters.values.exists(_.nonEmpty) then
          Button(label(_.clearFilters))(
            _.ghost,
            _.extraSmall,
            onClick.run(
              state.update(
                _.copy(activeFilters = Map.empty, filterSearch = Map.empty, openDropdown = None, page = 0)
              )
            )
          )
        else UI.empty
      )
    end filterBar

    def tableAndPager(st: State[K]): UI =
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

      val headerCells: List[UI] =
        columns.map { col =>
          val activeSort = st.sort.filter(_.columnId == col.id)
          val indicator  = activeSort match
            case Some(SortSpec(_, true))  => " ↑"
            case Some(SortSpec(_, false)) => " ↓"
            case None if col.isSortable   => " ↕"
            case _                        => ""
          val alignStyle =
            if col.alignRight then textAlign := "right"
            else textAlign                   := "left"

          th(
            cls := "mp-dt-th",
            alignStyle,
            if col.isSortable then
              button(
                cls            := "mp-dt-th-btn",
                justifyContent := (if col.alignRight then "flex-end" else "flex-start"),
                onClick.run(state.update { cur =>
                  val nextSort = cur.sort match
                    case Some(SortSpec(id, true)) if id == col.id  => Some(SortSpec(col.id, ascending = false))
                    case Some(SortSpec(id, false)) if id == col.id => None
                    case _                                         => Some(SortSpec(col.id, ascending = true))
                  cur.copy(sort = nextSort, page = 0)
                }),
                s"${col.header}$indicator"
              )
            else span(col.header)
          )
        }

      val headerRow: UI = tr(UI.fragment(headerCells*))

      val dataRows: List[UI] =
        if pageRows.isEmpty then
          List(
            tr(
              td(
                colSpan.bind(colCount),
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

            val handleClick: IO[Unit] =
              if renderDetail.isDefined then
                for
                  nextSt <- state.updateAndGet { cur =>
                    if !cur.isCreating && cur.selectedKey.contains(key) then cur.copy(selectedKey = None)
                    else cur.copy(selectedKey = Some(key), isCreating = false)
                  }
                  _ <- (onRowSelect, nextSt.selectedKey) match
                    case (Some(cb), Some(_)) => cb(row)
                    case _                   => IO.unit
                yield ()
              else
                onRowSelect match
                  case Some(cb) => cb(row)
                  case None     => IO.unit

            val rowCells: List[UI] =
              columns.map { col =>
                val alignStyle =
                  if col.alignRight then textAlign := "right"
                  else textAlign                   := "left"
                td(cls := "mp-dt-td", alignStyle, col.cell(row))
              }

            tr(cls := rowClass, onClick.run(handleClick), UI.fragment(rowCells*))
          }

      UI.fragment(
        // Table Body
        div(cls := "mp-dt-table-scroll", table(cls := "mp-dt-table", tbody(UI.fragment((headerRow :: dataRows)*)))),

        // Pagination Footer
        if total > 0 then
          val fromNum = startIdx + 1
          val toNum   = (startIdx + pageRows.size).min(total)
          div(
            cls := "mp-dt-pager",
            span(cls := "mp-small", label(_.showing(fromNum, toNum, total))),
            div(
              flexDirection.row,
              alignItems := "center",
              gap        := "8px",
              flexWrap   := "wrap",
              div(
                flexDirection.row,
                alignItems := "center",
                gap        := "4px",
                span(cls := "mp-small", label(_.perPage)),
                UI.fragment(
                  List(10, 25, 50).map { ps =>
                    Button(ps.toString)(
                      _.ghost,
                      _.extraSmall,
                      _.pressed := pageSize == ps,
                      onClick.run(state.update(_.copy(pageSize = ps, page = 0)))
                    )
                  }*
                )
              ),
              if totalPages > 1 then
                div(
                  flexDirection.row,
                  alignItems := "center",
                  gap        := "6px",
                  Button(label(_.prev))(
                    _.small,
                    _.disabled := safePage <= 0,
                    onClick.run(state.update(cur => cur.copy(page = (cur.page - 1).max(0))))
                  ),
                  span(cls := "mp-small", fontWeight := "700", s"${safePage + 1} / $totalPages"),
                  Button(label(_.next))(
                    _.small,
                    _.disabled := safePage >= totalPages - 1,
                    onClick.run(state.update(cur => cur.copy(page = (cur.page + 1).min(totalPages - 1))))
                  )
                )
              else UI.empty
            )
          )
        else UI.empty
      )
    end tableAndPager

    // Draggable & Keyboard-Accessible Resizable Splitter between Master and Detail
    def splitter: UI =
      SplitRatio.current(tableId).render { pct =>
        div(
          cls                  := "mp-dt-splitter",
          role                 := "separator",
          tabIndex             := 0,
          aria.orientation     := "vertical",
          ariaAttr("valuemin") := SplitRatio.MinPct.toString,
          ariaAttr("valuemax") := SplitRatio.MaxPct.toString,
          ariaAttr("valuenow") := pct.toString,
          aria.label <-- label(_.resizePanes),
          dataAttr("mp-dt-splitter") := tableId,
          onKeyDown --> { ev =>
            Keyboard.of(ev) match
              case Keyboard.ArrowLeft =>
                ev.preventDefault()
                Run.now(SplitRatio.adjust(tableId, -SplitRatio.StepPct))
              case Keyboard.ArrowRight =>
                ev.preventDefault()
                Run.now(SplitRatio.adjust(tableId, SplitRatio.StepPct))
              case Keyboard.Home | Keyboard.Enter =>
                ev.preventDefault()
                Run.now(SplitRatio.reset(tableId))
              case _ => ()
          },
          div(cls := "mp-dt-splitter-grip")
        )
      }

    def sidePane(heading: UI, actions: UI, body: UI): UI =
      div(
        cls                      := "mp-dt-detail-pane",
        dataAttr("mp-dt-detail") := "true",
        div(
          cls := "mp-dt-detail-header",
          div(
            cls      := "mp-row-sm",
            minWidth := "0",
            Button(label(_.back))(
              _.small,
              _.icon := Icon.ArrowLeft,
              cls := "mp-dt-mobile-back",
              onClick.run(closeSidePane)
            ),
            heading
          ),
          div(
            cls        := "mp-row-xs",
            flexShrink := "0",
            actions,
            IconButton(Icon.Close, label(_.close))(_.small, onClick.run(closeSidePane))
          )
        ),
        div(cls := "mp-dt-detail-body", body)
      )

    // Integrated Right Detail / Create Pane (scrollable single-column body on desktop; full-screen on mobile)
    def paneContent(shown: Pane[K]): UI = shown match
      case Pane.Closed => UI.empty
      case Pane.Create =>
        createConfig.fold(UI.empty) { cfg =>
          sidePane(
            h3(margin := "0", fontSize := "15px", fontWeight := "800", color := ink, cfg.title),
            UI.empty,
            cfg.renderForm(() => closeSidePane)
          )
        }
      case Pane.Detail(key) =>
        (rows.find(r => rowKey(r) == key), renderDetail) match
          case (Some(row), Some(detail)) =>
            sidePane(
              span(
                fontSize   := "12px",
                fontWeight := "700",
                color      := inkMuted,
                child.text <-- detailTitle.fold(label(_.detail))(title => Val(title(row)))
              ),
              onOpenFullScreen.fold(UI.empty) { open =>
                Button(label(_.fullView))(_.ghost, _.extraSmall, onClick.run(open(row)))
              },
              detail(row)
            )
          case _ => UI.empty

    // External Header Bar (cleanly outside the Master-Detail surface)
    // Title/description block has flex: 1 1 0 & min-width: 0 so descriptions wrap cleanly
    // instead of pushing search/actions to a new line.
    def toolbar: UI =
      val search = FieldPort.of(s"${tableId.replace('.', '-')}-search", state.signal.map(_.search).distinct)(text =>
        state.update(_.copy(search = text, page = 0))
      )
      val isCreating = pane.map(_ == Pane.Create).distinct
      div(
        cls := "mp-dt-header-top",
        div(
          cls := "mp-dt-title-block",
          title.fold(UI.empty) { t =>
            UI.fragment(
              h2(margin := "0", fontSize := "20px", fontWeight := "800", color := ink, lineHeight := "1.25", t),
              subtitle.fold(UI.empty)(sub => span(cls := "mp-small", lineHeight := "1.4", sub))
            )
          }
        ),
        div(
          cls := "mp-dt-controls",
          div(
            cls := "mp-dt-search",
            SearchField(search, searchPlaceholder)(_.placeholder <-- searchPlaceholder.signal, _.small)
          ),
          headerExtra,
          createConfig.fold(UI.empty) { cfg =>
            Button(cfg.buttonLabel)(
              _.small,
              _.tone <-- isCreating.map(if _ then ButtonTone.Secondary else ButtonTone.Primary),
              _.icon <-- isCreating.map(if _ then Icon.Close else Icon.Plus),
              onClick.run(state.update { cur =>
                if cur.isCreating then cur.copy(isCreating = false)
                else cur.copy(isCreating = true, selectedKey = None)
              })
            )
          }
        )
      )

    div(
      cls := "mp-dt-root",
      toolbar,
      div(
        cls                          := "mp-dt-split",
        dataAttr("mp-dt-split-root") := "true",
        div(
          cls := "mp-dt-list-pane",
          cls("mp-dt-list-pane-split") <-- hasPane,
          dataAttr("mp-dt-master") := "true",
          flexBasis <-- hasPane
            .combineLatest(SplitRatio.current(tableId))
            .map((on, pct) => if on then s"$pct%" else ""),
          if filterGroups.isEmpty then UI.empty
          else
            state.signal
              .map(st => (st.activeFilters, st.filterSearch, st.openDropdown))
              .distinct
              .render(filterBar)
          ,
          state.signal
            .map(_.copy(filterSearch = Map.empty, openDropdown = None))
            .distinct
            .render(tableAndPager)
        ),
        UI.when(hasPane)(splitter),
        pane.render(paneContent)
      )
    )
  end render

  /** What shows next to the table. */
  private enum Pane[+K]:
    case Closed, Create
    case Detail(key: K)
end DataTable
