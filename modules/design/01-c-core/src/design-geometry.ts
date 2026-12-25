import type { ImageCrop } from './elements.ts'
import { DesignFormat } from './format.ts'
import { Placement, Point, Rect, rotateAround, Units } from './geometry.ts'

/** Pure interaction geometry shared by the editor gestures and unit tests (all values in mm / degrees). */

export { rotateAround }

/** Resize handle positions on a selected element. */
export type Handle = (typeof handles)[number]
const handles = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'] as const
const movesLeft = (h: Handle): boolean => h.includes('W')
const movesRight = (h: Handle): boolean => h.includes('E')
const movesTop = (h: Handle): boolean => h.includes('N')
const movesBottom = (h: Handle): boolean => h.includes('S')
export const Handle = {
  values: handles as readonly Handle[],
  movesLeft,
  movesRight,
  movesTop,
  movesBottom,
  isCorner: (h: Handle): boolean => h.length === 2,
  fromCode: (code: string): Handle | undefined => handles.find(h => h === code.toUpperCase()),
}

/** `Vertical`: a line at `x = position`; `Horizontal`: a line at `y = position`. */
export type GuideAxis = 'Vertical' | 'Horizontal'
export type SnapGuide = { axis: GuideAxis; position: number }
export type SnapResult = { dx: number; dy: number; guides: SnapGuide[] }

export function normalizeAngle(deg: number): number {
  const m = ((deg % 360) + 360) % 360
  return m > 180 ? m - 360 : m
}

/** Rounds to `scale` steps per unit; `+ 0` turns `-0` into `0`. */
const roundTo = (v: number, scale: number): number => Math.round(v * scale) / scale + 0
export const round2 = (v: number): number => roundTo(v, 100)

/** Resizes `start` by dragging `handle` to `pointer` (page coordinates), honouring rotation.
 *
 * `keepAspect` keeps the start aspect ratio (corner handles; images & clipart by default), `fromCenter` resizes
 * symmetrically around the centre (Alt key).
 */
export function resize(
  start: Placement,
  handle: Handle,
  pointer: Point,
  keepAspect: boolean,
  fromCenter: boolean,
  minSize = 2,
): Placement {
  const c = Placement.center(start)
  const local = Point.sub(rotateAround(pointer, c, -start.rotation), c)
  let left = -start.width / 2
  let right = start.width / 2
  let top = -start.height / 2
  let bottom = start.height / 2

  if (movesLeft(handle)) left = Math.min(local.x, right - minSize)
  if (movesRight(handle)) right = Math.max(local.x, left + minSize)
  if (movesTop(handle)) top = Math.min(local.y, bottom - minSize)
  if (movesBottom(handle)) bottom = Math.max(local.y, top + minSize)

  if (fromCenter) {
    if (movesLeft(handle)) right = -left
    if (movesRight(handle)) left = -right
    if (movesTop(handle)) bottom = -top
    if (movesBottom(handle)) top = -bottom
  }

  if (keepAspect && start.width > 0 && start.height > 0) {
    const aspect = start.width / start.height
    const w = right - left
    const h = bottom - top
    if (Handle.isCorner(handle)) {
      const scale = Math.max(w / start.width, h / start.height)
      const nw = Math.max(minSize, start.width * scale)
      const nh = Math.max(minSize, nw / aspect)
      if (fromCenter) {
        left = -nw / 2
        right = nw / 2
        top = -nh / 2
        bottom = nh / 2
      } else {
        if (movesLeft(handle)) left = right - nw
        else right = left + nw
        if (movesTop(handle)) top = bottom - nh
        else bottom = top + nh
      }
    } else if (movesLeft(handle) || movesRight(handle)) {
      const nh = Math.max(minSize, w / aspect)
      top = -nh / 2
      bottom = nh / 2
    } else {
      const nw = Math.max(minSize, h * aspect)
      left = -nw / 2
      right = nw / 2
    }
  }

  const width = right - left
  const height = bottom - top
  const localCenter = { x: (left + right) / 2, y: (top + bottom) / 2 }
  const center = rotateAround(Point.add(c, localCenter), c, start.rotation)
  return Placement.make(
    round2(center.x - width / 2),
    round2(center.y - height / 2),
    round2(width),
    round2(height),
    start.rotation,
  )
}

