package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, *}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Responsive master-detail table: a header toolbar (headline, search, extra controls, "new item" button) above one
  * surface with filters, rows and pager on the left and a resizable detail / create pane on the right.
  *
  * The table mounts once. `rows`, `columns` and `filterGroups` are signals: new data, a sort or a page change only
  * replace the rows and cells concerned, so the search box, the filter inputs and whatever is being edited in the side
  * pane keep their DOM nodes, focus and caret. The side pane is created when a row is selected (once per row key) or
  * the create form is opened; the detail follows its row through a signal.
  *
  *   - Filters are multi-select, without counts: up to `multiSelectThreshold` options are toggles, more are a
  *     searchable tag box with a checklist. Options of one group are OR-ed, groups are AND-ed.
  *   - The splitter's ratio is kept per `tableId` in the persisted [[SplitRatio]].
  *   - Up to 960px the detail / create pane replaces the table and gets a Back button.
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
      buttonLabel: Text,
      title: Text,
      /** The form; receives the program closing the pane. */
      renderForm: UIO[Unit] => HtmlElement,
      /** Whether new items can be created now (the button is hidden otherwise). */
      available: Signal[Boolean] = Val(true)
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

  /** What the filters, the search, the sort and the page leave of the rows. */
  private final case class View[T](rows: List[T], total: Int, page: Int, totalPages: Int, pageSize: Int)

  /** @param tableId
    *   stable, page-unique id of this table (e.g. `orders.intake`), under which per-table UI preferences such as the
    *   master/detail split ratio ([[SplitRatio]]) are remembered. Its inputs are `<tableId>-search` and
    *   `<tableId>-filter-<groupId>`, dots replaced by dashes.
    * @param rowKey
    *   must be unique among `rows`
    * @param renderDetail
    *   called once per selected row; the signal follows the row
    */
  def render[T, K](
      tableId: String,
      rows: Signal[List[T]],
      rowKey: T => K,
      columns: Signal[List[Column[T]]],
      state: VarRef[State[K]],
      searchPlaceholder: Text,
      matchesSearch: (T, String) => Boolean,
      title: Option[Text] = None,
      subtitle: Option[Text] = None,
      filterGroups: Signal[List[FilterGroup[T]]] = Val(Nil),
      renderDetail: Option[(K, Signal[T]) => HtmlElement] = None,
      detailTitle: Option[T => Text] = None,
      onRowSelect: Option[T => UIO[Unit]] = None,
      onOpenFullScreen: Option[T => UIO[Unit]] = None,
      createConfig: Option[CreateConfig] = None,
      headerExtra: Mod[HtmlElement] = emptyMod,
      emptyMessage: Text = "No items found",
      multiSelectThreshold: Int = 5
  )(using i18n: AppI18n[?]): HtmlElement =
    val domId                                            = tableId.replace('.', '-')
    val labels: Signal[KitLabels]                        = i18n.locale.map(KitLabels.of)
    def label(text: KitLabels => String): Signal[String] = labels.map(text)
    def change(f: State[K] => State[K]): UIO[Unit]       = state.update(f)
    val isRowClickable                                   = renderDetail.isDefined || onRowSelect.isDefined

    val view: Signal[View[T]] =
      rows.combineWithFn(columns, filterGroups, state.signal)(visibleRows(_, _, _, _, matchesSearch))

    val creating: Signal[Boolean] = state.mapDistinct(_.isCreating && createConfig.isDefined)

    /** The row open in the detail pane, while it exists. */
    val openRow: Signal[Option[T]] =
      if renderDetail.isEmpty then Val(None)
      else
        rows.combineWithFn(state.mapDistinct(st => if st.isCreating then None else st.selectedKey))((all, selected) =>
          selected.flatMap(key => all.find(row => rowKey(row) == key))
        )

    val paneOpen: Signal[Boolean] = creating.combineWithFn(openRow)(_ || _.isDefined).distinct

    val closeSidePane: UIO[Unit] = change(_.copy(selectedKey = None, isCreating = false))

    def toggleOption(groupId: String, optionId: String): UIO[Unit] =
      change { cur =>
        val chosen = cur.activeFilters.getOrElse(groupId, Set.empty)
        val next   = if chosen.contains(optionId) then chosen - optionId else chosen + optionId
        cur.copy(
          activeFilters = if next.isEmpty then cur.activeFilters - groupId else cur.activeFilters + (groupId -> next),
          page = 0
        )
      }

    def checkBox(checked: Signal[Boolean]): HtmlElement =
      span(
        cls := "mp-dt-check-box",
        cls("mp-dt-check-box-checked") <-- checked,
        child.text <-- checked.map(if _ then "✓" else "")
      )

    def filterGroup(groupId: String, group: Signal[FilterGroup[T]]): HtmlElement =
      val chosen: Signal[Set[String]] = state.mapDistinct(_.activeFilters.getOrElse(groupId, Set.empty))
      def optionButtons(options: Signal[List[FilterOption[T]]], name: String, activeName: String) =
        children <-- options.split(_.id) { (optionId, _, option) =>
          val checked = chosen.map(_.contains(optionId)).distinct
          button(
            typ := "button",
            cls := name,
            cls(activeName) <-- checked,
            aria.pressed <-- checked.map(_.toString),
            onClick.run(toggleOption(groupId, optionId)),
            checkBox(checked),
            span(child.text <-- option.map(_.label))
          )
        }

      def searchable: HtmlElement =
        val isOpen   = state.mapDistinct(_.openDropdown.contains(groupId))
        val search   = state.mapDistinct(_.filterSearch.getOrElse(groupId, ""))
        val matching = group.combineWithFn(search) { (current, text) =>
          val wanted = text.trim.toLowerCase
          current.options.filter(_.label.toLowerCase.contains(wanted))
        }
        val menuId = s"$domId-filter-$groupId-menu"
        div(
          cls := "mp-dt-ms-wrap",
          div(
            cls := "mp-dt-ms-box",
            children <-- group
              .combineWithFn(chosen)((current, ids) => current.options.filter(option => ids.contains(option.id)))
              .split(_.id) { (optionId, _, option) =>
                span(
                  cls := "mp-dt-ms-tag",
                  span(child.text <-- option.map(_.label)),
                  button(
                    typ := "button",
                    cls := "mp-dt-ms-tag-remove",
                    aria.label <-- option.combineWithFn(labels)((current, l) => s"${l.clear}: ${current.label}"),
                    onClick.run(toggleOption(groupId, optionId)),
                    "×"
                  )
                )
              },
            input(
              typ          := "text",
              idAttr       := s"$domId-filter-$groupId",
              cls          := "mp-dt-ms-input",
              autoComplete := "off",
              aria.label <-- group.combineWithFn(labels)((current, l) => l.filterGroup(current.label)),
              placeholder <-- group.combineWithFn(chosen, labels)((current, ids, l) =>
                if ids.isEmpty then l.filterGroup(current.label) else l.filterAdd
              ),
              controlled(
                value <-- search,
                onInput.mapToValue.runWith(text =>
                  change(cur =>
                    cur.copy(filterSearch = cur.filterSearch + (groupId -> text), openDropdown = Some(groupId))
                  )
                )
              )
            ),
            button(
              typ := "button",
              cls := "mp-dt-ms-toggle",
              aria.label <-- group.combineWithFn(labels)((current, l) => l.filterGroup(current.label)),
              aria.expanded <-- isOpen,
              onClick.run(
                change(cur =>
                  cur.copy(openDropdown = if cur.openDropdown.contains(groupId) then None else Some(groupId))
                )
              ),
              child.text <-- isOpen.map(if _ then "▴" else "▾")
            )
          ),
          child.maybe <-- isOpen.map(
            Option.when(_)(
              div(
                cls    := "mp-dt-ms-menu",
                idAttr := menuId,
                span(
                  smallText,
                  padding := "6px 8px",
                  hidden <-- matching.map(_.nonEmpty),
                  child.text <-- label(_.noOptions)
                ),
                optionButtons(matching, "mp-dt-ms-option", "mp-dt-ms-option-active"),
                div(
                  cls := "mp-dt-ms-menu-foot",
                  Button(
                    label(_.clear),
                    change(cur => cur.copy(activeFilters = cur.activeFilters - groupId, page = 0))
                  ).ghost.small
                    .disabled(chosen.map(_.isEmpty))
                    .ui,
                  Button(
                    label(_.done),
                    change(cur => cur.copy(openDropdown = None, filterSearch = cur.filterSearch - groupId))
                  ).primary.small.ui
                )
              )
            )
          )
        )

      div(
        cls  := "mp-dt-filter-group",
        role := "group",
        aria.label <-- group.map(_.label),
        span(cls := "mp-dt-filter-label", child.text <-- group.map(current => s"${current.label}:")),
        child.maybe <-- group.map(_.options.size > multiSelectThreshold).distinct.map(Option.when(_)(searchable)),
        optionButtons(
          group.map(current => if current.options.size > multiSelectThreshold then Nil else current.options),
          "mp-dt-check",
          "mp-dt-check-active"
        )
      )

    def headerCell(columnId: String, column: Signal[Column[T]]): HtmlElement =
      val direction = state.mapDistinct(_.sort.filter(_.columnId == columnId).map(_.ascending))
      val text      = column.combineWithFn(direction) { (current, ascending) =>
        val indicator = ascending match
          case Some(true)                 => " ↑"
          case Some(false)                => " ↓"
          case None if current.isSortable => " ↕"
          case None                       => ""
        s"${current.header}$indicator"
      }
      th(
        cls := "mp-dt-th",
        textAlign <-- column.map(alignment),
        attr("aria-sort") <-- direction.map {
          case Some(true)  => "ascending"
          case Some(false) => "descending"
          case None        => "none"
        },
        child <-- column.map(_.isSortable).distinct.map {
          case false => span(child.text <-- text)
          case true  =>
            button(
              typ := "button",
              cls := "mp-dt-th-btn",
              justifyContent <-- column.map(current => if current.alignRight then "flex-end" else "flex-start"),
              onClick.run(change { cur =>
                val next = cur.sort match
                  case Some(SortSpec(`columnId`, true))  => Some(SortSpec(columnId, ascending = false))
                  case Some(SortSpec(`columnId`, false)) => None
                  case _                                 => Some(SortSpec(columnId, ascending = true))
                cur.copy(sort = next, page = 0)
              }),
              child.text <-- text
            )
        }
      )

    def openOrClose(key: K, row: T): UIO[Unit] =
      if renderDetail.isEmpty then ZIO.foreachDiscard(onRowSelect)(_(row))
      else
        state
          .updateAndGet { cur =>
            if !cur.isCreating && cur.selectedKey.contains(key) then cur.copy(selectedKey = None)
            else cur.copy(selectedKey = Some(key), isCreating = false)
          }
          .flatMap(next => ZIO.when(next.selectedKey.isDefined)(ZIO.foreachDiscard(onRowSelect)(_(row))).unit)

    def bodyRow(key: K, row: Signal[T]): HtmlElement =
      tr(
        cls("mp-dt-row") := isRowClickable,
        cls("mp-dt-row-selected") <--
          state.mapDistinct(cur => renderDetail.isDefined && !cur.isCreating && cur.selectedKey.contains(key)),
        Option.when(isRowClickable)(
          Seq[Mod[HtmlElement]](
            tabIndex := 0,
            onClick.run(row.current.flatMap(openOrClose(key, _))),
            onKeyDown
              .filter(ev => ev.key == "Enter" && ev.target == ev.currentTarget)
              .preventDefault
              .run(row.current.flatMap(openOrClose(key, _)))
          )
        ),
        children <-- row.combineWithFn(columns)((current, cols) =>
          cols.map(col => td(cls := "mp-dt-td", textAlign := alignment(col), col.cell(current)))
        )
      )

    val pager: HtmlElement =
      def pageButton(text: KitLabels => String, step: Int, atEnd: View[T] => Boolean): HtmlElement =
        Button(
          label(text),
          view.current.flatMap(shown => change(_.copy(page = (shown.page + step).max(0).min(shown.totalPages - 1))))
        ).small.disabled(view.map(atEnd)).ui
      div(
        cls := "mp-dt-pager",
        hidden <-- view.map(_.total == 0),
        span(
          smallText,
          child.text <-- view.combineWithFn(labels) { (shown, l) =>
            val start = shown.page * shown.pageSize
            l.showing(start + 1, start + shown.rows.size, shown.total)
          }
        ),
        div(
          cls := "mp-dt-pager-controls",
          span(smallText, child.text <-- label(_.perPage)),
          List(10, 25, 50).map { size =>
            val chosen = state.mapDistinct(_.pageSize == size)
            button(
              typ := "button",
              cls := "mp-btn mp-btn-sm",
              cls("mp-btn-primary") <-- chosen,
              cls("mp-btn-ghost") <-- chosen.map(!_),
              aria.pressed <-- chosen.map(_.toString),
              onClick.run(change(_.copy(pageSize = size, page = 0))),
              size.toString
            )
          },
          div(
            cls := "mp-dt-pager-controls",
            hidden <-- view.map(_.totalPages <= 1),
            pageButton(_.prev, -1, _.page <= 0),
            span(smallText, fontWeight := "700", child.text <-- view.map(v => s"${v.page + 1} / ${v.totalPages}")),
            pageButton(_.next, 1, v => v.page >= v.totalPages - 1)
          )
        )
      )

    def sidePane(heading: HtmlElement, extra: Mod[HtmlElement], content: HtmlElement): HtmlElement =
      div(
        cls                      := "mp-dt-detail-pane",
        dataAttr("mp-dt-detail") := "true",
        div(
          cls := "mp-dt-detail-header",
          div(
            rowSm,
            minWidth := "0",
            Button(label(_.back), closeSidePane).small.icon(Icons.Icon.ArrowLeft).mods(cls := "mp-dt-mobile-back").ui,
            heading
          ),
          div(
            rowXs,
            flexShrink := 0.0,
            extra,
            Button.icon(Icons.Icon.Close, label(_.close), closeSidePane).small.ui
          )
        ),
        div(cls := "mp-dt-detail-body", content)
      )

    def createPane(config: CreateConfig): HtmlElement =
      sidePane(
        h3(
          margin     := "0",
          fontSize   := "15px",
          fontWeight := "800",
          color      := ink,
          child.text <-- Live.signal(config.title)
        ),
        emptyMod,
        config.renderForm(closeSidePane)
      )

    def detailPane(key: K, row: Signal[T], detail: (K, Signal[T]) => HtmlElement): HtmlElement =
      sidePane(
        span(
          fontSize   := "12px",
          fontWeight := "700",
          color      := inkMuted,
          child.text <-- detailTitle.fold(label(_.detail))(heading => row.flatMapSwitch(r => Live.signal(heading(r))))
        ),
        onOpenFullScreen.map(open => Button(label(_.fullView), row.current.flatMap(open)).ghost.small.ui),
        detail(key, row)
      )

    def splitter: HtmlElement =
      div(
        cls              := "mp-dt-splitter",
        role             := "separator",
        tabIndex         := 0,
        aria.orientation := "vertical",
        aria.valueMin    := SplitRatio.MinPct.toDouble,
        aria.valueMax    := SplitRatio.MaxPct.toDouble,
        aria.valueNow <-- SplitRatio.current(tableId).map(_.toDouble),
        aria.label <-- label(_.resizePanes),
        dataAttr("mp-dt-splitter") := tableId,
        onKeyDown.runWith { ev =>
          ev.key match
            case "ArrowLeft"      => SplitRatio.adjust(tableId, -SplitRatio.StepPct)
            case "ArrowRight"     => SplitRatio.adjust(tableId, SplitRatio.StepPct)
            case "Home" | "Enter" => SplitRatio.reset(tableId)
            case _                => ZIO.unit
        },
        div(cls := "mp-dt-splitter-grip")
      )

    val toolbar: HtmlElement = div(
      cls := "mp-dt-header-top",
      div(
        cls := "mp-dt-title-block",
        title.map(text =>
          h2(
            margin     := "0",
            fontSize   := "20px",
            fontWeight := "800",
            color      := ink,
            lineHeight := "1.25",
            child.text <-- Live.signal(text)
          )
        ),
        subtitle.map(text => span(smallText, lineHeight := "1.4", child.text <-- Live.signal(text)))
      ),
      div(
        cls := "mp-dt-controls",
        TextField
          .search(state.mapDistinct(_.search), text => change(_.copy(search = text, page = 0)), s"$domId-search")
          .placeholder(searchPlaceholder)
          .ariaLabel(searchPlaceholder)
          .small
          .extraClass("mp-dt-search")
          .ui,
        headerExtra,
        createConfig.map(config =>
          button(
            typ := "button",
            cls := "mp-btn mp-btn-sm",
            cls("mp-btn-secondary") <-- creating,
            cls("mp-btn-primary") <-- creating.map(!_),
            whiteSpace := "nowrap",
            hidden <-- config.available.map(!_),
            onClick.run(change(cur => cur.copy(isCreating = !cur.isCreating, selectedKey = None))),
            child.text <-- Live.signal(config.buttonLabel)
          )
        )
      )
    )

    val master: HtmlElement = div(
      cls := "mp-dt-list-pane",
      cls("mp-dt-list-pane-split") <-- paneOpen,
      dataAttr("mp-dt-master") := "true",
      flexBasis <-- paneOpen.combineWithFn(SplitRatio.current(tableId))((open, pct) => if open then s"$pct%" else ""),
      div(
        cls := "mp-dt-header-filters",
        hidden <-- filterGroups.map(_.isEmpty),
        children <-- filterGroups.split(_.id)((groupId, _, group) => filterGroup(groupId, group)),
        Button(
          label(_.clearFilters),
          change(_.copy(activeFilters = Map.empty, filterSearch = Map.empty, openDropdown = None, page = 0))
        ).ghost.small.mods(hidden <-- state.mapDistinct(!_.activeFilters.values.exists(_.nonEmpty))).ui
      ),
      div(
        cls := "mp-dt-table-scroll",
        table(
          cls := "mp-dt-table",
          thead(tr(children <-- columns.split(_.id)((columnId, _, column) => headerCell(columnId, column)))),
          tbody(
            children <-- view.map(_.rows).split(rowKey)((key, _, row) => bodyRow(key, row)),
            child.maybe <-- view
              .map(_.rows.isEmpty)
              .combineWithFn(columns.map(_.size.max(1)))((empty, span) => Option.when(empty)(span))
              .distinct
              .map(
                _.map(span =>
                  tr(td(colSpan := span, cls := "mp-dt-td mp-dt-empty", child.text <-- Live.signal(emptyMessage)))
                )
              )
          )
        )
      ),
      pager
    )

    div(
      cls := "mp-dt-root",
      toolbar,
      div(
        cls                          := "mp-dt-split",
        dataAttr("mp-dt-split-root") := "true",
        master,
        child.maybe <-- paneOpen.map(Option.when(_)(splitter)),
        createConfig.map(config => child.maybe <-- creating.map(Option.when(_)(createPane(config)))),
        renderDetail.map(detail => child.maybe <-- openRow.split(rowKey)((key, _, row) => detailPane(key, row, detail)))
      )
    )

  private def alignment[T](column: Column[T]): String = if column.alignRight then "right" else "left"

  private def visibleRows[T, K](
      rows: List[T],
      columns: List[Column[T]],
      filterGroups: List[FilterGroup[T]],
      state: State[K],
      matchesSearch: (T, String) => Boolean
  ): View[T] =
    val query    = state.search.trim.toLowerCase
    val found    = if query.isEmpty then rows else rows.filter(matchesSearch(_, query))
    val filtered = filterGroups.foldLeft(found) { (kept, group) =>
      val chosen = state.activeFilters.getOrElse(group.id, Set.empty)
      val active = group.options.filter(option => chosen.contains(option.id))
      if active.isEmpty then kept else kept.filter(row => active.exists(_.predicate(row)))
    }
    val sorted = state.sort
      .flatMap(spec => columns.find(_.id == spec.columnId).flatMap(ordering).map(spec -> _))
      .fold(filtered) { case (spec, order) =>
        val ascending = filtered.sorted(using order)
        if spec.ascending then ascending else ascending.reverse
      }
    val pageSize   = state.pageSize.max(1)
    val totalPages = ((sorted.size + pageSize - 1) / pageSize).max(1)
    val page       = state.page.max(0).min(totalPages - 1)
    View(sorted.slice(page * pageSize, (page + 1) * pageSize), sorted.size, page, totalPages, pageSize)

  private def ordering[T](column: Column[T]): Option[Ordering[T]] =
    column.numericSortKey
      .map(key => Ordering.by(key))
      .orElse(column.sortKey.map(key => Ordering.by(row => key(row).toLowerCase)))
