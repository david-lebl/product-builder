package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Reusable confirmation modal dialog supporting optional or required reason text. */
object ConfirmDialog:

  final case class Config(
      title: String,
      message: String,
      confirmLabel: String,
      cancelLabel: String,
      tone: ButtonTone = ButtonTone.Primary,
      reasonLabel: Option[String] = None,
      reasonPlaceholder: Option[String] = None,
      reasonRequired: Boolean = false,
      reasonErrorText: String = "Please provide a reason",
      onConfirm: Option[String] => Unit < Async
  )

  /** Stateful dialog handle that can be opened from any action bar button. */
  final class Handle private[ConfirmDialog] (
      val config: SignalRef[Option[Config]],
      /** The typed reason; required when the open dialog says so. */
      val reason: FormField[String, String]
  ):
    def open(cfg: Config): Unit < Async = reason.reset.andThen(config.set(Some(cfg)))
    def close: Unit < Async             = config.set(None).andThen(reason.reset)

    /** Closes the dialog and runs its action, or shows that the reason is missing. */
    private[components] def confirm: Unit < Async =
      config.get.map {
        case None      => Kyo.unit
        case Some(cfg) =>
          reason.reveal.andThen(Abort.run[FormInvalid](reason.valid)).map {
            case Result.Success(text) => close.andThen(cfg.onConfirm(Option.when(text.nonEmpty)(text)))
            case _                    => KitDom.focus(reason.id)
          }
      }

    def render(using i18n: AppI18n[?]): UI =
      config.render {
        case None      => UI.empty: UI
        case Some(cfg) =>
          div.cssClass("mp-modal-backdrop")(
            div
              .cssClass("mp-modal")
              .role("dialog")
              .aria("modal", "true")
              .aria("label", cfg.title)(
                div.style(rowBetween)(
                  h3(cfg.title).style(Style.margin(0.px).fontSize(18.px).fontWeight(FontWeight.w800).color(ink)),
                  IconButton(Icons.Icon.Close, i18n.locale.map(KitLabels.of(_).close)).small.onClick(close).ui
                ),
                p(cfg.message).style(Style.margin(0.px).fontSize(14.px).color(inkSecondary).lineHeight(1.5)),
                cfg.reasonLabel.fold(UI.empty) { label =>
                  val field = TextArea(reason, label).placeholder(cfg.reasonPlaceholder.getOrElse(""))
                  (if cfg.reasonRequired then field.required else field).ui
                },
                div.style(Style.row.justify(Justification.end).gap(10.px).padding(8.px, 0.px, 0.px, 0.px))(
                  Button(cfg.cancelLabel).onClick(close).ui,
                  Button(cfg.confirmLabel).tone(cfg.tone).onClick(confirm).ui
                )
              )
          )
      }

  object Handle:
    def make: Handle < Sync =
      for
        config <- Signal.initRef[Option[Config]](None)
        rule = config.map[Rule[String, String]] {
          case Some(cfg) if cfg.reasonLabel.isDefined && cfg.reasonRequired =>
            Rule.required.or(FieldIssue.Message(cfg.reasonErrorText))
          case _ => Rule.text
        }(using CanEqual.derived)
        reason <- FormField.dynamic("confirm-reason", "", rule)
      yield new Handle(config, reason)
