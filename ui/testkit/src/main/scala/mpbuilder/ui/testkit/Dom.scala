package mpbuilder.ui.testkit

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Node, Signal, div, render}
import mpbuilder.ui.kit.reactive.{UiRuntime, UiScope}
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}

/** Laminar views under test, rendered into the jsdom document of the Scala.js test environment.
  *
  * {{{
  * val page = autoClose(Dom.mount(StorefrontApp.render(state)))
  * for
  *   _ <- page.click("button.mp-cart-btn")
  *   _ <- state.settled
  * yield assert(page.html.contains("mp-drawer"))
  * }}}
  */
object Dom:

  /** A mounted view: its container element and helpers to read and drive it. */
  final class Page private[Dom] (val container: dom.HTMLElement, unmount: () => Unit) extends AutoCloseable:
    private var closed = false

    /** Unmounts the Laminar root and removes the container from the document (idempotent). */
    def close(): Unit =
      if !closed then
        closed = true
        unmount()

    /** The rendered markup, with the current values of form fields written into it (`value` / `checked` /
      * `selected` attributes, `<textarea>` text), so assertions see what the user sees.
      */
    def html: String = Dom.html(container)

    /** The text content of the page. */
    def text: String = container.textContent

    def all(selector: String): List[dom.HTMLElement] =
      container.querySelectorAll(selector).toList.map(_.asInstanceOf[dom.HTMLElement])

    def find(selector: String): Option[dom.HTMLElement] = all(selector).headOption

    def get(selector: String): dom.HTMLElement =
      find(selector).getOrElse(throw new AssertionError(s"no element matches $selector in:\n$html"))

    /** Clicks the first element matching `selector`, then waits until the program its handler started is done. */
    def click(selector: String)(using ExecutionContext): Future[Unit] =
      get(selector).click()
      idle

    /** Clicks the element whose text contains `label`, among those matching `selector`. */
    def clickText(selector: String, label: String)(using ExecutionContext): Future[Unit] =
      all(selector)
        .find(_.textContent.contains(label))
        .getOrElse(throw new AssertionError(s"no $selector with text '$label' in:\n$html"))
        .click()
      idle

    /** Types `value` into the field matching `selector` (an `input` event, then `change`). */
    def fill(selector: String, value: String)(using ExecutionContext): Future[Unit] =
      val el = get(selector)
      el.asInstanceOf[scalajs.js.Dynamic].value = value
      val _ = el.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))
      val _ = el.dispatchEvent(new dom.Event("change", new dom.EventInit { bubbles = true }))
      idle

  /** jsdom navigates an `<iframe>` to its `src` (there is no server behind the test page, so the failed connection
    * would crash the run): frames keep their URL in `data-test-src` instead, where assertions still find it.
    */
  private lazy val offlineFrames: Unit =
    val proto    = scalajs.js.Dynamic.global.HTMLIFrameElement.prototype
    val original = proto.setAttribute
    proto.setAttribute = scalajs.js.ThisFunction.fromFunction3 {
      (self: scalajs.js.Dynamic, name: String, value: String) =>
        val target = if name == "src" then "data-test-src" else name
        original.call(self, target, value)
    }

  /** Mounts `node` into a fresh container attached to the document. When a [[UiScope]] is provided (explicitly or as a
    * `given`), the returned [[Page]] is closed automatically when that scope closes; otherwise the caller closes it.
    */
  def mount(node: Node)(using scope: UiScope = null): Page =
    offlineFrames
    val container = dom.document.createElement("div").asInstanceOf[dom.HTMLElement]
    val _         = dom.document.body.appendChild(container)
    val root      = render(container, div(node))
    val page      = new Page(
      container,
      () =>
        val _ = root.unmount()
        if container.parentNode != null then
          val _ = container.parentNode.removeChild(container)
    )
    if scope != null then scope.onClose(page.close())
    page

  /** The markup of `node`, rendered once (mounted, read, unmounted). */
  def renderHtml(node: Node): String =
    val page = mount(node)(using null)
    try page.html
    finally page.close()

  /** The current value of any signal (a derived one too), read through a short-lived observer. */
  def now[A](signal: Signal[A]): A =
    val owner = new ManualOwner
    try signal.observe(owner).now()
    finally owner.killSubscriptions()

  /** Alias of [[now]]. */
  def current[A](signal: Signal[A]): A = now(signal)

  /** Waits until no event-handler program is running any more. */
  def idle(using ExecutionContext): Future[Unit] =
    UiRuntime.nextTick().flatMap(_ => if UiRuntime.idle then Future.unit else UiRuntime.delay(1).flatMap(_ => idle))

  private def html(container: dom.HTMLElement): String =
    val copy     = container.cloneNode(deep = true).asInstanceOf[dom.HTMLElement]
    val original = container.querySelectorAll("input, textarea, select, option").toList
    val cloned   = copy.querySelectorAll("input, textarea, select, option").toList
    original.zip(cloned).foreach { (o, c) =>
      o match
        case t: dom.HTMLTextAreaElement => c.textContent = t.value
        case i: dom.HTMLInputElement    =>
          c.setAttribute("value", i.value)
          if i.checked then c.setAttribute("checked", "") else c.removeAttribute("checked")
        case op: dom.HTMLOptionElement =>
          if op.selected then c.setAttribute("selected", "") else c.removeAttribute("selected")
        case _ => ()
    }
    copy.innerHTML

  extension (list: dom.NodeList[dom.Element])
    private def toList: List[dom.Element] =
      (0 until list.length).map(list(_)).toList
