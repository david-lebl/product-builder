package mpbuilder.ui.kit.components

import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

/** Keyboard and focus events for component specs. */
object Keys:

  /** Presses a key on `element`; whether the page prevented the browser's own reaction. */
  def press(element: dom.Element, pressed: String, shift: Boolean = false): UIO[Boolean] =
    ZIO.succeed {
      !element.dispatchEvent(
        new dom.KeyboardEvent(
          "keydown",
          new dom.KeyboardEventInit { key = pressed; shiftKey = shift; bubbles = true; cancelable = true }
        )
      )
    } <* Dom.idle

  /** Presses a key on whatever has the focus. */
  def press(pressed: String): UIO[Boolean] = ZIO.suspendSucceed(press(dom.document.activeElement, pressed))

  def focused: UIO[dom.Element] = ZIO.succeed(dom.document.activeElement)

  def focus(element: dom.HTMLElement): UIO[Unit] = ZIO.succeed(element.focus()) *> Dom.idle
