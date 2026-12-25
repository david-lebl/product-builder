package mpbuilder.ui.shared.components

import kyo.*
import kyo.UI.*
import kyo.Style.{Prop as _, *}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.form.FieldPort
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
    div
      .cssClass("mp-production-note")
      .style(stackXs.padding(8.px, 10.px).rounded(8.px).bg(surface).border(1.px, Palette.border))(
        div.style(rowBetween)(
          span(i18n.t("note-production-label")).style(smallText.fontWeight(FontWeight.w700)),
          action
        ),
        span(note).style(Style.fontSize(13.px).color(inkSecondary).whiteSpace(WhiteSpace.preWrap))
      )

  final class Handle(val editingKey: SignalRef[Option[String]], val text: SignalRef[String]):

    def start(key: String, current: Option[String]): Unit < Sync =
      text.set(current.getOrElse("")).andThen(editingKey.set(Some(key)))

    def cancel: Unit < Sync = editingKey.set(None)

    /** @param onSave receives the trimmed note (`None` when blank) and returns whether it was saved. */
    def render(
        key: String,
        current: Option[String],
        editable: Boolean,
        i18n: AppI18n[Language],
        onSave: Option[String] => Boolean < Async
    ): UI =
      editingKey.render { editing =>
        if editable && editing.contains(key) then editor(i18n, onSave)
        else display(key, current, editable, i18n)
      }

    private def editor(i18n: AppI18n[Language], onSave: Option[String] => Boolean < Async): UI =
      div
        .cssClass("mp-production-note-editor")
        .style(stackXs.width(100.pct))(
          TextArea(FieldPort.over("production-note", text), i18n.t("note-production-label"))
            .placeholder(i18n.t("cfg-production-note-placeholder"))
            .rows(3)
            .compact
            .ui(using i18n),
          div.style(rowSm.flexWrap(FlexWrap.wrap))(
            Button(i18n.t("note-production-save")).primary.small.onClick {
              for
                raw <- text.get
                ok  <- onSave(Option(raw.trim).filter(_.nonEmpty))
                _   <- if ok then cancel else Kyo.unit
              yield ()
            }.ui,
            Button(i18n.t("note-production-cancel")).ghost.small.onClick(cancel).ui
          )
        )

    private def display(key: String, current: Option[String], editable: Boolean, i18n: AppI18n[Language]): UI =
      current match
        case Some(note) =>
          box(
            note,
            i18n,
            if editable then Button(i18n.t("note-production-edit")).ghost.extraSmall.onClick(start(key, current)).ui
            else UI.empty
          )
        case None if editable =>
          div.style(Style.row)(
            Button(i18n.t("note-production-add")).ghost.small
              .layout("mp-production-note-add")
              .onClick(start(key, None))
              .ui
          )
        case None => UI.empty

  object Handle:
    def make: Handle < Sync =
      for
        keyRef  <- Signal.initRef[Option[String]](None)
        textRef <- Signal.initRef("")
      yield new Handle(keyRef, textRef)
