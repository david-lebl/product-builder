package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Panel floating next to the control that opens it; the page stays usable, and a click outside closes it.
  *
  * {{{
  * Popover("orders-filter", i18n.t("filter"), open.signal, open.set(false))(
  *   Button(i18n.t("filter"), open.update(!_)).icon(Icon.Filter).ui
  * )(filterForm(state)).alignEnd.ui
  * }}}
  *
  * The trigger opens and closes it itself; it only gets the ARIA attributes here. The content is evaluated and mounted
  * once per opening.
  */
final case class Popover private (
    private val id: String,
    private val name: Signal[String],
    private val open: Signal[Boolean],
    private val close: () => UIO[Unit],
    private val trigger: HtmlElement,
    private val content: () => Mod[HtmlElement],
    private val placement: String = "",
    private val takesFocus: Boolean = true
):

  /** Aligned with the right edge of the trigger instead of the left one. */
  def alignEnd: Popover = copy(placement = "mp-popup-end")

  /** Leaves the keyboard focus on the trigger (a text field that is typed into while the panel shows). */
  def keepFocus: Popover = copy(takesFocus = false)

  def ui: HtmlElement =
    val shown = open.distinct
    trigger.amend(
      attr("aria-haspopup") := "dialog",
      attr("aria-expanded") <-- shown.map(_.toString),
      attr("aria-controls") <-- shown.map(if _ then id else "")
    )
    div(
      cls := "mp-popover-wrap",
      trigger,
      child.maybe <-- shown.map(
        Option.when(_)(
          div(
            idAttr := id,
            cls    := s"mp-popup mp-popover $placement",
            role   := "dialog",
            aria.label <-- name,
            content(),
            Overlay.popup(close(), trigger.ref, takesFocus)
          )
        )
      )
    )

object Popover:
  def apply(id: String, ariaLabel: Text, open: Signal[Boolean], onClose: => UIO[Unit])(trigger: HtmlElement)(
      content: => Mod[HtmlElement]
  ): Popover = new Popover(id, Live.signal(ariaLabel), open, () => onClose, trigger, () => content)
