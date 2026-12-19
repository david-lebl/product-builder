package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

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
      onConfirm: Option[String] => UIO[Unit]
  )

  /** Stateful dialog handle that can be opened from any action bar button. */
  final class Handle(
      val config: VarRef[Option[Config]],
      val reason: VarRef[String],
      val error: VarRef[Option[String]]
  ):
    def open(cfg: Config): UIO[Unit] =
      for
        _ <- reason.set("")
        _ <- error.set(None)
        _ <- config.set(Some(cfg))
      yield ()

    def close: UIO[Unit] =
      for
        _ <- config.set(None)
        _ <- reason.set("")
        _ <- error.set(None)
      yield ()

    def render: Node =
      div(
        display.contents,
        child <-- config.map({
          case None      => emptyNode: Node
          case Some(cfg) =>
            val confirmClass = cfg.tone match
              case DialogTone.Danger  => "mp-btn mp-btn-danger"
              case DialogTone.Amber   => "mp-btn mp-btn-secondary"
              case DialogTone.Primary => "mp-btn mp-btn-primary"

            val confirmStyle = cfg.tone match
              case DialogTone.Amber =>
                Seq(backgroundColor := amberSoft, color := amberInk, border := s"1px solid ${amberBorder}")
              case _ => Seq()

            div(
              cls := "mp-modal-backdrop",
              div(
                cls := "mp-modal",
                div(
                  rowBetween,
                  h3(margin := "0", fontSize := "18px", fontWeight := "800", color := ink, cfg.title),
                  button(
                    cls        := "mp-icon-btn mp-icon-btn-sm",
                    aria.label := "Close",
                    onClick.run(close),
                    Icons(Icons.Icon.Close, 16)
                  )
                ),
                p(margin := "0", fontSize := "14px", color := inkSecondary, lineHeight := "1.5", cfg.message),
                cfg.reasonLabel match
                  case Some(lbl) =>
                    TextArea.of(
                      ref = reason,
                      label = Some(span(lbl)),
                      required = cfg.reasonRequired,
                      placeholder = Val(cfg.reasonPlaceholder.getOrElse("")),
                      error = error.signal,
                      minHeight = Some("84px"),
                      onChange = Some(v =>
                        reason
                          .set(v) *> error.get.flatMap(e => if e.isDefined then error.set(None) else ZIO.unit)
                      )
                    )
                  case None => emptyNode,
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
        })
      )

  object Handle:
    def apply(): Handle = new Handle(VarRef(None), VarRef(""), VarRef(None))

    def make: UIO[Handle] = ZIO.succeed(apply())
