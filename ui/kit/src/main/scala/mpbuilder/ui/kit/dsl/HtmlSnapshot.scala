package mpbuilder.ui.kit.dsl

import com.raquo.laminar.api.L.{*, given}
import kyo.{<, Frame, Sync}
import org.scalajs.dom

/** The HTML a piece of view renders right now: mounts it into the document, reads the markup and unmounts it again.
  * Signals emit their current value on mount, so every reactive region shows the current state, and the live state
  * of form controls (DOM properties: `value`, `checked`, `selected`) is written into the markup like server-rendered
  * HTML would carry it. For tests; never used by the apps.
  */
object HtmlSnapshot:

  def apply(ui: UI): String =
    mounted(ui) { container =>
      reflectControls(container)
      container.innerHTML
    }

  def html(ui: => UI)(using Frame): String < Sync = Sync.defer(apply(ui))

  /** Mounts `ui` into the document for the duration of `f` (e.g. to dispatch real DOM events), then unmounts it. */
  def mounted[A](ui: UI)(f: dom.Element => A): A =
    val container = dom.document.createElement("div")
    dom.document.body.appendChild(container)
    val root = render(container, div(ui))
    try f(container)
    finally
      root.unmount()
      dom.document.body.removeChild(container)
      ()

  private def reflectControls(root: dom.Element): Unit =
    val controls = root.querySelectorAll("input, textarea, option")
    (0 until controls.length).foreach { i =>
      controls(i) match
        case in: dom.HTMLInputElement if in.`type` == "checkbox" || in.`type` == "radio" =>
          if in.checked then in.setAttribute("checked", "") else in.removeAttribute("checked")
        case in: dom.HTMLInputElement      => in.setAttribute("value", in.value)
        case area: dom.HTMLTextAreaElement => area.textContent = area.value
        case opt: dom.HTMLOptionElement    =>
          if opt.selected then opt.setAttribute("selected", "") else opt.removeAttribute("selected")
        case _ => ()
    }
