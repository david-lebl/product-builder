import {
  CutGeometry,
  type DesignElement,
  DesignFormat,
  DesignGeometry,
  DesignPage,
  DesignSvg,
  type ElementId,
  type Handle,
  Placement,
  Rect,
  VectorPath,
} from '@mpb/design-core'
import { createMemo, For, type JSX, Show } from 'solid-js'
import type { EditorController } from '../editor-controller.ts'

const { U } = DesignSvg

/** SVG attributes of a rectangle given in mm. */
const box = (r: Rect) => ({ x: r.x * U, y: r.y * U, width: r.width * U, height: r.height * U })

/** The interactive page canvas.
 *
 * Two stacked layers share one coordinate system (`DesignSvg.U` units per mm, bleed box as viewBox):
 *   1. **Art** — the page rendered by the shared [[DesignSvg]] renderer (exactly what previews and the print pipeline
 *      draw), injected as markup. Elements carry `data-ve-el` for hit-testing by the browser glue.
 *   2. **Overlay** — SVG with bleed/safe/binding guides, snap lines, the selection box and its resize / rotate handles
 *      (`data-ve-handle`). It ignores pointer events except on the handles.
 */
export function CanvasView(props: { ctrl: EditorController }): JSX.Element {
  const ctrl = props.ctrl
  const format = createMemo(() => ctrl.doc().format)
  const clipped = () => ctrl.previewCut() && format().cut !== undefined
  const view = createMemo(() => DesignSvg.viewBox(format(), clipped()))
  const art = createMemo(() => {
    const urls = ctrl.assetUrls()
    return DesignSvg.renderPage(ctrl.doc(), ctrl.currentPage(), {
      assetUrl: id => urls[id],
      mode: clipped() ? 'Preview' : 'Editor',
      idPrefix: 'cv',
      clipToTrim: clipped(),
      placeholderLabel: ctrl.language() === 'Cs' ? 'Klikněte pro fotku' : 'Add a photo',
    })
  })
  return (
    <div class="ve-canvas" data-ve-canvas="true">
      <div
        class={clipped() ? 've-page-wrap ve-page-wrap-cut' : 've-page-wrap'}
        data-ve-page={`${view().x} ${view().y} ${view().width} ${view().height}`}
        style={{ width: `${view().width * ctrl.zoom()}px`, height: `${view().height * ctrl.zoom()}px` }}
      >
        <div class="ve-page-art" innerHTML={art()} />
        <svg
          class="ve-overlay"
          viewBox={`${view().x * U} ${view().y * U} ${view().width * U} ${view().height * U}`}
          preserveAspectRatio="xMidYMid"
        >
          <Show when={ctrl.showGuides() && !clipped()}>
            <GuidesLayer format={format()} />
          </Show>
          <SnapLayer ctrl={ctrl} view={view()} />
          <SelectionLayer ctrl={ctrl} />
        </svg>
      </div>
    </div>
  )
}

/** The bleed shade, trim/cut line, safe area and binding strip. */
function GuidesLayer(props: { format: DesignFormat }): JSX.Element {
  const outer = () => box(DesignSvg.viewBox(props.format, false))
  /** Everything outside `hole`, painted with the even-odd rule. */
  const shade = (hole: string) =>
    `M${outer().x} ${outer().y}h${outer().width}v${outer().height}h${-outer().width}Z ${hole}`
  const cutD = createMemo(() => {
    const path = CutGeometry.resolvePath(props.format)
    return path && !VectorPath.isEmpty(path) ? CutGeometry.toSvgPathD(path, U) : undefined
  })
  const trim = () => box(DesignFormat.trimBox(props.format))
  const trimD = () => `M${trim().x} ${trim().y}v${trim().height}h${trim().width}v${-trim().height}Z`
  return (
    <>
      <Show
        when={cutD()}
        fallback={
          <>
            <path class="ve-bleed-shade" d={shade(trimD())} fill-rule="evenodd" />
            <rect class="ve-trim-line" fill="none" {...trim()} />
            <rect
              class="ve-safe-line"
              fill="none"
              stroke-dasharray="6 4"
              {...box(DesignFormat.safeBox(props.format))}
            />
          </>
        }
      >
        {d => (
          <>
            <path class="ve-bleed-shade" d={shade(d())} fill-rule="evenodd" />
            <path
              class="ve-trim-line"
              d={d()}
              fill="none"
              stroke-dasharray={props.format.cut?.kind === 'KissCut' ? '8 5' : undefined}
            />
            <Show when={CutGeometry.backingRect(props.format)}>
              {backing => <rect class="ve-safe-line" fill="none" {...box(backing())} />}
            </Show>
          </>
        )}
      </Show>
      <Show when={DesignFormat.bindingZone(props.format)}>
        {zone => <rect class="ve-binding-zone" {...box(zone())} />}
      </Show>
    </>
  )
}

