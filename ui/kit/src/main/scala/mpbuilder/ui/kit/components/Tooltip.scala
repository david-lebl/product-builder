package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*

/** Accessible hover/focus tooltips with multi-direction placement and multiline text wrapping.
  *
  * Also provides [[Tooltip.help]] — a compact `(?)` info trigger designed to sit next to form field labels.
  */
object Tooltip:

  enum Placement derives CanEqual:
    case Top, Bottom, Left, Right

    def cssClass: String = this match
      case Top    => "mp-tooltip-top"
      case Bottom => "mp-tooltip-bottom"
      case Left   => "mp-tooltip-left"
      case Right  => "mp-tooltip-right"

  private var nextId = 0
  private def freshId(): String =
    nextId += 1
    s"mp-tip-$nextId"

  /** Wraps `trigger` with a tooltip bubble shown on hover or keyboard focus. */
  def wrap(
      text: Signal[String],
      placement: Placement = Placement.Top
  )(trigger: Node): Node =
    val tipId = freshId()
    span(
      cls := "mp-tooltip-wrap",
      trigger,
      span(
        cls    := s"mp-tooltip-bubble ${placement.cssClass}",
        idAttr := tipId,
        role   := "tooltip",
        child.text <-- text
      )
    )

  def wrap(text: String, placement: Placement)(trigger: Node): Node =
    wrap(Val(text), placement)(trigger)

  /** Compact `(?)` icon button with an accessible tooltip, designed for form field labels. */
  def help(
      text: Signal[String],
      placement: Placement = Placement.Top,
      locale: Signal[Locale] = Val(Locale("en"))
  ): Node =
    val tipId = freshId()
    span(
      cls := "mp-tooltip-wrap",
      button(
        typ                   := "button",
        cls                   := "mp-help-btn",
        aria.label <-- locale.map(l => KitLabels.of(l).helpInfo),
        attr("aria-describedby") := tipId,
        Icons(Icon.HelpCircle, 14)
      ),
      span(
        cls    := s"mp-tooltip-bubble ${placement.cssClass}",
        idAttr := tipId,
        role   := "tooltip",
        child.text <-- text
      )
    )

  def help(text: String, placement: Placement): Node =
    help(Val(text), placement)
