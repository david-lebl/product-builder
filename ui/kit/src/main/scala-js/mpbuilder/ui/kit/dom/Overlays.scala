package mpbuilder.ui.kit.dom

import org.scalajs.dom
import org.scalajs.dom.html
import scala.scalajs.js

/** Keyboard and focus behaviour of everything that opens above the page. kyo-ui has a `focusTrap`, but not in the
  * browser backend, and no `preventDefault`, so this works on the DOM, with these marks of the components:
  *
  *   - `data-mp-overlay` on the panel, which also needs a unique `id`: `modal` (keeps the focus inside), `menu` (arrow
  *     keys) or `popover`;
  *   - `data-mp-dismiss` on what closes it when clicked, in the panel or next to it.
  *
  * An overlay counts as open while its element is in the page, so a component only renders it or not.
  */
private[dom] object Overlays:

  lazy val installed: Unit =
    val observer = new dom.MutationObserver((_, _) => update())
    observer.observe(dom.document.body, new dom.MutationObserverInit { childList = true; subtree = true })
    val onKey: js.Function1[dom.KeyboardEvent, Unit] = keyPressed(_)
    // Not in the capture phase: inputs that use a key themselves mark the event first.
    dom.document.addEventListener("keydown", onKey)
    val onDown: js.Function1[dom.Event, Unit] = e => pressedOn = e.target
    dom.window.addEventListener("mousedown", onDown, true)
    val onClick: js.Function1[dom.Event, Unit] = clicked(_)
    dom.window.addEventListener("click", onClick, true)
    update()

  /** An element that had the focus, to be found again after a render replaced it. */
  private final class Spot(el: html.Element):
    val overlay: Option[String]    = Option(el.closest("[data-mp-overlay]")).map(_.id)
    private val path               = Option(el.getAttribute("data-kyo-path"))
    def find: Option[html.Element] =
      if el.isConnected then Some(el)
      else
        val byId   = Option.when(el.id.nonEmpty)(dom.document.getElementById(el.id))
        val byPath = path.map(p => dom.document.querySelector(s"[data-kyo-path=\"$p\"]"))
        (byId ++ byPath).collectFirst { case found: html.Element if found.tagName == el.tagName => found }

  /** The open overlays with what had the focus before; the newest first. */
  private var open: List[(String, Option[Spot])] = Nil

  /** The same of closed ones: a menu item may open a dialog, which then belongs to the menu's button. */
  private var closed: Map[String, Option[Spot]] = Map.empty

  /** The last clicked control. Safari does not focus buttons on a click. */
  private var lastUsed: Option[Spot] = None

  private var pressedOn: dom.EventTarget = null

  private val controls = "a[href],button,input,select,textarea,[tabindex]"

  private def element(id: String): Option[html.Element] =
    dom.document.getElementById(id) match
      case el: html.Element => Some(el)
      case _                => None

  private def kind(el: dom.Element): String = el.getAttribute("data-mp-overlay")

  private def focused: Option[html.Element] =
    dom.document.activeElement match
      case el: html.Element if el != dom.document.body => Some(el)
      case _                                           => None

  private def focus(el: html.Element): Unit =
    val _ = el.asInstanceOf[js.Dynamic].focus(js.Dynamic.literal(preventScroll = true))

  // ── Opening and closing ────────────────────────────────────────────────────

  private def update(): Unit =
    val now          = dom.document.querySelectorAll("[data-mp-overlay]").toList
    val ids          = now.map(_.id)
    val (kept, gone) = open.partition((id, _) => ids.contains(id))
    val fresh        = now.filterNot(el => kept.exists(_._1 == el.id))
    closed = closed ++ gone
    open = fresh.reverse.map(el => el.id -> opener(el)) ++ kept
    if fresh.nonEmpty then fresh.foreach { case el: html.Element => enter(el); case _ => () }
    else if focused.isEmpty then if gone.nonEmpty then giveBack(gone.last._2, 10) else stayInside()

  private def opener(overlay: dom.Element): Option[Spot] =
    focused.filterNot(overlay.contains).map(Spot(_)).orElse(lastUsed)

  /** Where the focus goes when what `spot` opened closes. A control of an overlay that is closed too stands for the one
    * that opened that overlay.
    */
  private def target(spot: Option[Spot], depth: Int = 5): Option[html.Element] =
    spot.flatMap(s => s.find.orElse(s.overlay.flatMap(closed.get).filter(_ => depth > 0).flatMap(target(_, depth - 1))))

  private def enter(overlay: html.Element): Unit =
    if !focused.exists(overlay.contains) then
      kind(overlay) match
        case "modal" => focus(overlay)
        case "menu"  => items(overlay).headOption.foreach(focus)
        case _       => ()

  /** The button that opened the overlay may be rendered again a moment later. */
  private def giveBack(spot: Option[Spot], attempts: Int): Unit =
    if focused.isEmpty then
      target(spot) match
        case Some(el)             => focus(el)
        case None if attempts > 0 =>
          val _ = dom.window.requestAnimationFrame(_ => giveBack(spot, attempts - 1))
        case None => stayInside()

  /** When a render removed the focused element of a dialog, the focus stays in the dialog. */
  private def stayInside(): Unit =
    open.headOption.flatMap((id, _) => element(id)).filter(kind(_) == "modal").foreach(focus)

  private def dismiss(overlay: dom.Element): Unit =
    val inside = overlay.querySelector("[data-mp-dismiss]")
    val target =
      if inside != null then inside else overlay.parentNode.asInstanceOf[dom.Element].querySelector("[data-mp-dismiss]")
    target match
      case button: html.Element => button.click()
      case _                    => ()

  // ── Mouse ──────────────────────────────────────────────────────────────────

  private def clicked(e: dom.Event): Unit = e.target match
    // Selecting text from the dialog to outside ends as a click on the backdrop.
    case el: dom.Element if el.classList.contains("mp-overlay") && e.isTrusted && pressedOn != el =>
      e.stopImmediatePropagation()
    case el: dom.Element =>
      el.closest(controls) match
        case control: html.Element => lastUsed = Some(Spot(control))
        case _                     => ()
    case _ => ()

  // ── Keys ───────────────────────────────────────────────────────────────────

  private def keyPressed(e: dom.KeyboardEvent): Unit =
    if !e.defaultPrevented && !e.isComposing then
      val top = open.headOption.flatMap((id, _) => element(id))
      (e.key, top) match
        case ("Escape", Some(overlay)) =>
          e.preventDefault()
          if !e.repeat then dismiss(overlay)
        case ("Tab", Some(menu)) if kind(menu) == "menu" =>
          e.preventDefault()
          dismiss(menu)
        case ("Tab", _) =>
          open.flatMap((id, _) => element(id)).find(kind(_) == "modal").foreach(keepTabInside(_, e))
        case (key, Some(menu)) if kind(menu) == "menu" => moveIn(menu, key, e)
        case ("ArrowDown" | "ArrowUp", _)              =>
          e.target match
            case el: html.Element if el.matches("[aria-haspopup=menu]") =>
              e.preventDefault()
              el.click()
            case _ => ()
        case _ => ()

  private def items(menu: dom.Element): Seq[html.Element] =
    menu.querySelectorAll("[role=menuitem]:not(:disabled)").toSeq.collect { case el: html.Element => el }

  private def moveIn(menu: dom.Element, key: String, e: dom.KeyboardEvent): Unit =
    val all   = items(menu)
    val index = focused.fold(-1)(all.indexOf(_))
    val next  = key match
      case "ArrowDown" => Some(index + 1)
      case "ArrowUp"   => Some(if index < 0 then all.size - 1 else index - 1)
      case "Home"      => Some(0)
      case "End"       => Some(all.size - 1)
      case _           => None
    for i <- next if all.nonEmpty do
      e.preventDefault()
      all(Math.floorMod(i, all.size)).focus()

  /** The browser moves the focus; this only turns it around at the ends. */
  private def keepTabInside(modal: html.Element, e: dom.KeyboardEvent): Unit =
    val stops = modal.querySelectorAll(controls).toSeq.collect {
      case el: html.Element if el.tabIndex >= 0 && !el.matches(":disabled") && el.getClientRects().length > 0 => el
    }
    // Of a radio group only one button is a stop.
    def group(el: dom.Element) = el match
      case radio: html.Input if radio.`type` == "radio" && radio.name.nonEmpty => Some(radio.name)
      case _                                                                   => None
    def same(a: dom.Element, b: dom.Element) = a == b || group(a).exists(group(b).contains)
    def stopOf(el: html.Element)             = stops.find(s => same(s, el) && s.matches(":checked")).getOrElse(el)
    for
      first <- stops.headOption
      last  <- stops.lastOption
    do
      val at     = focused.filter(modal.contains)
      val target =
        if e.shiftKey then Option.when(at.forall(el => el == modal || same(el, first)))(last)
        else Option.when(at.forall(el => el == modal || same(el, last)))(first)
      target.foreach { el =>
        e.preventDefault()
        stopOf(el).focus()
      }
end Overlays
