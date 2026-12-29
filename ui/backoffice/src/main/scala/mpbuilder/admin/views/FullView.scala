package mpbuilder.admin.views

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.admin.state.BackofficeState
import mpbuilder.ui.kit.components.{Button, Card, TableState}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*

/** Shows the detail of a table's open row on the whole page instead of next to the table, for details that have no
  * route of their own. Goes with `_.fullView` of the `DataTable`; `table` is that table's state.
  *
  * Another row opened from outside, or none, ends it.
  */
final private[views] class FullView[K](state: BackofficeState, id: String, table: VarRef[TableState[K]]):
  private val backId = s"$id-full-back"
  private val wanted = VarRef(Option.empty[K])

  private val shown: Signal[Option[K]] =
    table.mapDistinct(_.selectedKey).combineLatest(wanted).map((open, full) => full.filter(open.contains)).distinct

  /** The button that was clicked is gone then, so the keyboard goes on at the way back. */
  def open(key: K): UIO[Unit] = wanted.set(Some(key)) *> KitDom.focus(backId)

  private val close: UIO[Unit] = wanted.set(None)

  /** `list`, or the detail of the row in full view. */
  def over[T](rows: Seq[T], key: T => K)(detail: T => UI)(list: => UI): UI =
    shown.render(_.flatMap(k => rows.find(key(_) == k)).fold(list)(row => page(detail(row))))

  private def page(content: UI): UI =
    div(
      cls   := "mp-stack-md",
      width := "100%",
      div(
        cls := "mp-row-sm",
        Button(state.i18n.t("adm-back-to-list"))(
          _.small,
          _.icon := Icon.ArrowLeft,
          idAttr := backId,
          onClick.run(close)
        )
      ),
      Card()(content)
    )
end FullView
