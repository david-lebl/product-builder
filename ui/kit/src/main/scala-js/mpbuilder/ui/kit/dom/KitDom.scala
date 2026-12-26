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

  /** Protects typed text in the kit's inputs from late renders, and keeps the focus in the input while one of the small
    * buttons in its box is clicked. Otherwise a click on "show password" would count as leaving the field.
    */
  def guardInputs(): Unit =
    InputGuard.installed
    boxButtonsKeepFocus
    clearsAtOnce

  private lazy val boxButtonsKeepFocus: Unit =
    val listener: js.Function1[dom.Event, Unit] = e =>
      e.target match
        case el: dom.Element if el.closest(".mp-input-action") != null => e.preventDefault()
        case _                                                         => ()
    dom.document.addEventListener("mousedown", listener, true)

  /** Escape in a search box and the clear button empty the input right away and report it as typing. The components'
    * handlers alone run after a queue: by then the user may have typed more, and a value that was cleared before it was
    * rendered changes nothing on the page, so the text would stay.
    */
  private lazy val clearsAtOnce: Unit =
    val onKey: js.Function1[dom.KeyboardEvent, Unit] = e =>
      e.target match
        case el: dom.html.Input
            if e.key == "Escape" && !e.isComposing && el.matches(".mp-input-native[role=searchbox]") =>
          clear(el)
        case _ => ()
    val onClick: js.Function1[dom.Event, Unit] = e =>
      e.target match
        case el: dom.Element if el.closest(".mp-input-clear") != null =>
          el.closest(".mp-input-box").querySelector("input.mp-input-native") match
            case input: dom.html.Input =>
              clear(input)
              input.focus() // the button may be gone before its own handler runs
            case _ => ()
        case _ => ()
    dom.document.addEventListener("keydown", onKey, true)
    dom.document.addEventListener("click", onClick, true)

  private def clear(el: dom.html.Input): Unit =
    if el.value.nonEmpty && !el.readOnly && !el.disabled then
      InputGuard.typeInto(el, "")
      val _ = el.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))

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
