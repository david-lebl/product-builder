package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.reactive.*

import scala.concurrent.{ExecutionContext, Future}

import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.kit.components.*
import mpbuilder.shared.Language

/** Shows a line's customer production instructions and, while editable, lets the customer add / change /
  * clear them inline. One [[Handle]] serves a whole view: at most one line (identified by a string key) is
  * in edit mode at a time, and the text lives in its own ref so typing never re-renders the surrounding list.
  * Cart lines only use [[readOnly]]: their instructions change with the rest of the line in the configurator.
  */
object ProductionNoteEditor:

  /** The instructions box without any edit control. */
  def readOnly(note: String, i18n: AppI18n[Language]): Node = box(note, i18n, emptyNode)

  private def box(note: String, i18n: AppI18n[Language], action: Node): Node =
    div(
      cls := "mp-production-note",
      stackXs,
      padding         := "8px 10px",
      borderRadius    := "8px",
      backgroundColor := surface,
      border          := s"1px solid ${Palette.edge}",
      div(rowBetween, span(smallText, fontWeight := "700", child.text <-- i18n.t("note-production-label")), action),
      span(fontSize := "13px", color := inkSecondary, whiteSpace := "pre-wrap", note)
    )

  final class Handle(val editingKey: VarRef[Option[String]], val text: VarRef[String]):

    def start(key: String, current: Option[String]): Unit =
      text.set(current.getOrElse(""))
      editingKey.set(Some(key))

    def cancel: Unit = editingKey.set(None)

    /** @param onSave receives the trimmed note (`None` when blank) and returns whether it was saved. */
    def render(
        key: String,
        current: Option[String],
        editable: Boolean,
        i18n: AppI18n[Language],
        onSave: Option[String] => Future[Boolean]
    )(using ExecutionContext): Node =
      div(
        display.contents,
        child <-- editingKey.map({ editing =>
          if editable && editing.contains(key) then editor(i18n, onSave)
          else noteView(key, current, editable, i18n)
        })
      )

    private def editor(i18n: AppI18n[Language], onSave: Option[String] => Future[Boolean])(using
        ExecutionContext
    ): Node =
      div(
        cls := "mp-production-note-editor",
        stackXs,
        width := "100%",
        label(labelStyle, child.text <-- i18n.t("note-production-label")),
        textArea(
          cls       := "mp-input",
          minHeight := "64px",
          placeholder <-- i18n.t("cfg-production-note-placeholder"),
          value <-- text.signal,
          onInput.mapToValue --> text.writer
        ),
        div(
          rowSm,
          flexWrap := "wrap",
          button(
            cls := "mp-btn mp-btn-primary mp-btn-sm",
            onClick.run {
              val raw = text.get
              onSave(Option(raw.trim).filter(_.nonEmpty)).map { ok =>
                if ok then cancel
              }
            },
            child.text <-- i18n.t("note-production-save")
          ),
          button(
            cls := "mp-btn mp-btn-ghost mp-btn-sm",
            onClick.run(cancel),
            child.text <-- i18n.t("note-production-cancel")
          )
        )
      )

    private def noteView(key: String, current: Option[String], editable: Boolean, i18n: AppI18n[Language]): Node =
      current match
        case Some(note) =>
          box(
            note,
            i18n,
            if editable then
              button(
                cls     := "mp-btn mp-btn-ghost mp-btn-sm",
                padding := "2px 8px",
                onClick.run(start(key, current)),
                child.text <-- i18n.t("note-production-edit")
              )
            else emptyNode
          )
        case None if editable =>
          button(
            cls       := "mp-btn mp-btn-ghost mp-btn-sm mp-production-note-add",
            alignSelf := "flex-start",
            onClick.run(start(key, None)),
            child.text <-- i18n.t("note-production-add")
          )
        case None => emptyNode

  object Handle:
    def apply(): Handle = new Handle(VarRef(None), VarRef(""))

    def make: Handle = apply()
