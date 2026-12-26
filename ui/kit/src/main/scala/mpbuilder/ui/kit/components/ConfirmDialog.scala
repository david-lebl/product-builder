package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*

/** Asks before an action with consequences, optionally for the reason of it.
  *
  * {{{
  * dialog.render                                                  // once in the page
  * Button(t("delete"))(_.danger, onClick.run(dialog.open(ConfirmDialog.Config(…))))
  * }}}
  */
object ConfirmDialog:

  /** `reasonErrorText` shows when a required reason is missing; without it, the kit's own text. */
  final case class Config(
      title: Live[String],
      message: Live[String],
      confirmLabel: Live[String],
      cancelLabel: Live[String],
      tone: ButtonTone = ButtonTone.Primary,
      reasonLabel: Option[Live[String]] = None,
      reasonPlaceholder: Option[Live[String]] = None,
      reasonRequired: Boolean = false,
      reasonErrorText: String = "",
      onConfirm: Option[String] => UIO[Unit]
  )

  /** Stateful dialog handle that can be opened from any action bar button. */
  final class Handle(
      val config: VarRef[Option[Config]],
      val reason: FormField[String, Option[String]]
  ):
    def open(cfg: Config): UIO[Unit] = reason.load("") *> config.set(Some(cfg))

    def close: UIO[Unit] = config.set(None) *> reason.load("")

    private def confirm(cfg: Config): UIO[Unit] =
      reason.reveal *> reason.valid.either.flatMap {
        case Left(invalid) => KitDom.focus(invalid.fieldId)
        case Right(text)   => close *> cfg.onConfirm(text)
      }

    def render(using AppI18n[?]): UI =
      config.render(_.fold(UI.empty)(dialog))

    private def dialog(cfg: Config)(using AppI18n[?]): HtmlElement =
      val id         = "confirm-dialog"
      val asksReason = cfg.reasonLabel.isDefined
      // Enter must not destroy anything by accident.
      val startsOnCancel = cfg.tone == ButtonTone.Danger
      Dialog(id, cfg.title, Val(true), close)(
        _.body(
          p(idAttr := s"$id-text", cls := "mp-dialog-text", child.text <-- cfg.message.signal),
          cfg.reasonLabel.fold(UI.empty) { label =>
            TextArea(reason, label)(
              _.placeholder <-- cfg.reasonPlaceholder.fold(Val(""))(_.signal),
              if cfg.reasonRequired then _.required else identity
            )
          }
        ),
        _.footer(
          Button(cfg.cancelLabel)(autoFocus := (startsOnCancel && !asksReason), onClick.run(close)),
          Button(cfg.confirmLabel)(_.tone := cfg.tone, _.submit, autoFocus := (!startsOnCancel && !asksReason))
        ),
        _.onSubmit(confirm(cfg)),
        _.alert,
        aria.describedBy := s"$id-text"
      )
    end dialog
  end Handle

  object Handle:
    def apply(): Handle = UiRuntime.runNow(make)

    def make: UIO[Handle] = ZIO.succeed {
      val config                                 = VarRef(Option.empty[Config])
      val optional: Rule[String, Option[String]] = Rule.optional(Rule.text)
      // Asked for only when the dialog shows the field.
      val rule = config.signal.map {
        case Some(cfg) if cfg.reasonLabel.isDefined && cfg.reasonRequired =>
          val issue =
            if cfg.reasonErrorText.isEmpty then FieldIssue.Required else FieldIssue.Message(cfg.reasonErrorText)
          Rule.required.or(issue).to(text => Right(Some(text)))
        case _ => optional
      }
      new Handle(config, FormField.dynamic("confirm-reason", "", rule))
    }
end ConfirmDialog
