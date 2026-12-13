package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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
  def readOnly(note: String, i18n: AppI18n[Language]): UI = box(note, i18n, UI.empty)

  private def box(note: String, i18n: AppI18n[Language], action: UI): UI =
    div(
      cls             := "mp-production-note",
      cls             := "mp-stack-xs",
      padding         := "8px 10px",
      borderRadius    := "8px",
      backgroundColor := surface,
      border          := s"1px solid ${Palette.borderDefault}",
      div(
        cls := "mp-row-between",
        span(cls := "mp-small", fontWeight := "700", i18n.t("note-production-label")),
        action
      ),
      span(fontSize := "13px", color := inkSecondary, whiteSpace := "pre-wrap", note)
    )

  final class Handle(val editingKey: Ref[Option[String]], val text: Ref[String]):

    def start(key: String, current: Option[String]): IO[Unit] =
      text.set(current.getOrElse("")).flatMap(_ => editingKey.set(Some(key)))

    def cancel: IO[Unit] = editingKey.set(None)

    /** @param onSave receives the trimmed note (`None` when blank) and returns whether it was saved. */
    def render(
        key: String,
        current: Option[String],
        editable: Boolean,
        i18n: AppI18n[Language],
        onSave: Option[String] => IO[Boolean]
    ): UI =
      editingKey.render { editing =>
        if editable && editing.contains(key) then editor(i18n, onSave)
        else display(key, current, editable, i18n)
      }

    private def editor(i18n: AppI18n[Language], onSave: Option[String] => IO[Boolean]): UI =
      div(
        cls   := "mp-production-note-editor",
        cls   := "mp-stack-xs",
        width := "100%",
        label(cls := "mp-label", i18n.t("note-production-label")),
        i18n.t("cfg-production-note-placeholder").render { ph =>
          textArea(cls := "mp-input", minHeight := "64px", placeholder.bind(ph), bindValue(text))
        },
        div(
          cls      := "mp-row-sm",
          flexWrap := "wrap",
          button(
            cls := "mp-btn mp-btn-primary mp-btn-sm",
            onClick.run({
              for
                raw <- text.get
                ok  <- onSave(Option(raw.trim).filter(_.nonEmpty))
                _   <- if ok then cancel else IO.unit
              yield ()
            }),
            i18n.t("note-production-save")
          ),
          button(cls := "mp-btn mp-btn-ghost mp-btn-sm", onClick.run(cancel), i18n.t("note-production-cancel"))
        )
      )

    private def display(key: String, current: Option[String], editable: Boolean, i18n: AppI18n[Language]): UI =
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
                i18n.t("note-production-edit")
              )
            else UI.empty
          )
        case None if editable =>
          button(
            cls       := "mp-btn mp-btn-ghost mp-btn-sm mp-production-note-add",
            alignSelf := "flex-start",
            onClick.run(start(key, None)),
            i18n.t("note-production-add")
          )
        case None => UI.empty

  object Handle:
    def make: IO[Handle] =
      for
        keyRef  <- Ref.init[Option[String]](None)
        textRef <- Ref.init("")
      yield new Handle(keyRef, textRef)
