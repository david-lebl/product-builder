package mpbuilder.ui.kit.components

import org.scalajs.dom

import scala.scalajs.js

/** Keeps the keyboard focus (and the caret) in a text field whose view re-renders while the user types.
  *
  * Views render whole regions from signals (`child <-- state.map(view)`), so a keystroke that updates the state
  * replaces the focused `<input>` / `<textarea>` with a fresh element. Before any handler of an `input` event runs,
  * this records where the focused field sits in the document (its path of child indices) and its selection; when a
  * DOM mutation then detaches that field, the element now at the same path — if it is a field of the same kind — is
  * focused again with the same selection. Installed once per page by the boot code.
  */
object FocusKeeper:

  private final case class Mark(field: dom.HTMLElement, path: List[Int], start: Int, end: Int)

  private var mark: Option[Mark] = None
  private var installed          = false

  def install(): Unit =
    if !installed then
      installed = true
      val remember: js.Function1[dom.Event, Unit] = ev => record(ev.target)
      dom.document.addEventListener("focusin", remember, useCapture = true)
      dom.document.addEventListener("input", remember, useCapture = true)
      dom.document.addEventListener("keyup", remember, useCapture = true)
      dom.document.addEventListener("click", remember, useCapture = true)
      val observer = new dom.MutationObserver((_, _) => restore())
      observer.observe(
        dom.document.body,
        js.Dynamic.literal(childList = true, subtree = true).asInstanceOf[dom.MutationObserverInit]
      )

  private def isField(el: dom.Element): Boolean =
    el.tagName == "TEXTAREA" || (el.tagName == "INPUT" && !Set(
      "checkbox",
      "radio",
      "button",
      "submit",
      "file",
      "range"
    )(
      el.asInstanceOf[dom.HTMLInputElement].`type`
    ))

  private def record(target: dom.EventTarget): Unit =
    target match
      case el: dom.HTMLElement if isField(el) =>
        val (start, end) = selection(el)
        mark = Some(Mark(el, pathOf(el), start, end))
      case _ => ()

  private def restore(): Unit =
    mark.foreach { m =>
      if !m.field.isConnected then
        elementAt(m.path).collect {
          case el: dom.HTMLElement if el.tagName == m.field.tagName && isField(el) => el
        } match
          case Some(next) =>
            next.focus()
            setSelection(next, m.start, m.end)
            mark = Some(m.copy(field = next))
          case None => mark = None
    }

  private def pathOf(el: dom.Node): List[Int] =
    var path = List.empty[Int]
    var node = el
    while node.parentNode != null && node != dom.document.body do
      val parent = node.parentNode
      path = parent.childNodes.indexOf(node) :: path
      node = parent
    path

  private def elementAt(path: List[Int]): Option[dom.Node] =
    path.foldLeft(Option[dom.Node](dom.document.body))((node, i) =>
      node.filter(n => i < n.childNodes.length).map(n => n.childNodes(i))
    )

  private def selection(el: dom.HTMLElement): (Int, Int) =
    val d = el.asInstanceOf[js.Dynamic]
    try (d.selectionStart.asInstanceOf[Int], d.selectionEnd.asInstanceOf[Int])
    catch case _: Throwable => (0, 0)

  private def setSelection(el: dom.HTMLElement, start: Int, end: Int): Unit =
    try { val _ = el.asInstanceOf[js.Dynamic].setSelectionRange(start, end) }
    catch case _: Throwable => ()
