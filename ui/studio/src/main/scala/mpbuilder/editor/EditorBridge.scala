package mpbuilder.editor

import zio.*
import mpbuilder.ui.kit.reactive.*

/** Hand-off point between the editor controller and the browser gesture glue (`browser.BrowserEditor`).
  *
  * Canvas gestures (drag / resize / rotate), keyboard shortcuts, wheel zoom, photo picking and
  * drag-and-drop are captured by DOM listeners which call back into the active [[EditorController]] —
  * the same pattern `apps/web/demo` uses for its file drop zones.
  *
  * `runAsync` executes an effect on the host's ZIO UI runtime.
  */
object EditorBridge:

  @volatile private var active: Option[EditorController] = None
  @volatile private var runner: (UIO[Unit]) => Unit      = _ => ()

  def attach(controller: EditorController, run: (UIO[Unit]) => Unit): Unit =
    active = Some(controller)
    runner = run

  def detach(controller: EditorController): Unit =
    if active.contains(controller) then active = None

  def current: Option[EditorController] = active

  def runAsync(effect: UIO[Unit]): Unit = runner(effect)

  // DOM hooks shared by the views and the browser glue.
  val CanvasAttr: String  = "ve-canvas"
  val PageAttr: String    = "ve-page"
  val ElementAttr: String = "ve-el"
  val HandleAttr: String  = "ve-handle"
  val UploadAttr: String  = "ve-upload"
  val PhotoAttr: String   = "ve-photo"

  /** Id of the selected text element's text box. */
  val TextInputId: String = "ve-text"
