package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.FieldPort
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*

/** The row above a [[DataTable]]: title, search box, the page's own controls and the button for a new item. */
private[components] object TableToolbar:

  def apply[T, K](domId: String, o: DataTable.Options[T], state: VarRef[TableState[K]])(using AppI18n[?]): HtmlElement =
    div(
      cls := "mp-dt-header-top",
      div(
        cls := "mp-dt-title-block",
        o.heading.fold(UI.empty)(text => h2(cls := "mp-dt-title", child.text <-- text)),
        o.note.fold(UI.empty)(text => span(cls := "mp-small", child.text <-- text))
      ),
      div(
        cls := "mp-dt-controls",
        o.searching.fold(UI.empty)(s => div(cls := "mp-dt-search", searchBox(domId, s.placeholder, state))),
        o.extraControls,
        o.creating.fold(UI.empty)(create => createButton(domId, create.buttonLabel, state))
      )
    )

  private def searchBox[K](domId: String, text: Signal[String], state: VarRef[TableState[K]])(using
      AppI18n[?]
  ): HtmlElement =
    val port = FieldPort.of(s"$domId-search", state.signal.map(_.search).distinct)(typed =>
      state.update(_.copy(search = typed).firstPage)
    )
    SearchField(port, text)(_.placeholder <-- text, _.small)

  def createId(domId: String): String = s"$domId-create"

  private def createButton[K](domId: String, text: Live[String], state: VarRef[TableState[K]]): HtmlElement =
    val isOpen = state.signal.map(_.isCreating).distinct
    Button(text)(
      _.small,
      _.tone <-- isOpen.map(if _ then ButtonTone.Secondary else ButtonTone.Primary),
      _.icon <-- isOpen.map(if _ then Icon.Close else Icon.Plus),
      _.expanded <-- isOpen,
      idAttr := createId(domId),
      onClick.run(state.update { now =>
        if now.isCreating then now.copy(isCreating = false) else now.copy(isCreating = true, selectedKey = None)
      })
    )
end TableToolbar
