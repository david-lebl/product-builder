package mpbuilder.editor

import mpbuilder.ui.kit.reactive.UiRuntime

/** Hand-off point between the editor controller and the browser gesture glue (`browser.BrowserEditor`).
  *
  * Canvas gestures (drag / resize / rotate), keyboard shortcuts, wheel zoom, photo picking and
  * drag-and-drop are captured by DOM listeners which call back into the active [[EditorController]] —
  * the same pattern `apps/web/demo` uses for its file drop zones.
  */
object EditorBridge:

  @volatile private var active: Option[EditorController] = None

  def attach(controller: EditorController): Unit =
    active = Some(controller)

  def detach(controller: EditorController): Unit =
    if active.contains(controller) then active = None

  def current: Option[EditorController] = active

  def runAsync(program: => Any): Unit = UiRuntime.run(program)

  // DOM hooks shared by the views and the browser glue.
  val CanvasAttr: String    = "ve-canvas"
  val PageAttr: String      = "ve-page"
  val ElementAttr: String   = "ve-el"
  val HandleAttr: String    = "ve-handle"
  val UploadAttr: String    = "ve-upload"
  val TextInputAttr: String = "ve-text-input"
  val PhotoAttr: String     = "ve-photo"
