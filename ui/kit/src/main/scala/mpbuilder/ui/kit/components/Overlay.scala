package mpbuilder.ui.kit.components

import scala.scalajs.js

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

/** The stack of open layers — dialogs, drawers, popovers, menus, drop-down lists — and what they share: Escape and a
  * click outside reach only the topmost one, the keyboard focus moves in and later back to where it came from, and a
  * modal layer keeps Tab inside itself and the page behind it from scrolling.
  *
  * A layer is an element that is mounted while it is open (`child.maybe <-- open…`) and carries [[modal]] or [[popup]]
  * as its LAST modifier. `Dialog`, `Drawer`, `Popover` and `Menu` do that.
  *
  * A control that uses Escape itself (a search field with text in it) stops the event, so the layer does not get it.
  */
object Overlay:

  final private class Layer(
      val panel: dom.HTMLElement,
      val anchor: Option[dom.Element],
      val isModal: Boolean,
      val close: () => UIO[Unit],
      var opener: Option[dom.HTMLElement],
      val onClosed: () => Unit = () => ()
  ):
    def owns(target: dom.Node): Boolean = panel.contains(target) || anchor.exists(_.contains(target))

  /** Topmost first. */
  private var layers: List[Layer] = Nil

  /** A part of the page that Escape closes, e.g. a [[DetailPane]]. It is no layer: the rest of the page stays usable. */
  final private class Pane(val element: dom.HTMLElement, val close: () => UIO[Unit])

  /** The last opened first. */
  private var panes: List[Pane] = Nil

  private var pageOverflow = ""
  private var pagePadding  = ""

  /** How many layers are open: the next one goes above them. */
  private[components] def depth: Int = layers.size

  /** Makes the element a modal layer: the rest of the page is out of reach until `close` has unmounted it. */
  def modal(close: => UIO[Unit]): UI = UI.fragment(
    ariaAttr("modal") := "true",
    tabIndex          := -1,
    layer(el => open(new Layer(el, None, true, () => close, currentOpener), takeFocus = true))
  )

  /** Makes the element a layer that leaves the page usable: a click or a focus change outside it and its `anchor`
    * closes it. Without `takeFocus` the focus stays where it is, e.g. in a text field with suggestions.
    *
    * Give the element the class `mp-popup`: it opens under the anchor's positioned parent, or upwards or aligned to the
    * other edge where the window would cut it off. It also leaves a scrolling box that would cut it off.
    */
  def popup(close: => UIO[Unit], anchor: => dom.Element, takeFocus: Boolean = true): UI = UI.fragment(
    if takeFocus then tabIndex := -1 else UI.empty,
    layer { el =>
      val release = fit(el, anchor)
      val opener  = if takeFocus then currentOpener else None
      open(new Layer(el, Some(anchor), false, () => close, opener, release), takeFocus)
    }
  )

  /** Lets Escape close the element while it is on the page, unless a layer above it is open. */
  private[components] def escapable(close: => UIO[Unit]): UI =
    onMountUnmountCallbackWithState[HtmlElement, Pane](
      ctx =>
        listen
        val pane = new Pane(ctx.thisNode.ref, () => close)
        panes = pane :: panes
        pane
      ,
      (_, mounted) => mounted.foreach(pane => panes = panes.filterNot(_ eq pane))
    )

  /** Marks a control that gets the initial focus only when there is nothing else, e.g. the close button of a header. */
  private[components] val focusLast: UI = dataAttr("focus-last") := "true"

  /** Marks what shows above all layers and belongs to none, e.g. toasts: using it closes nothing. */
  private[components] val aboveLayers: UI = dataAttr("above-layers") := "true"

  private def isAboveLayers(target: dom.EventTarget): Boolean = target match
    case element: dom.Element => element.closest("[data-above-layers]") != null
    case _                    => false

  private def layer(start: dom.HTMLElement => Layer): UI =
    onMountUnmountCallbackWithState[HtmlElement, Layer](
      ctx => start(ctx.thisNode.ref),
      (_, started) => started.foreach(remove)
    )

  private def open(added: Layer, takeFocus: Boolean): Layer =
    listen
    if added.isModal && !layers.exists(_.isModal) then lockPage()
    layers = added :: layers
    if takeFocus then focusInside(added.panel)
    added

  private def remove(closed: Layer): Unit =
    val wasTop = layers.headOption.contains(closed)
    layers = layers.filterNot(_ eq closed)
    closed.onClosed()
    layers.foreach(above => if above.opener.exists(closed.panel.contains) then above.opener = closed.opener)
    if closed.isModal && !layers.exists(_.isModal) then unlockPage()
    val active = dom.document.activeElement
    // Focus the user has already moved elsewhere stays there.
    if wasTop && (active == null || active == dom.document.body || closed.panel.contains(active)) then
      closed.opener.flatMap(stillThere).foreach(_.focus())

  /** The element itself, or the one with its id that a re-render put in its place. */
  private def stillThere(element: dom.HTMLElement): Option[dom.HTMLElement] =
    if dom.document.contains(element) then Some(element)
    else
      Option(element.id).filter(_.nonEmpty).flatMap(id => Option(dom.document.getElementById(id))).collect {
        case found: dom.HTMLElement => found
      }

  private def currentOpener: Option[dom.HTMLElement] = dom.document.activeElement match
    case element: dom.HTMLElement if element != dom.document.body => Some(element)
    case _                                                        => clickedControl

  /** Safari does not focus a button that is clicked. */
  private def clickedControl: Option[dom.HTMLElement] =
    (dom.window.asInstanceOf[js.Dynamic].event: Any) match
      case ev: dom.MouseEvent =>
        ev.target match
          case target: dom.Element => Option(target.closest(Focusable)).map(_.asInstanceOf[dom.HTMLElement])
          case _                   => None
      case _ => None

  // ── Focus ──────────────────────────────────────────────────────────────────

  private val Focusable =
    "a[href], button, input, select, textarea, iframe, summary, [contenteditable='true'], [tabindex]"

  /** What Tab stops at, in document order. */
  private def tabStops(panel: dom.HTMLElement): List[dom.HTMLElement] =
    val candidates = panel.querySelectorAll(Focusable).toList.map(_.asInstanceOf[dom.HTMLElement]).filter { el =>
      el.tabIndex >= 0 && !el.hasAttribute("disabled") && el.closest("[hidden]") == null && isRendered(el)
    }
    val radios = candidates.collect { case input: dom.HTMLInputElement if input.`type` == "radio" => input }
    candidates.filter {
      // Of a radio group with a choice, only the chosen one is a stop.
      case input: dom.HTMLInputElement if input.`type` == "radio" && !input.checked =>
        !radios.exists(other => other.name == input.name && other.checked)
      case _ => true
    }

  private def isRendered(element: dom.HTMLElement): Boolean =
    val el = element.asInstanceOf[js.Dynamic]
    js.typeOf(el.checkVisibility) != "function" || el.checkVisibility().asInstanceOf[Boolean]

  /** Focuses the `autofocus` control, else the first one, else the panel itself. */
  private def focusInside(panel: dom.HTMLElement): Unit =
    val stops = tabStops(panel)
    stops
      .find(_.hasAttribute("autofocus"))
      .orElse(stops.find(!_.hasAttribute("data-focus-last")))
      .getOrElse(panel)
      .focus()

  private def trap(ev: dom.KeyboardEvent, panel: dom.HTMLElement): Unit =
    val active         = dom.document.activeElement
    val inside         = active != null && panel.contains(active)
    val stops          = tabStops(panel)
    val (edge, target) =
      if ev.shiftKey then (stops.headOption, stops.lastOption) else (stops.lastOption, stops.headOption)
    if stops.isEmpty || !inside || edge.exists(_ eq active) || (ev.shiftKey && (active eq panel)) then
      ev.preventDefault()
      target.getOrElse(panel).focus()

  // ── Dismissal ──────────────────────────────────────────────────────────────

  private lazy val listen: Unit =
    dom.document.addEventListener[dom.KeyboardEvent]("keydown", onKey(_))
    dom.document.addEventListener[dom.MouseEvent]("click", ev => dismissOutside(ev.target), useCapture = true)
    dom.document.addEventListener[dom.FocusEvent]("focusin", ev => onFocusMoved(ev.target), useCapture = true)

  private def onKey(ev: dom.KeyboardEvent): Unit =
    ev.key match
      case "Escape" if !isComposing(ev) && !ev.defaultPrevented =>
        val top = layers.headOption
        // A pane inside the topmost layer closes before it; one under the layer waits.
        val pane = panes.find(p => top.forall(_.panel.contains(p.element)) && isRendered(p.element))
        pane.map(_.close).orElse(top.map(_.close)).foreach { close =>
          ev.preventDefault()
          UiRuntime.run(close())
        }
      case "Tab" => layers.find(_.isModal).foreach(modal => trap(ev, modal.panel))
      case _     => ()

  private def onFocusMoved(target: dom.EventTarget): Unit =
    dismissOutside(target)
    (layers.headOption, target) match
      case (Some(top), element: dom.Element)
          if top.isModal && !top.panel
            .contains(element) && !isAboveLayers(element) && element.closest("[aria-modal='true']") == null =>
        focusInside(top.panel)
      case _ => ()

  private def dismissOutside(target: dom.EventTarget): Unit = target match
    case node: dom.Node if !isAboveLayers(node) =>
      layers.takeWhile(open => !open.isModal && !open.owns(node)).foreach(open => UiRuntime.run(open.close()))
    case _ => ()

  // ── Page and placement ─────────────────────────────────────────────────────

  /** Stops the page from scrolling, and keeps the width its scrollbar took. */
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

  private val Gap = 6.0

  /** Turns a popup to where the window shows it whole, if there is such a side. Returns what to do when it closes. */
  private def fit(panel: dom.HTMLElement, anchor: dom.Element): () => Unit =
    val (box, around) = (panel.getBoundingClientRect(), anchor.getBoundingClientRect())
    if scroller(panel).map(_.getBoundingClientRect()).exists(cutsOff(_, box)) then float(panel, anchor)
    else
      val width = dom.window.innerWidth
      if box.bottom > dom.window.innerHeight && around.top > dom.window.innerHeight - around.bottom then
        panel.classList.add("mp-popup-above")
      if box.right > width && around.right >= box.width then panel.classList.add("mp-popup-end")
      else if box.left < 0 && around.left + box.width <= width then panel.classList.remove("mp-popup-end")
      // Neither edge fits, e.g. a button in the middle of a phone.
      val now   = panel.getBoundingClientRect()
      val shift = within(now.left, now.width, width) - now.left
      if now.right > width || now.left < 0 then panel.style.setProperty("translate", s"${shift.round}px 0")
      () => ()

  /** Lifts a popup out of a scrolling box, e.g. the body of a dialog, and keeps it at its anchor. */
  private def float(panel: dom.HTMLElement, anchor: dom.Element): () => Unit =
    val style      = panel.style
    val atEnd      = panel.classList.contains("mp-popup-end")
    val (box, win) = (panel.getBoundingClientRect(), dom.window)
    style.width = s"${box.width}px"
    style.animation = "none" // it would shift what is measured below
    panel.classList.add("mp-popup-floating")

    def place(): Unit =
      val around  = anchor.getBoundingClientRect()
      val isAbove = around.bottom + Gap + box.height > win.innerHeight && around.top > win.innerHeight - around.bottom
      val top     = if isAbove then around.top - Gap - box.height else around.bottom + Gap
      val left    = within(if atEnd then around.right - box.width else around.left, box.width, win.innerWidth)
      style.top = "0"
      style.left = "0"
      // Not the corner of the window when an element around it has a transform.
      val origin = panel.getBoundingClientRect()
      style.top = s"${within(top, box.height, win.innerHeight) - origin.top}px"
      style.left = s"${left - origin.left}px"

    place()
    val onMove: js.Function1[dom.Event, Unit] = _ => place()
    dom.document.addEventListener("scroll", onMove, useCapture = true)
    win.addEventListener("resize", onMove)
    () =>
      dom.document.removeEventListener("scroll", onMove, useCapture = true)
      win.removeEventListener("resize", onMove)
  end float

  /** `start` moved so that `size` is inside the window, its beginning at least. */
  private def within(start: Double, size: Double, window: Double): Double = start.min(window - size - Gap).max(Gap)

  private def cutsOff(clip: dom.DOMRect, box: dom.DOMRect): Boolean =
    box.top < clip.top || box.bottom > clip.bottom || box.left < clip.left || box.right > clip.right

  /** The nearest box around the element that cuts off or scrolls its content. */
  private def scroller(element: dom.Node): Option[dom.Element] = element.parentNode match
    case box: dom.Element if box != dom.document.body =>
      if Set("auto", "scroll", "hidden", "clip").contains(dom.window.getComputedStyle(box).overflowY) then Some(box)
      else scroller(box)
    case _ => None
end Overlay
