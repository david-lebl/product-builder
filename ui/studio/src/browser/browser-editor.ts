import { AssetId, DesignSvg, ElementId, FontCatalog, Handle, Placement, type Point } from '@mpb/design-core'
import { run } from '@mpb/ui-kit'
import { EditorBridge } from '../editor-bridge.ts'
import type { EditorController } from '../editor-controller.ts'
import { type CanvasTarget, EditorShortcuts, type GesturePreview } from '../editor-models.ts'
import { EditorTheme } from '../theme.ts'
import { contourExtractor, previewRasterizer } from './canvas-raster.ts'
import { importFiles, pickFiles } from './photo-import.ts'

const { U } = DesignSvg
const StylesId = 've-styles'
const DeviceIdKey = 'mpbuilder.deviceId'

function installStyles(): void {
  if (document.getElementById(StylesId)) return
  const style = document.createElement('style')
  style.id = StylesId
  style.textContent = EditorTheme.css
  const fonts = document.createElement('link')
  fonts.rel = 'stylesheet'
  fonts.href = FontCatalog.googleFontsCssUrl()
  document.head.append(style, fonts)
}

/** Stable anonymous device id (owner of designs created before signing in). */
function deviceId(): string {
  try {
    const saved = localStorage.getItem(DeviceIdKey)
    if (saved) return saved
    const id = `dev-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
    localStorage.setItem(DeviceIdKey, id)
    return id
  } catch {
    return 'dev-session'
  }
}

// ── DOM helpers ──────────────────────────────────────────────────────────────

const closest = (target: EventTarget | null, selector: string): Element | undefined =>
  target instanceof Element ? (target.closest(selector) ?? undefined) : undefined
const onCanvas = (target: EventTarget | null): boolean => closest(target, '[data-ve-canvas]') !== undefined
const pageElement = (): Element | undefined => document.querySelector('[data-ve-page]') ?? undefined

/** Pointer position in page millimetres (trim origin). */
function toMm(page: Element, { clientX, clientY }: MouseEvent): Point {
  const rect = page.getBoundingClientRect()
  const [x = 0, y = 0, width = 0, height = 0] = (page.getAttribute('data-ve-page') ?? '').split(' ').map(Number)
  return {
    x: x + ((clientX - rect.left) / Math.max(1, rect.width)) * width,
    y: y + ((clientY - rect.top) / Math.max(1, rect.height)) * height,
  }
}

function isEditable(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false
  return ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName) || target.isContentEditable
}

const elementNode = (id: string): Element | undefined =>
  [...(pageElement()?.querySelectorAll('[data-ve-el]') ?? [])].find(n => n.getAttribute('data-ve-el') === id)

/** What was hit on the canvas. */
function canvasTarget(target: EventTarget | null): CanvasTarget | undefined {
  const code = closest(target, '[data-ve-handle]')?.getAttribute('data-ve-handle')
  if (code === 'rotate') return { _tag: 'RotateHandle' }
  if (code) {
    const handle = Handle.fromCode(code)
    return handle && { _tag: 'ResizeHandle', handle }
  }
  const id = closest(target, '[data-ve-el]')?.getAttribute('data-ve-el')
  return id ? { _tag: 'Element', id: ElementId.unsafe(id) } : { _tag: 'Background' }
}

function download(href: string, fileName: string): void {
  const link = document.createElement('a')
  link.href = href
  link.download = fileName
  document.body.append(link)
  link.click()
  link.remove()
}

/** Runs `f` with the attached controller, if any. */
const withController = (f: (ctrl: EditorController) => void): void => {
  const ctrl = EditorBridge.current()
  if (ctrl) f(ctrl)
}

// ── Canvas gestures ──────────────────────────────────────────────────────────

/** SVG transform showing an element drawn at `start` as if it were at `current`. */
function transformFor({ start, current }: GesturePreview): string {
  const sx = start.width > 0 ? current.width / start.width : 1
  const sy = start.height > 0 ? current.height / start.height : 1
  const c = Placement.center(current)
  return [
    `rotate(${current.rotation} ${c.x * U} ${c.y * U})`,
    `translate(${current.x * U} ${current.y * U})`,
    `scale(${sx} ${sy})`,
    `translate(${-start.x * U} ${-start.y * U})`,
  ].join(' ')
}

/** Drags on the canvas: the drawn nodes are transformed directly (60 fps, no re-render) and the document changes once,
 * on release.
 */
function installGestures(): void {
  /** `saved`: transforms the touched nodes had before. */
  let drag: { pointerId: number; saved: Map<Element, string | null> } | undefined
  let pending: PointerEvent | undefined
  let photo: { id: AssetId; x: number; y: number; moved: boolean } | undefined

  const flush = () => {
    const event = pending
    const page = pageElement()
    pending = undefined
    if (!event || !drag || !page) return
    const { saved } = drag
    withController(ctrl => {
      for (const preview of ctrl.pointerMove(toMm(page, event), event.shiftKey, event.altKey)) {
        const node = elementNode(preview.id)
        if (!node) continue
        if (!saved.has(node)) saved.set(node, node.getAttribute('transform'))
        node.setAttribute('transform', transformFor(preview))
      }
    })
  }

  /** Nodes the commit replaced are gone; the others (nothing changed) go back to where they were drawn. */
  const restore = (saved: ReadonlyMap<Element, string | null>) => {
    for (const [node, transform] of saved)
      if (transform === null) node.removeAttribute('transform')
      else node.setAttribute('transform', transform)
  }

  document.addEventListener('pointerdown', event => {
    if (event.button !== 0) return
    withController(ctrl => {
      const tile = closest(event.target, '[data-ve-photo]')
      if (tile && !onCanvas(event.target)) {
        const id = AssetId.unsafe(tile.getAttribute('data-ve-photo') ?? '')
        photo = { id, x: event.clientX, y: event.clientY, moved: false }
        return
      }
      const page = pageElement()
      const target = canvasTarget(event.target)
      if (!onCanvas(event.target) || !page || !target) return
      ctrl.pointerDown(target, toMm(page, event), event.shiftKey)
      if (!ctrl.gestureActive) return
      drag = { pointerId: event.pointerId, saved: new Map() }
      event.preventDefault()
    })
  })

  window.addEventListener('pointermove', event => {
    if (drag?.pointerId === event.pointerId) {
      if (!pending) requestAnimationFrame(flush)
      pending = event
    }
    if (photo && !photo.moved && Math.abs(event.clientX - photo.x) + Math.abs(event.clientY - photo.y) > 6) {
      photo.moved = true
      document.body.style.cursor = 'copy'
    }
  })

  const finish = (event: PointerEvent) => {
    const page = pageElement()
    if (drag?.pointerId === event.pointerId) {
      const { saved } = drag
      drag = undefined
      pending = undefined
      withController(ctrl => {
        if (event.type === 'pointercancel' || !page) ctrl.pointerCancel()
        else ctrl.pointerUp(toMm(page, event), event.shiftKey, event.altKey)
      })
      restore(saved)
    }
    if (photo) {
      const { id, moved } = photo
      photo = undefined
      document.body.style.cursor = ''
      if (!moved || event.type !== 'pointerup' || !page) return
      // The pointer may be captured by the tile, so the event's own target does not say where it was released.
      if (onCanvas(document.elementFromPoint(event.clientX, event.clientY)))
        withController(ctrl => ctrl.placePhoto(id, toMm(page, event)))
    }
  }
  window.addEventListener('pointerup', finish)
  window.addEventListener('pointercancel', finish)
}

// ── Keyboard, wheel, clicks, drops ───────────────────────────────────────────

function installInput(): void {
  document.addEventListener('keydown', event => {
    withController(ctrl => {
      const editing = ctrl.screen.peek() === 'Editing' && document.querySelector('.ve-workspace') !== null
      if (!editing || isEditable(event.target)) return
      const command = EditorShortcuts.resolve(event.key, event.ctrlKey || event.metaKey, event.shiftKey)
      if (!command) return
      event.preventDefault()
      run(() => ctrl.run(command))
    })
  })

  document.addEventListener(
    'wheel',
    event => {
      if (!(event.ctrlKey || event.metaKey) || !onCanvas(event.target)) return
      withController(ctrl => {
        event.preventDefault()
        ctrl.zoomBy(event.deltaY < 0 ? 1.1 : 1 / 1.1)
      })
    },
    { passive: false },
  )

  // Double-clicking text on the page edits it in the inspector.
  document.addEventListener('dblclick', event => {
    if (!onCanvas(event.target) || !closest(event.target, '[data-ve-el]')) return
    setTimeout(() => {
      const input = document.querySelector<HTMLTextAreaElement>('[data-ve-text-input]')
      input?.focus()
      input?.select()
    }, 80)
  })

  document.addEventListener('click', event => {
    withController(ctrl => {
      if (closest(event.target, '[data-ve-upload]')) pickFiles(ctrl)
      if (closest(event.target, '[data-ve-download-preview]')) run(() => downloadPreview(ctrl))
      const link = closest(event.target, '[data-ve-download]')
      if (link)
        download(
          link.getAttribute('data-ve-download') ?? '',
          link.getAttribute('data-ve-download-name') ?? 'design.svg',
        )
    })
  })

  const allowDrop = (event: DragEvent) => {
    if (EditorBridge.current() && closest(event.target, '.ve-root')) event.preventDefault()
  }
  document.addEventListener('dragover', allowDrop)
  document.addEventListener('dragenter', allowDrop)
  document.addEventListener('drop', event => {
    if (!closest(event.target, '.ve-root')) return
    withController(ctrl => {
      event.preventDefault()
      const files = event.dataTransfer?.files
      if (!files || files.length === 0) return
      const page = onCanvas(event.target) ? pageElement() : undefined
      importFiles(ctrl, files, page && toMm(page, event))
    })
  })
}

async function downloadPreview(ctrl: EditorController): Promise<void> {
  const doc = ctrl.doc.peek()
  const url = await previewRasterizer.rasterizePreview(doc, doc.pages[0]!, ctrl.assetUrls.peek())
  if (url === undefined) return
  const name = (ctrl.session.peek()?.name ?? '').replace(/[^A-Za-z0-9._-]+/g, '-').replace(/^-|-$/g, '')
  download(url, `${name.slice(0, 48) || 'design'}-preview.png`)
}

/** Reports the canvas size, which drives "zoom to fit". Polled, because the canvas is re-created with the screen. */
function watchViewport(): void {
  let last = ''
  setInterval(() => {
    const canvas = document.querySelector('[data-ve-canvas]')
    if (!canvas) return
    const { clientWidth: width, clientHeight: height } = canvas
    const size = `${width}x${height}`
    if (size === last || width === 0 || height === 0) return
    withController(ctrl => {
      last = size
      ctrl.setViewport(width, height)
    })
  }, 300)
}

let installed = false

/** DOM glue of the Visual Editor, installed once per page; it talks to whichever [[EditorController]] is attached to
 * the [[EditorBridge]]. Pointer gestures, keyboard shortcuts, ctrl+wheel zoom, viewport measurement, photo picking and
 * drag & drop (from the desktop and from the photos panel), and proof downloads.
 */
export const BrowserEditor = {
  installStyles,
  deviceId,
  previewRasterizer,
  contourExtractor,
  install(): void {
    if (installed) return
    installed = true
    installGestures()
    installInput()
    watchViewport()
  },
}
