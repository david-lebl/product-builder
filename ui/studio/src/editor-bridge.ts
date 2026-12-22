import type { EditorController } from './editor-controller.ts'

let active: EditorController | undefined

/** Hand-off point between the editor and the page-wide browser glue ([[BrowserEditor]]): gestures, shortcuts, wheel
 * zoom, photo picking and drag & drop are captured by document listeners, which call back into the attached controller.
 */
export const EditorBridge = {
  attach(controller: EditorController): void {
    active = controller
  },
  detach(controller: EditorController): void {
    if (active === controller) active = undefined
  },
  current: (): EditorController | undefined => active,
}
