package mpbuilder.editor

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref

/** Hand-off point between the pure editor and the thin browser glue (`browser.BrowserEditor`, Scala.js only).
  *
  * The canvas gestures (drag / resize / rotate), keyboard shortcuts, wheel zoom, photo picking and drag-and-drop
  * span the whole document, so they are captured by plain DOM listeners which call back into the active
  * [[EditorController]] — the same pattern `ui/browser` uses for its file drop zones.
  *
  * `runAsync` executes an effect on the host's runtime (a forked fiber in the browser).
  */
object EditorBridge:

  @volatile private var active: Option[EditorController] = None
  @volatile private var runner: (IO[Unit]) => Unit       = _ => ()

  def attach(controller: EditorController, run: (IO[Unit]) => Unit): Unit =
    active = Some(controller)
    runner = run

  def detach(controller: EditorController): Unit =
    if active.contains(controller) then active = None

  def current: Option[EditorController] = active

  def runAsync(effect: IO[Unit]): Unit = runner(effect)

  // DOM hooks shared by the views and the browser glue.
  val CanvasAttr: String  = "ve-canvas"
  val PageAttr: String    = "ve-page"
  val ElementAttr: String = "ve-el"
  val HandleAttr: String  = "ve-handle"
  val UploadAttr: String  = "ve-upload"
  val PhotoAttr: String   = "ve-photo"

  /** Id of the selected text element's text box. */
  val TextInputId: String = "ve-text"
