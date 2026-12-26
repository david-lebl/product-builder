package mpbuilder.ui.kit.dom

import org.scalajs.dom
import org.scalajs.dom.html
import scala.scalajs.js

/** Keys of components that kyo-ui's handlers cannot serve, because the page would scroll too:
  *
  *   - in a `role="tablist"`, the arrow keys, Home and End open another tab;
  *   - Enter and Space click a focused element marked with `data-mp-activate`, e.g. a table row, which is no button.
  */
private[dom] object Keys:

  lazy val installed: Unit =
    val onKey: js.Function1[dom.KeyboardEvent, Unit] = e =>
      if !e.defaultPrevented && !e.isComposing && !e.altKey && !e.ctrlKey && !e.metaKey then pressed(e)
    dom.document.addEventListener("keydown", onKey)

  private def pressed(e: dom.KeyboardEvent): Unit = e.target match
    case tab: html.Element if tab.getAttribute("role") == "tab"    => moveFrom(tab, e)
    case el: html.Element if el.matches("[data-mp-activate=true]") =>
      if e.key == "Enter" || e.key == " " then
        e.preventDefault()
        if !e.repeat then
          el.click()
          keepFocus(el)
    case _ => ()

  private def moveFrom(tab: html.Element, e: dom.KeyboardEvent): Unit =
    val list = tab.closest("[role=tablist]")
    val tabs = if list == null then Nil else list.querySelectorAll("[role=tab]").toList
    val next = e.key match
      case "ArrowRight" => Some(tabs.indexOf(tab) + 1)
      case "ArrowLeft"  => Some(tabs.indexOf(tab) - 1)
      case "Home"       => Some(0)
      case "End"        => Some(tabs.size - 1)
      case _            => None
    for index <- next if tabs.nonEmpty do
      e.preventDefault()
      tabs(Math.floorMod(index, tabs.size)) match
        case other: html.Element =>
          other.focus()
          other.click()
          keepFocus(other)
        case _ => ()

  /** The click renders the element again, which takes the focus away from it. */
  private def keepFocus(el: html.Element): Unit =
    val id                 = el.id
    val path               = el.getAttribute("data-kyo-path")
    def again: dom.Element =
      if id.nonEmpty then dom.document.getElementById(id)
      else if path != null then dom.document.querySelector(s"[data-kyo-path=\"$path\"]")
      else null
    def attempt(left: Int): Unit =
      if dom.document.activeElement == dom.document.body then
        again match
          case found: html.Element => found.focus()
          case _                   => ()
      if left > 0 then
        val _ = dom.window.requestAnimationFrame(_ => attempt(left - 1))
    attempt(20)
end Keys
