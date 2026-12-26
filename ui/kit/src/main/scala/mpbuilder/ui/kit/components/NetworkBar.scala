package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*

/** Thin indeterminate bar pinned to the top of the viewport while `inFlight > 0`. It fades in only after about 150 ms, so
  * that fast calls never flash it.
  */
object NetworkBar:
  def apply(inFlight: Signal[Int], label: Signal[String]): UI =
    inFlight.map(_ > 0).combineLatest(label).render { case (busy, text) =>
      if busy then
        div
          .cssClass("mp-net-bar")
          .role("progressbar")
          .aria("busy" -> "true", "label" -> text, "valuetext" -> text)(
            div.cssClass("mp-net-bar-fill")
          )
      else UI.empty
    }
