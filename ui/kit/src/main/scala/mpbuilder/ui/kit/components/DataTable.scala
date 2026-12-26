package mpbuilder.ui.kit.components

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.task.Run

/** A table with search, filters, sorting and pages, and the detail of a row next to it.
  *
  * {{{
  * DataTable("orders", orders.signal)(_.id, columns, tableState)(
  *   _.title(t("orders")),
  *   _.search(t("search-orders"))((order, query) => order.number.toLowerCase.contains(query)),
  *   _.filters(statusFilter),
  *   _.detail(order => orderDetail(order)),
  *   _.create(DataTable.CreateConfig(t("new-order"), t("new-order"), close => orderForm(close)))
  * )
  * }}}
  *
  * Typing into the search box or a change of the data does not disturb a form in the detail pane, as long as its row is
  * the same. A click anywhere on a row works; for the keyboard its first cell is a button.
  */
object DataTable:

  /** `sortKey` or `numericSortKey` makes the column sortable. */
  final case class Column[T](
      id: String,
      header: Live[String],
      cell: T => UI,
      sortKey: Option[T => String] = None,
      numericSortKey: Option[T => BigDecimal] = None,
      alignRight: Boolean = false
  ):
    def isSortable: Boolean = sortKey.isDefined || numericSortKey.isDefined

  final case class FilterOption[T](id: String, label: String, predicate: T => Boolean)
  final case class FilterGroup[T](id: String, label: String, options: List[FilterOption[T]])

  /** The form for a new item in the detail pane; it gets what closes the pane. */
  final case class CreateConfig(
      buttonLabel: Live[String],
      title: Live[String],
      renderForm: (() => IO[Unit]) => UI
  )

  final private[components] case class Search[T](placeholder: Signal[String], matches: (T, String) => Boolean)

  final case class Options[T] private[DataTable] (
      private[components] val heading: Option[Signal[String]] = None,
      private[components] val note: Option[Signal[String]] = None,
      private[components] val searching: Option[Search[T]] = None,
      private[components] val groups: Seq[FilterGroup[T]] = Nil,
      private[components] val extraControls: UI = UI.empty,
      private[components] val creating: Option[CreateConfig] = None,
      private[DataTable] val detailOf: Option[T => UI] = None,
      private[DataTable] val nameOf: Option[T => String] = None,
      private[DataTable] val selected: Option[T => IO[Any]] = None,
      private[DataTable] val fullViewOf: Option[T => IO[Any]] = None,
      private[DataTable] val nothing: Option[Signal[String]] = None
  ):
    def title(text: Live[String]): Options[T]    = copy(heading = Some(text.signal))
    def subtitle(text: Live[String]): Options[T] = copy(note = Some(text.signal))

    /** A search box; `matches` gets the text trimmed and in lower case. */
    def search(placeholder: Live[String])(matches: (T, String) => Boolean): Options[T] =
      copy(searching = Some(Search(placeholder.signal, matches)))

    /** Filters above the rows: a row shows when any chosen option of every group accepts it. */
    def filters(groups: FilterGroup[T]*): Options[T] = copy(groups = groups)

    /** The page's own controls next to the search box. */
    def toolbar(controls: UI): Options[T] = copy(extraControls = controls)

    /** A click on a row opens its detail, a second one closes it. */
    def detail(of: T => UI): Options[T] = copy(detailOf = Some(of))

    /** The title of the detail pane. */
    def detailTitle(of: T => String): Options[T] = copy(nameOf = Some(of))

    /** Runs when a row is chosen, e.g. to load its detail. */
    def onSelect(run: T => IO[Any]): Options[T] = copy(selected = Some(run))

    /** Adds a button to the detail pane that leads to a page of its own. */
    def fullView(open: T => IO[Any]): Options[T] = copy(fullViewOf = Some(open))

    /** Adds a button that opens a form for a new item in the detail pane. */
    def create(config: CreateConfig): Options[T] = copy(creating = Some(config))

    /** The text in place of the rows when there are none. */
    def emptyText(text: Live[String]): Options[T] = copy(nothing = Some(text.signal))
  end Options

  /** What shows next to the table. */
  private enum Pane[+K]:
    case Closed, Create
    case Detail(key: K)

  /** `tableId` is unique in the app: the page remembers the width of the detail pane under it. `key` tells the rows
    * apart; it stays the same when a row changes.
    */
  def apply[T, K](tableId: String, rows: Live[Seq[T]])(
      key: T => K,
      columns: Seq[Column[T]],
      state: Ref[TableState[K]]
  )(mods: KitMod[Options[T]]*)(using i18n: AppI18n[?]): HtmlElement =
    val (o, extra) = KitMod.resolve(Options[T](), mods)
    val domId      = tableId.replace('.', '-')
    val all        = rows.signal

    def label(text: KitLabels => String): Signal[String] = i18n.locale.map(l => text(KitLabels.of(l)))
    def rowId(k: K): String                              = s"$domId-row-$k"

    val pane: Signal[Pane[K]] = state.signal
      .combineLatest(all)
      .map { (now, items) =>
        if now.isCreating then if o.creating.isDefined then Pane.Create else Pane.Closed
        else
          now.selectedKey
            .filter(k => o.detailOf.isDefined && items.exists(key(_) == k))
            .fold(Pane.Closed)(Pane.Detail(_))
      }
      .distinct

    def closePane(opener: String): IO[Unit] =
      state.update(_.copy(selectedKey = None, isCreating = false)) *> KitDom.focus(opener)

    val matches: (T, String) => Boolean = o.searching.fold((_: T, _: String) => true)(_.matches)

    // Only what decides the rows, so that selecting one does not compute them again.
    val query = state.signal
      .map(s => TableState[K](search = s.search, activeFilters = s.activeFilters, sort = s.sort))
      .distinct
    val visible = all
      .combineLatest(query)
      .map((items, now) => TableState.visible(items, now, columns, o.groups, matches))
    val paging = state.signal.map(_.paging).distinct

    def choose(row: T): Unit =
      val k      = key(row)
      val isOpen = !state.now().isCreating && state.now().selectedKey.contains(k)
      if o.detailOf.isDefined then state.updateNow(_.copy(selectedKey = Option.when(!isOpen)(k), isCreating = false))
      if o.detailOf.isEmpty || !isOpen then o.selected.foreach(run => Run.handle(run(row).void))

    val action = Option.when(o.detailOf.isDefined || o.selected.isDefined) {
      TableBody.RowAction[T, K](
        choose,
        rowId,
        o.detailOf.map(_ => k => pane.map { case Pane.Detail(`k`) => true; case _ => false }.distinct)
      )
    }

    def createPane(config: CreateConfig): UI =
      val close = closePane(TableToolbar.createId(domId))
      DetailPane(config.title, close)(_.strongTitle)(config.renderForm(() => close))

    def detailPane(k: K, detail: T => UI): UI =
      val row = all.map(_.find(key(_) == k)).distinct
      DetailPane(
        o.nameOf.fold(label(_.detail))(name => row.map(_.fold("")(name))),
        closePane(rowId(k))
      )(o.fullViewOf.fold[KitMod[DetailPane.Options]](UI.empty) { open =>
        _.actions(
          Button(label(_.fullView))(
            _.ghost,
            _.extraSmall,
            onClick.compose(_.sample(row)) --> (_.foreach(r => Run.handle(open(r).void)))
          )
        )
      })(row.render(_.fold(UI.empty)(detail)))

    div(
      cls := "mp-dt-root",
      TableToolbar(domId, o, state),
      SplitLayout(
        tableId,
        pane.map {
          case Pane.Closed    => None
          case Pane.Create    => o.creating.map(createPane)
          case Pane.Detail(k) => o.detailOf.map(detailPane(k, _))
        }
      )(
        TableFilters(domId, o.groups, state),
        TableBody(
          visible.combineLatest(paging).map((items, page) => page.slice(items)),
          key,
          columns,
          state,
          action,
          o.nothing.getOrElse(label(_.noItems))
        ),
        div(
          cls := "mp-dt-pager",
          Pagination(
            FieldPort.of(s"$domId-page", paging)(to => state.update(_.copy(paging = to))),
            visible.map(_.size)
          )()
        )
      ),
      extra
    )
  end apply
end DataTable
