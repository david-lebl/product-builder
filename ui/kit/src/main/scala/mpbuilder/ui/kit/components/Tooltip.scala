package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*

/** A short explanation shown while its trigger is hovered or has the keyboard focus. */
object Tooltip:

  enum Placement derives CanEqual:
    case Top, Bottom, Left, Right

    private[Tooltip] def cssClass: String = s"mp-tooltip-${toString.toLowerCase}"

  /** `trigger` described by a bubble with the DOM id `id`. No bubble shows while the text is blank. */
  def wrap(id: String, text: Text, placement: Placement = Placement.Top)(trigger: HtmlElement): HtmlElement =
    val content = Live.signal(text)
    span(
      cls := "mp-tooltip-wrap",
      trigger.amend(attr("aria-describedby") := id),
      span(
        idAttr := id,
        cls    := s"mp-tooltip-bubble ${placement.cssClass}",
        role   := "tooltip",
        hidden <-- content.map(_.isBlank),
        child.text <-- content
      )
    )

  /** A `(?)` button revealing `text`, for labels and headings. */
  def help(id: String, text: Text, placement: Placement = Placement.Top)(using i18n: AppI18n[?]): HtmlElement =
    wrap(id, text, placement)(
      button(
        typ := "button",
        cls := "mp-help-btn",
        aria.label <-- i18n.locale.map(KitLabels.of(_).help),
        Icons(Icon.HelpCircle, 14)
      )
    )