/** Rotation from the rotate handle (above the top edge) towards `pointer`. Snaps to 15° steps when `snap`, and always
 * to the right angles within ±3°.
 */
export function rotate(start: Placement, pointer: Point, snap: boolean): Placement {
  const c = Placement.center(start)
  const deg = normalizeAngle(Math.atan2(pointer.y - c.y, pointer.x - c.x) * (180 / Math.PI) + 90)
  const toStep = (step: number) => Math.round(deg / step) * step
  const nearest = toStep(90)
  const snapped = snap
    ? normalizeAngle(toStep(15))
    : Math.abs(deg - nearest) <= 3
      ? normalizeAngle(nearest)
      : roundTo(deg, 10)
  return { ...start, rotation: snapped === -180 ? 180 : snapped + 0 }
}

export type SnapLines = readonly [xs: readonly number[], ys: readonly number[]]

/** Snap lines offered to a moving selection: trim edges & centre lines, safe margins, and other elements. */
export function snapLines(format: DesignFormat, others: readonly Rect[]): SnapLines {
  const trim = DesignFormat.trimBox(format)
  const safe = DesignFormat.safeBox(format)
  const xsOf = (r: Rect) => [r.x, Rect.centerX(r), Rect.right(r)]
  const ysOf = (r: Rect) => [r.y, Rect.centerY(r), Rect.bottom(r)]
  return [
    [...new Set([...xsOf(trim), safe.x, Rect.right(safe), ...others.flatMap(xsOf)])],
    [...new Set([...ysOf(trim), safe.y, Rect.bottom(safe), ...others.flatMap(ysOf)])],
  ]
}

/** Adjusts a move delta so the moved bounds' edges/centre align with the nearest snap line within `tolerance`. */
export function snapMove(bounds: Rect, dx: number, dy: number, [xs, ys]: SnapLines, tolerance: number): SnapResult {
  const best = (candidates: readonly number[], targets: readonly number[]) => {
    let found: { delta: number; line: number } | undefined
    for (const c of candidates)
      for (const line of targets) {
        const delta = line - c
        if (Math.abs(delta) <= tolerance && (!found || Math.abs(delta) < Math.abs(found.delta))) found = { delta, line }
      }
    return found
  }
  const sx = best([bounds.x + dx, Rect.centerX(bounds) + dx, Rect.right(bounds) + dx], xs)
  const sy = best([bounds.y + dy, Rect.centerY(bounds) + dy, Rect.bottom(bounds) + dy], ys)
  const guides: SnapGuide[] = []
  if (sx) guides.push({ axis: 'Vertical', position: sx.line })
  if (sy) guides.push({ axis: 'Horizontal', position: sy.line })
  return { dx: dx + (sx?.delta ?? 0), dy: dy + (sy?.delta ?? 0), guides }
}

/** Image placement inside its frame (frame-local mm): drawn size and offset of the full bitmap. */
export type ImagePlacement = Rect

export function imagePlacement(
  frame: Placement,
  crop: ImageCrop,
  pixelWidth: number,
  pixelHeight: number,
): ImagePlacement {
  const pw = Math.max(1, pixelWidth)
  const ph = Math.max(1, pixelHeight)
  const base = (crop.fit === 'Cover' ? Math.max : Math.min)(frame.width / pw, frame.height / ph)
  const scale = base * Math.max(0.1, crop.zoom)
  const width = pw * scale
  const height = ph * scale
  const unit = (v: number) => Math.max(0, Math.min(1, v))
  return {
    x: (frame.width - width) * unit(crop.focusX),
    y: (frame.height - height) * unit(crop.focusY),
    width,
    height,
  }
}

/** Effective print resolution of an image as placed (pixels per inch of printed size). */
export function effectiveDpi(frame: Placement, crop: ImageCrop, pixelWidth: number, pixelHeight: number): number {
  const { width } = imagePlacement(frame, crop, pixelWidth, pixelHeight)
  return width <= 0 ? 0 : Math.round(pixelWidth / (width / Units.MmPerInch))
}
