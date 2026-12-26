package mpbuilder.ui.kit.dom

import cats.effect.IO
import org.scalajs.dom

/** The little direct DOM access workflows of the kit need. Views reach elements through Laminar. */
object KitDom:

  /** Moves the keyboard focus to the element with `id`, scrolling it into view; nothing when it is not on the page. */
  def focus(id: String): IO[Unit] = IO(focusNow(id))

  private[kit] def focusNow(id: String): Unit =
    dom.document.getElementById(id) match
      case el: dom.HTMLElement => el.focus()
      case _                   => ()
