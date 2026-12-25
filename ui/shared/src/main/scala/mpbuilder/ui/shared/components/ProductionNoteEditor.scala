package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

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

    private val saving: VarRef[Boolean] = VarRef(false)

    def start(key: String, current: Option[String]): UIO[Unit] =
      text.set(current.getOrElse("")) *> editingKey.set(Some(key))

    def cancel: UIO[Unit] = editingKey.set(None)

    /** The note of line `key`, or its editor while it is the line being edited and still `editable`. The editor stays
      * mounted when `current` changes underneath it (a background refresh of the order).
      *
      * @param onSave receives the trimmed note (`None` when blank) and returns whether it was saved.
      */
    def render(
        key: String,
        current: Signal[Option[String]],
        editable: Signal[Boolean],
        i18n: AppI18n[Language],
        onSave: Option[String] => UIO[Boolean]
    ): Node =
      given AppI18n[Language] = i18n
      val note                = current.distinct
      val canEdit             = editable.distinct
      div(
        display.contents,
        child <-- editingKey.signal
          .combineWithFn(canEdit)((editing, allowed) => allowed && editing.contains(key))
          .distinct
          .map {
            case true  => editor(key, i18n, onSave)
            case false =>
              div(
                display.contents,
                child <-- note.combineWithFn(canEdit)((text, allowed) => noteView(key, text, allowed, i18n))
              )
          }
      )

    private def editor(key: String, i18n: AppI18n[Language], onSave: Option[String] => UIO[Boolean])(using
        AppI18n[Language]
    ): Node =
      div(
        cls := "mp-production-note-editor",
        stackXs,
        width := "100%",
        TextArea
          .of(text, s"production-note-$key")
          .label(i18n.t("note-production-label"))
          .placeholder(i18n.t("cfg-production-note-placeholder"))
          .rows(2)
          .autoResize
          .mods(onMountFocus)
          .ui,
        div(
          rowSm,
          flexWrap := "wrap",
          Button(i18n.t("note-production-save"), save(onSave)).primary.small.loading(saving.signal).ui,
          Button(i18n.t("note-production-cancel"), cancel).ghost.small.ui
        )
      )

    private def save(onSave: Option[String] => UIO[Boolean]): UIO[Unit] =
      (for
        _   <- saving.set(true)
        raw <- text.get
        ok  <- onSave(Option(raw.trim).filter(_.nonEmpty))
        _   <- cancel.when(ok)
      yield ()).ensuring(saving.set(false))

    private def noteView(key: String, current: Option[String], editable: Boolean, i18n: AppI18n[Language]): Node =
      current match
        case Some(note) =>
          box(
            note,
            i18n,
            if editable then
              Button(i18n.t("note-production-edit"), start(key, current)).ghost.small.mods(padding := "2px 8px").ui
            else emptyNode
          )
        case None if editable =>
          Button(i18n.t("note-production-add"), start(key, None)).ghost.small
            .mods(cls := "mp-production-note-add", alignSelf := "flex-start")
            .ui
        case None => emptyNode

  object Handle:
    def apply(): Handle = new Handle(VarRef(None), VarRef(""))

    def make: UIO[Handle] = ZIO.succeed(apply())
