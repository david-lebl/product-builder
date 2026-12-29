package mpbuilder.ui.kit.dom

import scala.scalajs.js

import org.scalajs.dom
import zio.*

/** Writes to the user's clipboard. Run it inside the event of a click: browsers refuse it at other times. */
object Clipboard:

  /** The browser did not allow it, or has no way to do it. */
  case object Refused
  type Refused = Refused.type

  /** Without `navigator.clipboard` (a page without HTTPS, an old browser), or when that refuses, e.g. inside a frame, it
    * tries `execCommand`.
    */
  def write(text: String): IO[Refused, Unit] = modern(text).orElse(legacy(text)).orElseFail(Refused)

  private def modern(text: String): Task[Unit] =
    ZIO
      .attempt(dom.window.navigator.asInstanceOf[js.Dynamic].clipboard.writeText(text).asInstanceOf[js.Promise[Any]])
      .flatMap(written => ZIO.fromPromiseJS(written))
      .unit

  /** Copies the selection of a text area nobody sees. */
  private def legacy(text: String): Task[Unit] =
    ZIO.attempt {
      val focused = dom.document.activeElement
      val area    = dom.document.createElement("textarea").asInstanceOf[dom.HTMLTextAreaElement]
      area.value = text
      area.readOnly = true
      area.setAttribute("aria-hidden", "true")
      // An open dialog would take the focus back, and a popover would close (see `Overlay.aboveLayers`).
      area.setAttribute("data-above-layers", "true")
      area.style.cssText = "position:fixed;top:0;left:0;opacity:0"
      dom.document.body.appendChild(area)
      val isCopied =
        try
          area.focus()
          area.select()
          dom.document.execCommand("copy")
        finally
          val _ = dom.document.body.removeChild(area)
          focused match
            case element: dom.HTMLElement => element.focus()
            case _                        => ()
      if !isCopied then throw new IllegalStateException("The browser refused to copy")
    }
end Clipboard
