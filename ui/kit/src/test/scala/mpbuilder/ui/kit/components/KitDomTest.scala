package mpbuilder.ui.kit.components

import scala.scalajs.js

import zio.*
import com.raquo.laminar.api.L
import mpbuilder.ui.kit.dsl.UI
import mpbuilder.ui.kit.i18n.{AppI18n, Locale}
import org.scalajs.dom

/** Real DOM events for component tests. */
object KitDomTest:

  given i18n: AppI18n[Locale] = AppI18n.unsafeMake(
    Map(Locale("en") -> "taken = { $who } is taken", Locale("cs") -> "taken = { $who } je obsazeno"),
    Locale("en"),
    identity[Locale]
  )

  /** `HtmlSnapshot.mounted` for tests that wait: the view stays until the test ends. */
  def mount(ui: UI): URIO[Scope, dom.Element] =
    ZIO
      .acquireRelease(ZIO.succeed {
        val container = dom.document.createElement("div")
        val _         = dom.document.body.appendChild(container)
        (container, L.render(container, L.div(ui)))
      }) { (container, root) =>
        ZIO.succeed {
          root.unmount()
          val _ = dom.document.body.removeChild(container)
        }
      }
      .map(_._1)

  /** The language for the time of `check`. */
  def inCzech[A](check: => A): A =
    i18n.language.unsafeSet(Locale("cs"))
    try check
    finally i18n.language.unsafeSet(Locale("en"))

  def focusedId: String = Option(dom.document.activeElement).fold("")(_.id)

  private def init(from: dom.EventInit): dom.EventInit =
    from.bubbles = true
    from.cancelable = true
    from

  extension (root: dom.Element)
    /** Waits until a change of the page makes `isSo` true. */
    def until(isSo: dom.Element => Boolean): UIO[Unit] = ZIO.async { done =>
      if isSo(root) then done(ZIO.unit)
      else
        val watch = new dom.MutationObserver((_, self) =>
          if isSo(root) then
            self.disconnect()
            done(ZIO.unit)
        )
        watch.observe(
          root,
          js.Dynamic
            .literal(childList = true, characterData = true, attributes = true, subtree = true)
            .asInstanceOf[dom.MutationObserverInit]
        )
    }

    def el[E <: dom.Element](selector: String): E     = root.querySelector(selector).asInstanceOf[E]
    def input(selector: String): dom.HTMLInputElement = el(selector)
    def has(selector: String): Boolean                = root.querySelector(selector) != null
    def textOf(selector: String): String = if has(selector) then el[dom.Element](selector).textContent else ""

    /** Types `text` into the field in place of its value. */
    def enter(selector: String, text: String): Unit =
      el[dom.Element](selector) match
        case in: dom.HTMLInputElement      => in.value = text
        case area: dom.HTMLTextAreaElement => area.value = text
        case _                             => ()
      fire(selector, new dom.Event("input", init(new dom.EventInit {})))

    def leave(selector: String): Unit = fire(selector, new dom.Event("blur"))
    def click(selector: String): Unit = el[dom.HTMLElement](selector).click()

    /** Presses `key`; false when a handler prevented what the browser does with it. */
    def press(selector: String, key: String): Boolean =
      val options = new dom.KeyboardEventInit {}
      options.key = key
      init(options)
      el[dom.Element](selector).dispatchEvent(new dom.KeyboardEvent("keydown", options))

    private def fire(selector: String, event: dom.Event): Unit =
      val _ = el[dom.Element](selector).dispatchEvent(event)
