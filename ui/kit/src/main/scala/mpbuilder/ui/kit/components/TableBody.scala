package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.DataTable.Column
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

/** The `<table>` of a [[DataTable]]. A row keeps its elements while the table is sorted, filtered or gets new data. */
private[components] object TableBody:

  /** What a click on a row does. `expanded` is given when it opens a detail. */
  final case class RowAction[T, K](run: T => Unit, buttonId: K => String, expanded: Option[K => Signal[Boolean]])

  def apply[T, K](
      rows: Signal[Seq[T]],
      key: T => K,
      columns: Seq[Column[T]],
      state: VarRef[TableState[K]],
      action: Option[RowAction[T, K]],
      emptyText: Signal[String]
  ): HtmlElement =
    div(
      cls := "mp-dt-table-scroll",
      table(
        cls := "mp-dt-table",
        thead(tr(columns.map(header(_, state)))),
        tbody(
          children <-- rows.split(key)((k, _, row) => line(k, row, columns, action)),
          child.maybe <-- rows
            .map(_.isEmpty)
            .distinct
            .map(
              Option.when(_)(tr(td(cls := "mp-dt-td mp-dt-none", colSpan := columns.size, child.text <-- emptyText)))
            )
        )
      )
    )

  private def header[T, K](column: Column[T], state: VarRef[TableState[K]]): HtmlElement =
    val order = state.signal.map(_.sort.filter(_.columnId == column.id).map(_.ascending)).distinct
    val name  = span(child.text <-- column.header.signal)
    th(
      cls                                                         := "mp-dt-th",
      cls                                                         := place(column),
      htmlAttr("scope", com.raquo.laminar.codecs.StringAsIsCodec) := "col",
      if !column.isSortable then name
      else
        UI.fragment(
          ariaAttr("sort") <-- order.map(_.fold("none")(if _ then "ascending" else "descending")),
          button(
            typ := "button",
            cls := "mp-dt-th-btn",
            onClick.run(state.update(_.toggleSort(column.id))),
            name,
            span(
              cls         := "mp-dt-sort",
              aria.hidden := true,
              child.text <-- order.map(_.fold("↕")(if _ then "↑" else "↓"))
            )
          )
        )
    )

  private def place(column: Column[?]): String = if column.alignRight then "mp-dt-right" else ""

  private def line[T, K](
      key: K,
      value: Signal[T],
      columns: Seq[Column[T]],
      action: Option[RowAction[T, K]]
  ): HtmlElement =
    val row                            = value.distinct
    def content(column: Column[T]): UI = row.render(column.cell)
    def opener(act: RowAction[T, K])   =
      // The keyboard's way to the row; its click goes on to the row like any other.
      button(
        typ    := "button",
        cls    := "mp-dt-open",
        idAttr := act.buttonId(key),
        act.expanded.fold(UI.empty)(of => aria.expanded <-- of(key))
      )
    val cells = columns.zipWithIndex.map { (column, i) =>
      val inside = action.filter(_ => i == 0).fold(content(column))(act => opener(act).amend(content(column)))
      td(cls := "mp-dt-td", cls := place(column), inside)
    }
    tr(
      action.fold(UI.empty) { act =>
        UI.fragment(
          cls := "mp-dt-row",
          act.expanded.fold(UI.empty)(of => cls("mp-dt-row-selected") <-- of(key)),
          onClick.filter(e => !isForControl(e)).compose(_.sample(row)) --> act.run
        )
      },
      cells
    )
  end line

  /** The click is for a button, link or field inside the row. */
  private def isForControl(e: dom.MouseEvent): Boolean = e.target match
    case element: dom.Element => element.closest("a, button:not(.mp-dt-open), input, select, textarea, label") != null
    case _                    => false
end TableBody
