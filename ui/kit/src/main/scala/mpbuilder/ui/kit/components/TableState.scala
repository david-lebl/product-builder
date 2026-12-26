package mpbuilder.ui.kit.components

import cats.effect.IO
import mpbuilder.ui.kit.state.Ref

/** The column a [[DataTable]] is sorted by. */
final case class TableSort(columnId: String, ascending: Boolean = true)

/** What the user has set in a [[DataTable]]. The page keeps it, so it survives a rebuilt view.
  *
  * @param activeFilters
  *   chosen options per filter group
  * @param selectedKey
  *   the row whose detail is open
  */
final case class TableState[K](
    search: String = "",
    activeFilters: Map[String, Set[String]] = Map.empty,
    sort: Option[TableSort] = None,
    paging: Paging = Paging(),
    selectedKey: Option[K] = None,
    isCreating: Boolean = false
):
  /** Another set of rows starts at its first page. */
  private[components] def firstPage: TableState[K] = copy(paging = paging.copy(index = 0))

  private[components] def filteredBy(group: String, options: Set[String]): TableState[K] =
    copy(activeFilters =
      if options.isEmpty then activeFilters - group else activeFilters.updated(group, options)
    ).firstPage

  private[components] def unfiltered: TableState[K] = copy(activeFilters = Map.empty).firstPage

  /** Ascending, descending, then the original order. */
  private[components] def toggleSort(columnId: String): TableState[K] =
    val next = sort match
      case Some(TableSort(`columnId`, true))  => Some(TableSort(columnId, ascending = false))
      case Some(TableSort(`columnId`, false)) => None
      case _                                  => Some(TableSort(columnId))
    copy(sort = next).firstPage

object TableState:

  def init[K](sort: Option[TableSort] = None, pageSize: Int = 10): IO[Ref[TableState[K]]] =
    Ref.init(TableState[K](sort = sort, paging = Paging(size = pageSize)))

  /** The rows that match the search and the filters, sorted: any option of a group, but every group. */
  private[components] def visible[T](
      rows: Seq[T],
      state: TableState[?],
      columns: Seq[DataTable.Column[T]],
      groups: Seq[DataTable.FilterGroup[T]],
      matches: (T, String) => Boolean
  ): Seq[T] =
    val query    = state.search.trim.toLowerCase
    val found    = if query.isEmpty then rows else rows.filter(matches(_, query))
    val filtered = groups.foldLeft(found) { (left, group) =>
      val chosen = state.activeFilters.getOrElse(group.id, Set.empty)
      val active = group.options.filter(o => chosen(o.id))
      if active.isEmpty then left else left.filter(row => active.exists(_.predicate(row)))
    }
    val sorted = for
      sort   <- state.sort
      column <- columns.find(_.id == sort.columnId)
      up     <- column.numericSortKey
        .map(key => filtered.sortBy(key))
        .orElse(column.sortKey.map(key => filtered.sortBy(key(_).toLowerCase)))
    yield if sort.ascending then up else up.reverse
    sorted.getOrElse(filtered)
end TableState