function SnapLayer(props: { ctrl: EditorController; view: Rect }): JSX.Element {
  return (
    <For each={props.ctrl.guides()}>
      {({ axis, position }) =>
        axis === 'Vertical' ? (
          <line
            class="ve-snap-line"
            x1={position * U}
            y1={props.view.y * U}
            x2={position * U}
            y2={Rect.bottom(props.view) * U}
          />
        ) : (
          <line
            class="ve-snap-line"
            x1={props.view.x * U}
            y1={position * U}
            x2={Rect.right(props.view) * U}
            y2={position * U}
          />
        )
      }
    </For>
  )
}

/** Outlines of the selected elements (following a running gesture) and the handles of a single unlocked one. */
function SelectionLayer(props: { ctrl: EditorController }): JSX.Element {
  const frameOf = (id: ElementId): Placement | undefined =>
    props.ctrl.preview().find(p => p.id === id)?.current ?? DesignPage.element(props.ctrl.currentPage(), id)?.frame
  const selected = createMemo(() => props.ctrl.selectedElements())
  const single = () => {
    const [element] = selected()
    return selected().length === 1 && element && !element.locked ? element : undefined
  }
  const points = (frame: Placement) =>
    Placement.corners(frame)
      .map(p => `${p.x * U},${p.y * U}`)
      .join(' ')
  return (
    <>
      <For each={selected()}>
        {el => (
          <polygon
            class={el.locked ? 've-sel-outline ve-sel-locked' : 've-sel-outline'}
            points={points(frameOf(el.id) ?? el.frame)}
          />
        )}
      </For>
      <Show when={single()}>
        {el => <Handles element={el()} frame={frameOf(el().id) ?? el().frame} zoom={props.ctrl.zoom()} />}
      </Show>
    </>
  )
}

/** Handle positions as fractions of the half width / height. */
const handles: readonly (readonly [Handle, number, number])[] = [
  ['NW', -1, -1],
  ['N', 0, -1],
  ['NE', 1, -1],
  ['E', 1, 0],
  ['SE', 1, 1],
  ['S', 0, 1],
  ['SW', -1, 1],
  ['W', -1, 0],
]
const lineHandles = handles.filter(([h]) => h === 'E' || h === 'W')

function Handles(props: { element: DesignElement; frame: Placement; zoom: number }): JSX.Element {
  /** One screen pixel in SVG units: handles keep their size at every zoom. */
  const px = () => U / Math.max(0.1, props.zoom)
  const size = () => 9 * px()
  /** A point relative to the frame's centre, rotated with the frame, in SVG units. */
  const at = (dx: number, dy: number) => {
    const c = Placement.center(props.frame)
    const p = DesignGeometry.rotateAround({ x: c.x + dx, y: c.y + dy }, c, props.frame.rotation)
    return { x: p.x * U, y: p.y * U }
  }
  const isLine = () => props.element.content._tag === 'Shape' && props.element.content.kind === 'Line'
  const stemBottom = () => at(0, -props.frame.height / 2)
  const stemTop = () => at(0, -props.frame.height / 2 - (26 * px()) / U)
  return (
    <>
      <For each={isLine() ? lineHandles : handles}>
        {([handle, fx, fy]) => {
          const p = () => at((fx * props.frame.width) / 2, (fy * props.frame.height) / 2)
          const code = handle.toLowerCase()
          return (
            <rect
              class={`ve-handle ve-handle-${code}`}
              data-ve-handle={code}
              x={p().x - size() / 2}
              y={p().y - size() / 2}
              width={size()}
              height={size()}
              rx={2 * px()}
              transform={`rotate(${props.frame.rotation} ${p().x} ${p().y})`}
            />
          )
        }}
      </For>
      <line class="ve-rotate-stem" x1={stemBottom().x} y1={stemBottom().y} x2={stemTop().x} y2={stemTop().y} />
      <circle
        class="ve-handle ve-handle-rotate"
        data-ve-handle="rotate"
        cx={stemTop().x}
        cy={stemTop().y}
        r={6 * px()}
      />
    </>
  )
}
