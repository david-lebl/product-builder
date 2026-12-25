package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

import scala.scalajs.js

/** The stack of open layers — dialogs, drawers, popovers, menus, drop-downs — and what they share: Escape and a click
  * outside reach only the topmost one, the keyboard focus moves in and later back to where it came from, and a modal
  * layer keeps Tab inside itself and the page behind it from scrolling.
  *
  * A layer is an element that is mounted while it is open (`child.maybe <-- open…`) and carries [[modal]] or [[popup]]
  * as its last modifier. [[Dialog]], [[Drawer]] and [[Popover]] do that; use the modifiers directly for a surface with
  * markup of its own.
  */
object Overlay:

  private final class Layer(
      val panel: dom.HTMLElement,
      val anchor: Option[dom.Element],
      val modal: Boolean,
      val close: () => UIO[Unit],
      var opener: Option[dom.HTMLElement]
  ):
    def owns(target: dom.Node): Boolean = panel.contains(target) || anchor.exists(_.contains(target))

  /** Topmost first. */
  private var layers: List[Layer] = Nil

  private var pageOverflow = ""
  private var pagePadding  = ""

  /** How many layers are open (stacks the next one above them). */
  private[components] def depth: Int = layers.size

  /** Makes the element a modal layer: the rest of the page is out of reach until `close` has unmounted it. */
  def modal(close: => UIO[Unit]): Mod[HtmlElement] =
    Seq(
      attr("aria-modal") := "true",
      tabIndex           := -1,
      onMountUnmountCallbackWithState[HtmlElement, Layer](
        ctx => open(Layer(ctx.thisNode.ref, None, modal = true, () => close, openerNow), takeFocus = true),
        (_, layer) => layer.foreach(remove)
      )
    )

  /** Makes the element a layer that leaves the page usable: a click or a focus change outside it and its `anchor`
    * closes it. Without `takeFocus` the focus stays where it is (a text field with suggestions). It opens upwards or
    * to the left, or to the right if it is aligned to the end of a trigger near the left edge, where the window would cut
    * it off (`mp-popup-above`, `mp-popup-end`).
    */
  def popup(close: => UIO[Unit], anchor: => dom.Element, takeFocus: Boolean = true): Mod[HtmlElement] =
    Seq[Mod[HtmlElement]](
      if takeFocus then tabIndex := -1 else emptyMod,
      onMountUnmountCallbackWithState[HtmlElement, Layer](
        { ctx =>
          val panel = ctx.thisNode.ref
          fit(panel, anchor)
          val opener = if takeFocus then openerNow else None
          open(Layer(panel, Some(anchor), modal = false, () => close, opener), takeFocus)
        },
        (_, layer) => layer.foreach(remove)
      )
    )

  private def open(layer: Layer, takeFocus: Boolean): Layer =
    listen
    if layer.modal && !layers.exists(_.modal) then lockPage()
    layers = layer :: layers
    if takeFocus then focusInside(layer.panel)
    layer

  private def remove(layer: Layer): Unit =
    val wasTop = layers.headOption.contains(layer)
    layers = layers.filterNot(_ eq layer)
    layers.foreach(above => if above.opener.exists(layer.panel.contains) then above.opener = layer.opener)
    if layer.modal && !layers.exists(_.modal) then unlockPage()
    val active = dom.document.activeElement
    // Focus the user has already moved elsewhere stays there.
    if wasTop && (active == null || active == dom.document.body || layer.panel.contains(active)) then
      layer.opener.flatMap(stillThere).foreach(_.focus())

  /** The element itself, or the one a re-render put in its place. */
  private def stillThere(element: dom.HTMLElement): Option[dom.HTMLElement] =
    if element.isConnected then Some(element)
    else
      Option.when(element.id.nonEmpty)(element.id).flatMap(id => Option(dom.document.getElementById(id))).collect {
        case found: dom.HTMLElement => found
      }

  private def openerNow: Option[dom.HTMLElement] =
    dom.document.activeElement match
      case element: dom.HTMLElement if element != dom.document.body => Some(element)
      case _                                                        => clickedControl

  /** Safari does not focus a button that is clicked. */
  private def clickedControl: Option[dom.HTMLElement] =
    dom.window.asInstanceOf[js.Dynamic].event.asInstanceOf[Any] match
      case ev: dom.MouseEvent =>
        ev.target match
          case target: dom.Element => Option(target.closest(Focusable)).map(_.asInstanceOf[dom.HTMLElement])
          case _                   => None
      case _ => None

  // ── Focus ──────────────────────────────────────────────────────────────────

  private val Focusable =
    "a[href], button, input, select, textarea, iframe, [contenteditable='true'], [tabindex]"

  /** Marks a control that gets the initial focus only if there is nothing else (the close button of a header). */
  private[components] val focusLast: Mod[HtmlElement] = dataAttr("focus-last") := "true"

  /** What Tab stops at, in document order. */
  private def tabStops(panel: dom.HTMLElement): List[dom.HTMLElement] =
    val candidates = panel.querySelectorAll(Focusable).toList.map(_.asInstanceOf[dom.HTMLElement]).filter { element =>
      element.tabIndex >= 0 && !element.hasAttribute("disabled") && element.closest("[hidden]") == null &&
      isRendered(element)
    }
    val radios = candidates.collect { case input: dom.HTMLInputElement if input.`type` == "radio" => input }
    candidates.filter {
      // Of a radio group with a choice, only the chosen one is a stop.
      case input: dom.HTMLInputElement if input.`type` == "radio" && !input.checked =>
        !radios.exists(other => other.name == input.name && other.checked)
      case _ => true
    }

  private def isRendered(element: dom.HTMLElement): Boolean =
    val dynamic = element.asInstanceOf[js.Dynamic]
    js.typeOf(dynamic.checkVisibility) != "function" || dynamic.checkVisibility().asInstanceOf[Boolean]

  /** Focuses the `autofocus` control, else the first one, else the panel itself. */
  private def focusInside(panel: dom.HTMLElement): Unit =
    val stops = tabStops(panel)
    stops
      .find(_.hasAttribute("autofocus"))
      .orElse(stops.find(!_.hasAttribute("data-focus-last")))
      .orElse(stops.headOption)
      .getOrElse(panel)
      .focus()

  private def trap(ev: dom.KeyboardEvent, panel: dom.HTMLElement): Unit =
    val active         = dom.document.activeElement
    val inside         = active != null && panel.contains(active)
    val stops          = tabStops(panel)
    val (edge, target) =
      if ev.shiftKey then (stops.headOption, stops.lastOption) else (stops.lastOption, stops.headOption)
    if stops.isEmpty || !inside || edge.contains(active) || (ev.shiftKey && active == panel) then
      ev.preventDefault()
      target.getOrElse(panel).focus()

  // ── Dismissal ──────────────────────────────────────────────────────────────

  private lazy val listen: Unit =
    dom.document.addEventListener[dom.KeyboardEvent]("keydown", onKey(_), useCapture = true)
    dom.document.addEventListener[dom.MouseEvent]("click", ev => dismissOutside(ev.target), useCapture = true)
    dom.document.addEventListener[dom.FocusEvent]("focusin", ev => onFocus(ev.target), useCapture = true)

  private def onKey(ev: dom.KeyboardEvent): Unit =
    layers.headOption.foreach { top =>
      ev.key match
        case "Escape" if !ev.isComposing =>
          ev.preventDefault()
          ev.stopPropagation()
          UiRuntime.run(top.close())
        case "Tab" => layers.find(_.modal).foreach(layer => trap(ev, layer.panel))
        case _     => ()
    }

  private def onFocus(target: dom.EventTarget): Unit =
    dismissOutside(target)
    (layers.headOption, target) match
      case (Some(top), element: dom.Element)
          if top.modal && !top.panel.contains(element) && element.closest("[aria-modal='true']") == null =>
        focusInside(top.panel)
      case _ => ()

  private def dismissOutside(target: dom.EventTarget): Unit =
    target match
      case node: dom.Node =>
        layers.takeWhile(layer => !layer.modal && !layer.owns(node)).foreach(layer => UiRuntime.run(layer.close()))
      case _ => ()

  // ── Page & placement ───────────────────────────────────────────────────────

  private def lockPage(): Unit =
    val style     = dom.document.body.style
    val scrollbar = dom.window.innerWidth - dom.document.documentElement.clientWidth
    pageOverflow = style.overflow
    pagePadding = style.paddingRight
    style.overflow = "hidden"
    if scrollbar > 0 && scrollbar < 40 then style.paddingRight = s"${scrollbar.toInt}px"

  private def unlockPage(): Unit =
    val style = dom.document.body.style
    style.overflow = pageOverflow
    style.paddingRight = pagePadding

  private def fit(panel: dom.HTMLElement, anchor: dom.Element): Unit =
    val (box, around) = (panel.getBoundingClientRect(), anchor.getBoundingClientRect())
    if box.bottom > dom.window.innerHeight && around.top > dom.window.innerHeight - around.bottom then
      panel.classList.add("mp-popup-above")
    if box.right > dom.window.innerWidth && around.right > box.width then panel.classList.add("mp-popup-end")
    // Right-aligned panels of triggers near the left edge would be cut off there.
    else if box.left < 0 && around.left + box.width <= dom.window.innerWidth then panel.classList.remove("mp-popup-end")
