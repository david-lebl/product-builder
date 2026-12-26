package mpbuilder.ui.kit.dom

import org.scalajs.dom
import zio.*

/** The little direct DOM access workflows of the kit need. Views reach elements through Laminar. */
object KitDom:

  /** Moves the keyboard focus to the element with `id`, scrolling it into view; nothing when it is not on the page. */
  def focus(id: String): UIO[Unit] = ZIO.succeed(focusNow(id))

  private val Groups = Set("group", "radiogroup")

  private[kit] def focusNow(id: String): Unit =
    dom.document.getElementById(id) match
      case el: dom.HTMLElement if Groups(el.getAttribute("role")) =>
        // Of a group, the chosen input or else the first one takes the focus.
        val inputs = el.querySelectorAll("input:enabled").toList.collect { case in: dom.HTMLInputElement => in }
        inputs.find(_.checked).orElse(inputs.headOption).foreach(_.focus())
      case el: dom.HTMLElement => el.focus()
      case _                   => ()
