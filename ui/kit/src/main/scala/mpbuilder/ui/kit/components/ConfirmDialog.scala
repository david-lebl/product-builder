package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.IO
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.state.Ref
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
      onConfirm: Option[String] => IO[Unit]
  )

  /** Stateful dialog handle that can be opened from any action bar button. */
  final class Handle(
      val config: Ref[Option[Config]],
      val reason: FormField[String, Option[String]]
  ):
    def open(cfg: Config): IO[Unit] = reason.load("") *> config.set(Some(cfg))

    def close: IO[Unit] = config.set(None) *> reason.load("")

    private def confirm(cfg: Config): IO[Unit] =
      reason.reveal *> reason.valid.value.flatMap {
        case Left(invalid) => KitDom.focus(invalid.fieldId)
        case Right(text)   => close *> cfg.onConfirm(text)
      }

    def render(using i18n: AppI18n[?]): UI =
      config.render {
        case None      => UI.empty: UI
        case Some(cfg) =>
          div(
            cls := "mp-modal-backdrop",
            div(
              cls := "mp-modal",
              div(
                cls := "mp-row-between",
                h3(margin := "0", fontSize := "18px", fontWeight := "800", color := ink, cfg.title),
                IconButton(Icons.Icon.Close, i18n.locale.map(KitLabels.of(_).close))(_.small, onClick.run(close))
              ),
              p(margin := "0", fontSize := "14px", color := inkSecondary, lineHeight := "1.5", cfg.message),
              cfg.reasonLabel.fold(UI.empty) { label =>
                TextArea(reason, label)(
                  _.placeholder := cfg.reasonPlaceholder.getOrElse(""),
                  if cfg.reasonRequired then _.required else identity
                )
              },
              div(
                flexDirection.row,
                justifyContent := "flex-end",
                gap            := "10px",
                padding        := "8px 0 0 0",
                Button(cfg.cancelLabel)(onClick.run(close)),
                Button(cfg.confirmLabel)(
                  _.tone := cfg.tone,
                  onClick.run(confirm(cfg))
                )
              )
            )
          )
      }

  object Handle:
    def make: IO[Handle] = IO {
      val config                                 = Ref.make(Option.empty[Config])
      val optional: Rule[String, Option[String]] = Rule.optional(Rule.text)
      // Asked for only when the dialog shows the field.
      val rule = config.signal.map {
        case Some(cfg) if cfg.reasonLabel.isDefined && cfg.reasonRequired =>
          Rule.required.or(FieldIssue.Message(cfg.reasonErrorText)).to(text => Right(Some(text)))
        case _ => optional
      }
      new Handle(config, FormField.dynamic("confirm-reason", "", rule))
    }
