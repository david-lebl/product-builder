import { z } from 'zod'

/** Millimetre / point conversions used across renderers. */
const MM_PER_PT = 25.4 / 72
export const Units = {
  MmPerPt: MM_PER_PT,
  MmPerInch: 25.4,
  ptToMm: (pt: number): number => pt * MM_PER_PT,
  mmToPt: (mm: number): number => mm / MM_PER_PT,
}

const point = z.object({ x: z.number(), y: z.number() })
export type Point = z.infer<typeof point>
export const Point = Object.assign(point, {
  make: (x: number, y: number): Point => ({ x, y }),
  add: (a: Point, b: Point): Point => ({ x: a.x + b.x, y: a.y + b.y }),
  sub: (a: Point, b: Point): Point => ({ x: a.x - b.x, y: a.y - b.y }),
})

export function rotateAround(p: Point, center: Point, degrees: number): Point {
  if (degrees === 0) return p
  const rad = degrees * (Math.PI / 180)
  const cos = Math.cos(rad)
  const sin = Math.sin(rad)
  const dx = p.x - center.x
  const dy = p.y - center.y
  return { x: center.x + dx * cos - dy * sin, y: center.y + dx * sin + dy * cos }
}

/** Axis-aligned rectangle (mm). */
export type Rect = { x: number; y: number; width: number; height: number }
const right = (r: Rect) => r.x + r.width
const bottom = (r: Rect) => r.y + r.height
export const Rect = {
  make: (x: number, y: number, width: number, height: number): Rect => ({ x, y, width, height }),
  right,
  bottom,
  centerX: (r: Rect): number => r.x + r.width / 2,
  centerY: (r: Rect): number => r.y + r.height / 2,
  contains: (r: Rect, p: Point): boolean => p.x >= r.x && p.x <= right(r) && p.y >= r.y && p.y <= bottom(r),
  intersects: (a: Rect, b: Rect): boolean => a.x < right(b) && right(a) > b.x && a.y < bottom(b) && bottom(a) > b.y,
  inset: (r: Rect, d: number): Rect => ({
    x: r.x + d,
    y: r.y + d,
    width: Math.max(0, r.width - 2 * d),
    height: Math.max(0, r.height - 2 * d),
  }),
  union: (a: Rect, b: Rect): Rect => {
    const x = Math.min(a.x, b.x)
    const y = Math.min(a.y, b.y)
    return { x, y, width: Math.max(right(a), right(b)) - x, height: Math.max(bottom(a), bottom(b)) - y }
  },
}

/** Element placement: an un-rotated box plus a clockwise rotation (degrees) around its centre. */
const placement = z.object({
  x: z.number(),
  y: z.number(),
  width: z.number(),
  height: z.number(),
  rotation: z.number().default(0),
})
export type Placement = z.infer<typeof placement>
const center = (p: Placement): Point => ({ x: p.x + p.width / 2, y: p.y + p.height / 2 })
const rect = (p: Placement): Rect => ({ x: p.x, y: p.y, width: p.width, height: p.height })
const corners = (p: Placement): [Point, Point, Point, Point] => {
  const c = center(p)
  const at = (x: number, y: number) => rotateAround({ x, y }, c, p.rotation)
  return [
    at(p.x, p.y),
    at(p.x + p.width, p.y),
    at(p.x + p.width, p.y + p.height),
    at(p.x, p.y + p.height),
  ]
}
export const Placement = Object.assign(placement, {
  make: (x: number, y: number, width: number, height: number, rotation = 0): Placement => ({
    x,
    y,
    width,
    height,
    rotation,
  }),
  centerX: (p: Placement): number => p.x + p.width / 2,
  centerY: (p: Placement): number => p.y + p.height / 2,
  center,
  rect,
  moveBy: (p: Placement, dx: number, dy: number): Placement => ({ ...p, x: p.x + dx, y: p.y + dy }),
  moveTo: (p: Placement, x: number, y: number): Placement => ({ ...p, x, y }),
  /** Corners (TL, TR, BR, BL) in page coordinates, rotation applied. */
  corners,
  /** Axis-aligned bounding box of the rotated frame. */
  bounds: (p: Placement): Rect => {
    if (p.rotation === 0) return rect(p)
    const cs = corners(p)
    const xs = cs.map(c => c.x)
    const ys = cs.map(c => c.y)
    const x = Math.min(...xs)
    const y = Math.min(...ys)
    return { x, y, width: Math.max(...xs) - x, height: Math.max(...ys) - y }
  },
  /** Hit test honouring rotation. */
  contains: (p: Placement, at: Point): boolean => Rect.contains(rect(p), rotateAround(at, center(p), -p.rotation)),
})
