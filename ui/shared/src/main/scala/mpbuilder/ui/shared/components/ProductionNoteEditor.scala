package mpbuilder.ui.shared.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.{FieldIssue, FieldPort}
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
  def readOnly(note: String, i18n: AppI18n[Language]): UI = box(note, i18n, UI.empty)

  private def box(note: String, i18n: AppI18n[Language], action: UI): UI =
    div(
      cls             := "mp-production-note",
      cls             := "mp-stack-xs",
      padding         := "8px 10px",
      borderRadius    := "8px",
      backgroundColor := surface,
      border          := s"1px solid ${Palette.edge}",
      div(
        cls := "mp-row-between",
        span(cls := "mp-small", fontWeight := "700", i18n.t("note-production-label")),
        action
      ),
      span(fontSize := "13px", color := inkSecondary, whiteSpace := "pre-wrap", note)
    )

  final class Handle(
      val editingKey: VarRef[Option[String]],
      val text: VarRef[String],
      val saving: VarRef[Boolean],
      val saveFailed: VarRef[Boolean]
  ):

    /** Ignored while a note is being saved, like [[cancel]]: the answer belongs to the editor that is open. */
    def start(key: String, current: Option[String]): UIO[Unit] =
      ZIO
        .unlessZIO(saving.get)(text.set(current.getOrElse("")) *> saveFailed.set(false) *> editingKey.set(Some(key)))
        .unit

    def cancel: UIO[Unit] = ZIO.unlessZIO(saving.get)(editingKey.set(None)).unit

    /** One save at a time; the editor closes when it succeeded and keeps the text when it did not. */
    private def save(onSave: Option[String] => UIO[Boolean]): UIO[Unit] =
      val attempt =
        for
          _   <- saveFailed.set(false)
          raw <- text.get
          ok  <- onSave(Option(raw.trim).filter(_.nonEmpty))
          _   <- if ok then editingKey.set(None) else saveFailed.set(true)
        yield ()
      saving.getAndSet(true).flatMap {
        case true  => ZIO.unit
        case false => attempt.onError(_ => saveFailed.set(true)).ensuring(saving.set(false))
      }

    /** @param onSave receives the trimmed note (`None` when blank) and returns whether it was saved. */
    def render(
        key: String,
        current: Option[String],
        editable: Boolean,
        i18n: AppI18n[Language],
        onSave: Option[String] => UIO[Boolean]
    ): UI =
      editingKey.render { editing =>
        if editable && editing.contains(key) then editor(i18n, onSave)
        else display(key, current, editable, i18n)
      }

    private def editor(i18n: AppI18n[Language], onSave: Option[String] => UIO[Boolean]): UI =
      val issue = saveFailed.signal.map(Option.when(_)(FieldIssue.App("note-production-save-failed")))
      val port  = FieldPort.of("production-note", text.signal, issue)(v => saveFailed.set(false) *> text.set(v))
      div(
        // Not for a dialog around it.
        onKeyDown.filter(e => e.key == "Escape" && !isComposing(e)).preventDefault.run(cancel),
        cls   := "mp-production-note-editor",
        cls   := "mp-stack-xs",
        width := "100%",
        TextArea(port, i18n.t("note-production-label"))(
          _.compact,
          _.placeholder <-- i18n.t("cfg-production-note-placeholder"),
          _.readOnly <-- saving
        )(using i18n),
        div(
          cls      := "mp-row-sm",
          flexWrap := "wrap",
          Button(i18n.t("note-production-save"))(
            _.primary,
            _.small,
            _.busy <-- saving,
            onClick.run(save(onSave))
          ),
          Button(i18n.t("note-production-cancel"))(
            _.ghost,
            _.small,
            _.disabled <-- saving,
            onClick.run(cancel)
          )
        )
      )

    private def display(key: String, current: Option[String], editable: Boolean, i18n: AppI18n[Language]): UI =
      current match
        case Some(note) =>
          box(
            note,
            i18n,
            if editable then
              Button(i18n.t("note-production-edit"))(_.ghost, _.extraSmall, onClick.run(start(key, current)))
            else UI.empty
          )
        case None if editable =>
          Button(i18n.t("note-production-add"))(
            _.ghost,
            _.small,
            _.icon := Icons.Icon.Plus,
            cls       := "mp-production-note-add",
            alignSelf := "flex-start",
            onClick.run(start(key, None))
          )
        case None => UI.empty

  object Handle:
    def apply(): Handle = UiRuntime.runNow(make)

    def make: UIO[Handle] =
      for
        keyRef  <- VarRef.make[Option[String]](None)
        textRef <- VarRef.make("")
        saving  <- VarRef.make(false)
        failed  <- VarRef.make(false)
      yield new Handle(keyRef, textRef, saving, failed)
