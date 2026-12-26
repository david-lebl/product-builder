package mpbuilder.admin

import org.scalajs.dom

/** Real DOM events for the backoffice tests. */
object AdminDomTest:

  private def bubbling: dom.EventInit = new dom.EventInit { bubbles = true }

  extension (root: dom.Element)
    def field(id: String): dom.HTMLInputElement = root.querySelector(s"[id='$id']").asInstanceOf[dom.HTMLInputElement]
    def has(selector: String): Boolean          = root.querySelector(selector) != null

    /** Types `text` into the input or text area in place of its value. */
    def enter(id: String, text: String): Unit =
      field(id).value = text
      val _ = field(id).dispatchEvent(new dom.Event("input", bubbling))

    def clickButton(text: String): Unit =
      root.querySelectorAll("button").find(_.textContent.trim == text) match
        case Some(button) => button.asInstanceOf[dom.HTMLElement].click()
        case None         => throw new AssertionError(s"no button “$text”")
