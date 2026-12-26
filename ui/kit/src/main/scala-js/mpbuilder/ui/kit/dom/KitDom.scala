package mpbuilder.ui.kit.dom

import kyo.*
import org.scalajs.dom
import scala.scalajs.js

/** The few DOM actions the kit components need. The JVM version does nothing. */
object KitDom:

  /** Moves the keyboard focus to the element with this id, if it is on the page. */
  def focus(id: String): Unit < Sync =
    Sync.defer {
      dom.document.getElementById(id) match
        case el: dom.html.Element => el.focus()
        case _                    => ()
    }

  /** Takes the keyboard focus away from the focused element. */
  def blurActive: Unit < Sync =
    Sync.defer {
      dom.document.activeElement match
        case el: dom.html.Element => el.blur()
        case _                    => ()
    }

  /** Protects typed text in the kit's inputs from late renders. */
  def guardInputs(): Unit = InputGuard.installed

  /** Stops the browser from showing its own messages for invalid inputs of `.mp-form` forms. kyo-ui has no `novalidate`,
    * and its property setter cannot reach `noValidate`.
    */
  def silenceNativeValidation(): Unit = nativeValidationSilenced

  private lazy val nativeValidationSilenced: Unit =
    val listener: js.Function1[dom.Event, Unit] = e =>
      e.target match
        case el: dom.Element if el.closest(".mp-form") != null => e.preventDefault()
        case _                                                 => ()
    dom.document.addEventListener("invalid", listener, true)
