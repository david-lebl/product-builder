package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Span as _, *, given}
import kyo.{Signal as _, Var as _, *}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Reusable confirmation modal dialog supporting optional or required reason text. */
object ConfirmDialog:

  enum DialogTone:
    case Primary, Amber, Danger

  final case class Config(
      title: String,
      message: String,
      confirmLabel: String,
      cancelLabel: String,
      tone: DialogTone = DialogTone.Primary,
      reasonLabel: Option[String] = None,
      reasonPlaceholder: Option[String] = None,
      reasonRequired: Boolean = false,
      reasonErrorText: String = "Please provide a reason",
      onConfirm: Option[String] => Unit < Async
  )

  /** Stateful dialog handle that can be opened from any action bar button. */
  final class Handle(
      val config: Ref[Option[Config]],
      val reason: Ref[String],
      val error: Ref[Option[String]]
  ):
    def open(cfg: Config): Unit < Async =
      for
        _ <- reason.set("")
        _ <- error.set(None)
        _ <- config.set(Some(cfg))
      yield ()

    def close: Unit < Async =
      for
        _ <- config.set(None)
        _ <- reason.set("")
        _ <- error.set(None)
      yield ()

    def render: UI =
      config.render {
        case None      => UI.empty: UI
        case Some(cfg) =>
          val confirmClass = cfg.tone match
            case DialogTone.Danger  => "mp-btn mp-btn-danger"
            case DialogTone.Amber   => "mp-btn mp-btn-secondary"
            case DialogTone.Primary => "mp-btn mp-btn-primary"

          val confirmStyle = cfg.tone match
            case DialogTone.Amber =>
              UI.fragment(backgroundColor := amberSoft, color := amberInk, border := s"1px solid ${amberBorder}")
            case _ => UI.fragment()

          div(
            cls := "mp-modal-backdrop",
            div(
              cls := "mp-modal",
              div(
                cls := "mp-row-between",
                h3(margin := "0", fontSize := "18px", fontWeight := "800", color := ink, cfg.title),
                button(
                  cls        := "mp-icon-btn mp-icon-btn-sm",
                  aria.label := "Close",
                  onClick.run(close),
                  Icons(Icons.Icon.Close, 16)
                )
              ),
              p(margin := "0", fontSize := "14px", color := inkSecondary, lineHeight := "1.5", cfg.message),
              (cfg.reasonLabel match
                case Some(lbl) =>
                  div(
                    cls := "mp-stack-xs",
                    label(cls := "mp-label", lbl),
                    textArea(
                      cls       := "mp-input",
                      minHeight := "84px",
                      bindValue(reason),
                      placeholder.bind(cfg.reasonPlaceholder.getOrElse("")),
                      onInput.mapToValue.runWith(v =>
                        reason
                          .set(v)
                          .andThen(
                            error.get.flatMap(e => if e.isDefined then error.set(None) else Kyo.unit)
                          )
                      )
                    ),
                    error.render {
                      case Some(e) =>
                        span(fontSize := "12px", fontWeight := "600", color := roseInk, e)
                      case None => UI.empty: UI
                    }
                  )
                case None => UI.empty
              ),
              div(
                flexDirection.row,
                justifyContent := "flex-end",
                gap            := "10px",
                padding        := "8px 0 0 0",
                button(cls := "mp-btn mp-btn-secondary", onClick.run(close), cfg.cancelLabel),
                button(
                  cls := confirmClass,
                  confirmStyle,
                  onClick.run({
                    for
                      raw <- reason.get
                      trimmed = raw.trim
                      _ <-
                        if cfg.reasonLabel.isDefined && cfg.reasonRequired && trimmed.isEmpty then
                          error.set(Some(cfg.reasonErrorText))
                        else
                          val arg = Option.when(trimmed.nonEmpty)(trimmed)
                          for
                            _ <- close
                            _ <- cfg.onConfirm(arg)
                          yield ()
                    yield ()
                  }),
                  cfg.confirmLabel
                )
              )
            )
          )
      }

  object Handle:
    def make: Handle < Sync =
      for
        c <- Ref.init[Option[Config]](None)
        r <- Ref.init("")
        e <- Ref.init[Option[String]](None)
      yield new Handle(c, r, e)
