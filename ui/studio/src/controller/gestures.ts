import {
  type DesignElement,
  DesignGeometry,
  type DesignPage,
  type ElementId,
  Handle,
  Placement,
  type Point,
  Rect,
  type SnapGuide,
  type SnapLines,
} from '@mpb/design-core'
import type { CanvasTarget, GesturePreview } from '../editor-models.ts'

type GestureKind =
  | { _tag: 'Move'; snapLines: SnapLines }
  | { _tag: 'Resize'; handle: Handle; keepAspectDefault: boolean }
  | { _tag: 'Rotate' }

/** A pointer gesture in progress: what it does and the frames it started from (never empty). */
export type ActiveGesture = {
  kind: GestureKind
  origin: Point
  starts: readonly { id: ElementId; frame: Placement }[]
}

export type Modifiers = { shift: boolean; alt: boolean }

const start = (e: DesignElement) => ({ id: e.id, frame: e.frame })

/** Moves every unlocked element of `selection`; the other elements of the page and the format give the snap lines. */
export function moveGesture(
  origin: Point,
  format: Parameters<typeof DesignGeometry.snapLines>[0],
  page: DesignPage,
  selection: readonly ElementId[],
): ActiveGesture | undefined {
  const moving = page.elements.filter(e => selection.includes(e.id) && !e.locked)
  if (moving.length === 0) return undefined
  const others = page.elements.filter(e => !selection.includes(e.id)).map(e => Placement.bounds(e.frame))
  return {
    kind: { _tag: 'Move', snapLines: DesignGeometry.snapLines(format, others) },
    origin,
    starts: moving.map(start),
  }
}

/** The gesture of a selection handle; only a single unlocked element has them. */
export function handleGesture(
  target: CanvasTarget & { _tag: 'ResizeHandle' | 'RotateHandle' },
  origin: Point,
  selected: readonly DesignElement[],
): ActiveGesture | undefined {
  const [element] = selected
  if (selected.length !== 1 || !element || element.locked) return undefined
  const kind: GestureKind =
    target._tag === 'RotateHandle'
      ? { _tag: 'Rotate' }
      : { _tag: 'Resize', handle: target.handle, keepAspectDefault: element.content._tag === 'Clipart' }
  return { kind, origin, starts: [start(element)] }
}

/** Snap distance in mm. */
const SnapTolerance = 1.6

/** The frames (and snap guides) of `gesture` with the pointer at `point`. Shift: axis lock / toggled aspect ratio /
 * angle steps. Alt: no snapping / resize from the centre.
 */
export function previewOf(
  { kind, origin, starts }: ActiveGesture,
  point: Point,
  { shift, alt }: Modifiers,
): { previews: GesturePreview[]; guides: SnapGuide[] } {
  const each = (f: (frame: Placement) => Placement) =>
    starts.map(({ id, frame }) => ({ id, start: frame, current: f(frame) }))
  switch (kind._tag) {
    case 'Move': {
      const dx = point.x - origin.x
      const dy = point.y - origin.y
      const bounds = starts.map(s => Placement.bounds(s.frame)).reduce(Rect.union)
      const snap = alt
        ? { dx, dy, guides: [] }
        : DesignGeometry.snapMove(bounds, dx, dy, kind.snapLines, SnapTolerance)
      const horizontal = Math.abs(snap.dx) >= Math.abs(snap.dy)
      const x = shift && !horizontal ? 0 : DesignGeometry.round2(snap.dx)
      const y = shift && horizontal ? 0 : DesignGeometry.round2(snap.dy)
      return { previews: each(f => Placement.moveBy(f, x, y)), guides: snap.guides }
    }
    case 'Resize': {
      const keepAspect = Handle.isCorner(kind.handle) && kind.keepAspectDefault !== shift
      return { previews: each(f => DesignGeometry.resize(f, kind.handle, point, keepAspect, alt)), guides: [] }
    }
    case 'Rotate':
      return { previews: each(f => DesignGeometry.rotate(f, point, shift)), guides: [] }
  }
}

/** Whether the gesture really changed something (a click with a trembling hand is not a move). */
export const hasMoved = (previews: readonly GesturePreview[]): boolean =>
  previews.some(
    ({ start: a, current: b }) =>
      Math.abs(a.x - b.x) +
        Math.abs(a.y - b.y) +
        Math.abs(a.width - b.width) +
        Math.abs(a.height - b.height) +
        Math.abs(a.rotation - b.rotation) >
      0.05,
  )
