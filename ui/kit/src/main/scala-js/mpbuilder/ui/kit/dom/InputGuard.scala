package mpbuilder.ui.kit.dom

import org.scalajs.dom
import scala.scalajs.js

/** Keeps a late render from undoing what the user has typed since.
  *
  * kyo-ui writes the field's value back into the focused input on every render. A render of "ab" that arrives after the
  * user typed "abc" would remove the "c" and move the caret. Browsers show this under load, and Firefox also for merely
  * fast typing. So from focus to blur the guard remembers the typed values that were not rendered yet, and
  * ignores writes of older ones. Every other write (a clear button, a formatted value) goes through.
  *
  * kyo-ui updates the attributes before it writes the value, so the history of the attribute that holds the value
  * (`value`, or `data-rendered` of a `<textarea>`) tells what was rendered.
  */
private[dom] object InputGuard:

  /** Inputs that have a guard now. */
  private val guarded = js.Dynamic.newInstance(js.Dynamic.global.WeakSet)()

  /** `beforeinput` covers windows that get no focus events: background windows and automated browsers. */
  lazy val installed: Unit =
    val guard: js.Function1[dom.Event, Unit] = e =>
      e.target match
        case el: dom.Element
            if el.classList.contains("mp-input-native") && el.tagName != "SELECT" &&
              !guarded.has(el).asInstanceOf[Boolean] =>
          guarded.add(el)
          val _ = new Guard(el)
        case _ => ()
    Seq("focusin", "beforeinput").foreach(dom.document.addEventListener(_, guard, true))

  /** Sets the value as if the user typed it: the guard does not take it for a late render. */
  def typeInto(el: dom.html.Input, value: String): Unit =
    val setter = js.Object
      .getOwnPropertyDescriptor(
        dom.window.asInstanceOf[js.Dynamic].HTMLInputElement.prototype.asInstanceOf[js.Object],
        "value"
      )
      .set
    val _ = setter.asInstanceOf[js.Dynamic].call(el, value)

  private final class Guard(el: dom.Element):

    /** Typed values that were not rendered yet, oldest first. */
    private var typed = Vector.empty[String]

    private val holder   = if el.tagName == "TEXTAREA" then "data-rendered" else "value"
    private val native   = js.Object.getOwnPropertyDescriptor(prototype, "value")
    private var rendered = attribute // the last rendered value
    private val attrs    = new dom.MutationObserver((records, _) => see(between(records.toSeq) :+ attribute))
    private val onInput  = { (_: dom.Event) => typed :+= current }: js.Function1[dom.Event, Unit]
    private val instance = el.asInstanceOf[js.Dynamic]

    private def attribute: String    = Option(el.getAttribute(holder)).getOrElse("")
    private def prototype: js.Object =
      val window = dom.window.asInstanceOf[js.Dynamic]
      (if el.tagName == "TEXTAREA" then window.HTMLTextAreaElement else window.HTMLInputElement).prototype
        .asInstanceOf[js.Object]
    private def current: String =
      native.get.asInstanceOf[js.Dynamic].call(el).asInstanceOf[String]
    private def write(value: String): Unit =
      val _ = native.set.asInstanceOf[js.Dynamic].call(el, value)

    /** The values rendered between the first and the last of these changes: each record has the value BEFORE its change. */
    private def between(records: Seq[dom.MutationRecord]): Seq[String] =
      records.drop(1).map(r => Option(r.oldValue).getOrElse(""))

    /** Accounts for rendered values. */
    private def see(values: Seq[String]): Unit =
      values.foreach { value =>
        typed = typed.drop(typed.indexOf(value) + 1)
        rendered = value
      }

    private def isLate(value: String): Boolean =
      see(between(attrs.takeRecords().toSeq))
      val late = typed.nonEmpty && typed.last != value && (value == rendered || typed.contains(value))
      see(Seq(value))
      late

    /** kyo-ui's `inputFilter` and `inputMask` write from inside an input event: that is typing, not a render. */
    private def isTyping: Boolean =
      val event = dom.window.asInstanceOf[js.Dynamic].event
      !js.isUndefined(event) && event != null &&
      Set("beforeinput", "compositionend").contains(event.`type`.asInstanceOf[String])

    private def assign(value: String): Unit =
      if isTyping then write(value)
      else if !isLate(value) then
        typed = Vector.empty
        write(value)

    private val onBlur: js.Function1[dom.Event, Unit] = _ =>
      attrs.disconnect()
      guarded.delete(el)
      el.removeEventListener("input", onInput, true)
      val _ = js.special.delete(instance, "value")

    attrs.observe(
      el,
      new dom.MutationObserverInit {
        attributes = true
        attributeFilter = js.Array(holder)
        attributeOldValue = true
      }
    )
    el.addEventListener("input", onInput, true)
    el.addEventListener("blur", onBlur, new dom.EventListenerOptions { once = true })
    js.Object.defineProperty(
      el.asInstanceOf[js.Object],
      "value",
      new js.PropertyDescriptor {
        configurable = true
        get = { () => current }: js.Function0[js.Any]
        set = { (v: Any) => assign(v.toString) }: js.Function1[Any, Any]
      }
    )
