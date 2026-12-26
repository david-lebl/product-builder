package mpbuilder.ui.kit.dom

import kyo.*
import org.scalajs.dom
import scala.scalajs.js

/** The few DOM actions the kit components need. The JVM version does nothing. */
object KitDom:

  /** Moves the keyboard focus to the element with this id; waits a little for it to be rendered. In a group of radio
    * buttons or checkboxes that is the chosen one, or else the first.
    */
  def focus(id: String): Unit < Sync =
    whenRendered(id) { el =>
      val target =
        if el.classList.contains("mp-choices") then
          Seq("input:checked:not(:disabled)", "input:not(:disabled)").map(el.querySelector).find(_ != null)
        else Some(el)
      target.foreach { case t: dom.html.Element => t.focus(); case _ => () }
    }

  /** Scrolls the list around the element with this id so that the element shows; waits a little for it to be rendered. */
  def reveal(id: String): Unit < Sync =
    whenRendered(id) { el =>
      val _ = el.asInstanceOf[js.Dynamic].scrollIntoView(js.Dynamic.literal(block = "nearest"))
    }

  /** Changes of signals reach the page a moment later, so the element may not be there yet. */
  private def whenRendered(id: String)(use: dom.Element => Unit): Unit < Sync =
    Sync.defer {
      def attempt(left: Int): Unit =
        val el = dom.document.getElementById(id)
        if el != null then use(el)
        else if left > 0 then
          val _ = dom.window.requestAnimationFrame(_ => attempt(left - 1))
      attempt(10)
    }

  /** Runs `edit` for a click on a radio button or checkbox and then shows the real state, which `states` gives for every
    * box of the field `id`. The browser has already changed the box; when the edit was refused, nothing is rendered that
    * would change it back.
    */
  def whileChecking(id: String)(edit: => Unit < Async)(states: => Seq[Boolean] < Async): Unit < Async =
    Sync.defer(boxes(id)).map { shown =>
      edit.andThen(states).map { real =>
        Sync.defer {
          // Boxes rendered in the meantime are right already, and these ones are gone.
          if shown.size == real.size then
            shown.zip(real).foreach((box, on) => if box.isConnected && box.checked != on then box.checked = on)
        }
      }
    }

  private def boxes(id: String): Seq[dom.html.Input] =
    dom.document.getElementById(id) match
      case box: dom.html.Input => Seq(box)
      case null                => Nil
      case group               => group.querySelectorAll("input").toSeq.collect { case box: dom.html.Input => box }

  /** Focus, Tab, Escape and arrow keys of dialogs, popovers and menus, see [[Overlays]]. */
  def keepOverlays(): Unit = Overlays.installed

  /** Keys of tabs, table rows and drop zones, see [[Keys]]. */
  def keepKeys(): Unit = Keys.installed

  /** Dragging of the border in a `SplitLayout`, see [[Splits]]. */
  def keepSplits(): Unit = Splits.installed

  /** Whether a dialog covers the page, so that shortcuts of the page must wait. */
  def dialogOpen: Boolean = dom.document.querySelector("[data-mp-overlay=modal]") != null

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
    comboKeysStayInList

  private lazy val boxButtonsKeepFocus: Unit =
    val listener: js.Function1[dom.Event, Unit] = e =>
      e.target match
        case el: dom.Element if el.closest(".mp-input-action") != null => e.preventDefault()
        case _                                                         => ()
    dom.document.addEventListener("mousedown", listener, true)

  /** In the search box of a `ComboBox`, Enter chooses instead of submitting the form, the arrows do not move the caret,
    * and Escape does not close the dialog around it. kyo-ui has no `preventDefault`.
    */
  private lazy val comboKeysStayInList: Unit =
    val keys = Set("Enter", "Escape", "ArrowUp", "ArrowDown", "PageUp", "PageDown")
    val listener: js.Function1[dom.KeyboardEvent, Unit] = e =>
      e.target match
        case el: dom.Element if keys(e.key) && !e.isComposing && el.matches(".mp-combo-input") => e.preventDefault()
        case _                                                                                 => ()
    dom.document.addEventListener("keydown", listener, true)

  /** Escape in a search box and the clear button empty the input right away and report it as typing. The components'
    * handlers alone run after a queue: by then the user may have typed more, and a value that was cleared before it was
    * rendered changes nothing on the page, so the text would stay.
    */
  private lazy val clearsAtOnce: Unit =
    val onKey: js.Function1[dom.KeyboardEvent, Unit] = e =>
      e.target match
        case el: dom.html.Input
            if e.key == "Escape" && !e.isComposing && el.matches(".mp-input-native[role=searchbox]") =>
          if el.value.nonEmpty then e.preventDefault() // the dialog around it closes only on the next Escape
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
