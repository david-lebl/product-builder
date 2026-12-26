package mpbuilder.ui.kit.dom

import kyo.*
import mpbuilder.ui.kit.components.SplitRatio
import org.scalajs.dom
import org.scalajs.dom.html
import scala.scalajs.js

/** Lets the user drag the border of a `SplitLayout`, and keeps the chosen widths in `localStorage`.
  *
  * While dragging, only the `flex-basis` of the list changes in the DOM; the new width goes to [[SplitRatio]] when the
  * button is released.
  */
private[dom] object Splits:

  private val StoragePrefix = "mpbuilder.split."

  /** A border that is being moved. */
  private final case class Drag(root: html.Element, list: html.Element, id: String, percent: Option[Double])
  private var drag: Option[Drag] = None

  lazy val installed: Unit =
    restore()
    SplitRatio.persistWith((id, percent) => stored(_.setItem(StoragePrefix + id, percent.toString)))
    val down: js.Function1[dom.PointerEvent, Unit] = e =>
      splitOf(e.target).foreach { found =>
        e.preventDefault()
        drag = Some(found)
        cursor("col-resize", "none")
      }
    val move: js.Function1[dom.PointerEvent, Unit] = e =>
      drag.foreach { d =>
        val rect = d.root.getBoundingClientRect()
        if rect.width > 0 then
          val percent = ((e.clientX - rect.left) / rect.width * 100).max(SplitRatio.MinPct).min(SplitRatio.MaxPct)
          drag = Some(d.copy(percent = Some(percent)))
          d.list.style.setProperty("flex-basis", s"$percent%")
      }
    val up: js.Function1[dom.PointerEvent, Unit] = _ =>
      drag.foreach { d =>
        drag = None
        cursor("", "")
        d.percent.foreach(percent => run(SplitRatio.set(d.id, math.round(percent).toInt)))
      }
    val reset: js.Function1[dom.MouseEvent, Unit] = e => splitOf(e.target).foreach(d => run(SplitRatio.reset(d.id)))
    dom.document.addEventListener("pointerdown", down)
    dom.window.addEventListener("pointermove", move)
    dom.window.addEventListener("pointerup", up)
    dom.window.addEventListener("pointercancel", up)
    dom.document.addEventListener("dblclick", reset)

  private def splitOf(target: dom.EventTarget): Option[Drag] =
    for
      el     <- Option(target).collect { case el: dom.Element => el }
      handle <- Option(el.closest("[data-mp-split-handle]"))
      root   <- Option(handle.closest("[data-mp-split-root]")).collect { case root: html.Element => root }
      list   <- Option(root.querySelector("[data-mp-split-list]")).collect { case list: html.Element => list }
    yield Drag(root, list, handle.getAttribute("data-mp-split-handle"), None)

  private def cursor(value: String, select: String): Unit =
    dom.document.body.style.cursor = value
    dom.document.body.style.asInstanceOf[js.Dynamic].userSelect = select

  private def restore(): Unit =
    stored { store =>
      val saved =
        for
          i     <- 0 until store.length
          key   <- Option(store.key(i)) if key.startsWith(StoragePrefix)
          value <- Option(store.getItem(key)).flatMap(_.toIntOption)
        yield key.stripPrefix(StoragePrefix) -> value
      if saved.nonEmpty then run(SplitRatio.restore(saved.toMap))
    }

  /** `localStorage` may be forbidden. */
  private def stored(use: dom.Storage => Unit): Unit =
    try use(dom.window.localStorage)
    catch case _: Throwable => ()

  private def run(effect: Unit < Sync): Unit =
    import AllowUnsafe.embrace.danger
    Sync.Unsafe.evalOrThrow(effect)
end Splits
