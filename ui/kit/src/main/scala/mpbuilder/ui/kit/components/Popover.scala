package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import mpbuilder.ui.kit.dom.KitDom

/** A small panel below the control that opened it, for a few settings or details. The page stays usable: a click
  * anywhere else and Escape close it. For a list of actions use [[ActionMenu]], for anything longer a [[Dialog]].
  *
  * {{{
  * Popover.anchor(
  *   Button(t("filter")).expanded(open).onClick(open.set(true)).ui,
  *   UI.when(open)(Popover("filter-popover", t("filter"), open.set(false))(fields))
  * )
  * }}}
  */
object Popover:

  /** Keeps the panel at its control. */
  def anchor(control: UI, panel: UI): UI = div.cssClass("mp-popover-anchor")(control, panel)

  /** The panel; it is open while it is rendered. `id` must be unique on the page. */
  def apply(id: String, label: Prop[String], onClose: => Unit < Async)(content: UI*): UI =
    label.asSignal.render(name =>
      panel(id, "popover", "mp-popover", onClose)(_.role("dialog").aria("label", name))(content*)
    )

  /** The transparent layer that closes the panel, and the panel. */
  private[components] def panel(id: String, kind: String, cssClass: String, onClose: => Unit < Async)(
      attributes: Ast.Div => Ast.Div
  )(content: UI*): UI =
    KitDom.keepOverlays()
    UI.fragment(
      backdrop(onClose),
      attributes(div.id(id).cssClass(cssClass).data("mp-overlay", kind))(UI.fragment(content*))
    )

  private[components] def backdrop(onClose: => Unit < Async): UI =
    div.cssClass("mp-popover-backdrop").data("mp-dismiss", "true").onClick(onClose)()
