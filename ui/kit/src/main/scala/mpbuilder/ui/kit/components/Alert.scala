package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Structured feedback alert / banner with semantic icon, title, body, optional action slot, and optional dismiss button. */
object Alert:

  enum Tone derives CanEqual:
    case Info, Success, Warning, Danger

    def cssClass: String = this match
      case Info    => "mp-alert-info"
      case Success => "mp-alert-success"
      case Warning => "mp-alert-warning"
      case Danger  => "mp-alert-danger"

    def defaultIcon: Icon = this match
      case Info    => Icon.Info
      case Success => Icon.CheckCircle
      case Warning => Icon.AlertTriangle
      case Danger  => Icon.XCircle

  def render(
      tone: Tone,
      title: Option[Node] = None,
      body: Node = emptyNode,
      icon: Option[Icon] = None,
      action: Option[Node] = None,
      onDismiss: Option[UIO[Unit]] = None,
      compact: Boolean = false,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    val classes = List("mp-alert", tone.cssClass) ++ Option.when(compact)("mp-alert-compact")
    val glyph   = icon.getOrElse(tone.defaultIcon)
    div(
      cls  := classes.mkString(" "),
      role := (if tone == Tone.Danger || tone == Tone.Warning then "alert" else "status"),
      span(marginTop := "1px", flexShrink := 0.0, Icons(glyph, if compact then 15 else 17)),
      div(
        flexDirection.column,
        gap      := "4px",
        flexGrow := 1.0,
        minWidth := "0",
        title.map(t => div(fontWeight := "700", t)).getOrElse(emptyNode),
        body
      ),
      action.map(a => div(flexShrink := 0.0, a)).getOrElse(emptyNode),
      onDismiss.map { dismissEff =>
        button(
          typ := "button",
          cls := "mp-icon-btn mp-icon-btn-sm",
          aria.label <-- locale.map(l => KitLabels.of(l).dismiss),
          onClick.run(dismissEff),
          Icons(Icon.Close, 14)
        )
      }.getOrElse(emptyNode)
    )
end Alert
