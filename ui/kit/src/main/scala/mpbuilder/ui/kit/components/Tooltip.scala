package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import org.scalajs.dom

/** Short explanation in a bubble above its trigger. Opens on hover and keyboard focus, closes on Escape.
  *
  * Never put information there that the user needs to complete a task: it is hidden until asked for.
  */
object Tooltip:

  /** `trigger` with a bubble. Give the trigger `aria.describedBy := id` so that screen readers read the bubble too. */
  def apply(id: String, text: Live[String])(trigger: UI): HtmlElement =
    // Closed with Escape until the pointer or the focus comes again.
    val dismissed = Var(false)
    span(
      cls := "mp-tooltip",
      cls("mp-tooltip-dismissed") <-- dismissed,
      onKeyDown.filter(e => e.key == "Escape" && !dismissed.now()).stopPropagation.mapTo(true) --> dismissed,
      onMouseLeave.mapTo(false) --> dismissed,
      eventProp[dom.FocusEvent]("focusout").mapTo(false) --> dismissed,
      trigger,
      span(idAttr := id, role := "tooltip", cls := "mp-tooltip-bubble", child.text <-- text.signal)
    )

  /** The `(?)` button next to a label. A tap focuses it, which opens the bubble on touch screens. */
  def hint(id: String, text: Live[String])(using i18n: AppI18n[?]): HtmlElement =
    apply(id, text)(
      button(
        typ    := "button",
        idAttr := s"$id-btn",
        cls    := "mp-tooltip-hint",
        aria.label <-- i18n.locale.map(l => KitLabels.of(l).help),
        aria.describedBy := id,
        // Safari does not focus a button by itself when it is clicked.
        inContext(btn => onClick --> (_ => btn.ref.focus())),
        Icons(Icon.Info, 14)
      )
    )
