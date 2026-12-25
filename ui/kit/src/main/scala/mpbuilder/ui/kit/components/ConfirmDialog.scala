package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Button as _, TextArea as _, *}
import mpbuilder.ui.kit.form.{Field, Form, Rule}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Asks before an action with consequences, optionally for the reason of it. */
object ConfirmDialog:

  enum DialogTone derives CanEqual:
    case Primary, Amber, Danger

  final case class Config(
      title: Text,
      message: Text,
      confirmLabel: Text,
      cancelLabel: Text,
      tone: DialogTone = DialogTone.Primary,
      reasonLabel: Option[Text] = None,
      reasonPlaceholder: Option[Text] = None,
      reasonRequired: Boolean = false,
      onConfirm: Option[String] => UIO[Unit]
  )

  /** Opened with a [[Config]] from any button; [[render]] goes once into the page. `id` tells apart the dialogs of
    * several handles on one page.
    */
  final class Handle(val config: VarRef[Option[Config]], id: String):

    def open(cfg: Config): UIO[Unit] = config.set(Some(cfg))

    def close: UIO[Unit] = config.set(None)

    def render(using AppI18n[?]): HtmlElement =
      div(cls := "mp-overlay-host", child.maybe <-- config.signal.map(_.map(dialog)))

    private def dialog(cfg: Config)(using AppI18n[?]): HtmlElement =
      val asksReason = cfg.reasonLabel.isDefined
      val rule       = if asksReason && cfg.reasonRequired then Rule.required.map(Some(_)) else Rule.required.optional
      val reason     = Field(s"$id-reason", "", rule)

      Dialog(id, cfg.title, Val(true), close)
        .body(
          Seq[Mod[HtmlElement]](
            p(cls := "mp-dialog-text", child.text <-- Live.signal(cfg.message)),
            cfg.reasonLabel.map(label =>
              TextArea(reason)
                .label(label)
                .requiredWhen(cfg.reasonRequired)
                .placeholder(cfg.reasonPlaceholder.getOrElse(""))
                .ui
            )
          )
        )
        .footer(
          Seq(
            // Enter must not destroy anything by accident.
            Button(cfg.cancelLabel, close).mods(autoFocus := (cfg.tone == DialogTone.Danger && !asksReason)).ui,
            confirmButton(cfg).mods(autoFocus := (cfg.tone != DialogTone.Danger && !asksReason)).ui
          )
        )
        .onSubmit(Form(reason).submit(reason.result)(text => close *> cfg.onConfirm(text)))
        .ui

    private def confirmButton(cfg: Config): Button =
      val button = Button.submit(cfg.confirmLabel)
      cfg.tone match
        case DialogTone.Primary => button.primary
        case DialogTone.Amber   => button.mods(cls := "mp-btn-warning")
        case DialogTone.Danger  => button.danger

  object Handle:
    def apply(id: String = "confirm-dialog"): Handle = new Handle(VarRef(None), id)

    def make: UIO[Handle] = ZIO.succeed(apply())
