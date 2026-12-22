import { absurd } from '@mpb/shared'
import { type CutShape, type DesignFormat, PathSegment, VectorContour, VectorPath } from './format.ts'
import { Placement, type Point, Rect } from './geometry.ts'
import { num, U } from './svg-number.ts'

/** Pure geometry for die-cut and kiss-cut contours (all coordinates in mm, trim-box origin), shared by the SVG
 * renderer, live preflight, canvas guides and any PDF exporter of spot-colour cut contours.
 */

/** Cubic Bézier control-point factor for a quarter-circle arc: `4 * (sqrt(2) - 1) / 3`. */
const Kappa = 0.5522847498307936
const TAU = 2 * Math.PI
const TOP = -Math.PI / 2

/** `+ 0` turns `-0` into `0`, so equal paths stay deep-equal. */
const r3 = (v: number): number => Math.round(v * 1000) / 1000 + 0
/** A point rounded to a micrometre. */
export const pt = (x: number, y: number): Point => ({ x: r3(x), y: r3(y) })
const { LineTo, CubicTo } = PathSegment
const range = <A>(n: number, f: (i: number) => A): A[] => Array.from({ length: n }, (_, i) => f(i))

/** Resolves `format.cut` to its closed vector path in mm (trim-box coordinates). */
export const resolvePath = (format: DesignFormat): VectorPath | undefined =>
  format.cut && shapePath(format.cut.shape, Rect.make(0, 0, format.trimWidthMm, format.trimHeightMm))

/** Outer backing liner rectangle of a kiss-cut, `undefined` for through-cut / non-cut products. */
export function backingRect(format: DesignFormat): Rect | undefined {
  if (format.cut?.kind !== 'KissCut') return undefined
  const p = Math.max(0, format.cut.backingPaddingMm)
  return Rect.make(0 - p, 0 - p, format.trimWidthMm + 2 * p, format.trimHeightMm + 2 * p)
}

/** Analytical closed vector path for a [[CutShape]] fitting inside `box` (mm). */
export function shapePath(shape: CutShape, box: Rect): VectorPath {
  switch (shape._tag) {
    case 'Rectangle':
      return VectorPath.make([roundedRect(box, shape.cornerRadiusMm)])
    case 'Ellipse':
      return VectorPath.make([ellipse(box)])
    case 'Pill':
      return VectorPath.make([roundedRect(box, Math.min(box.width, box.height) / 2)])
    case 'Polygon':
      return VectorPath.make([regularPolygon(box, shape.sides, shape.cornerRadiusMm)])
    case 'Star':
      return VectorPath.make([star(box, shape.points, shape.innerRatio)])
    case 'Heart':
      return VectorPath.make([heart(box)])
    case 'Arch':
      return VectorPath.make([arch(box)])
    case 'ScallopedBadge':
      return VectorPath.make([scallopedBadge(box, shape.scallops)])
    case 'AutoContour':
      return shape.cachedPath
    default:
      return absurd(shape)
  }
}

// ── Parametric contour builders ─────────────────────────────────────────────

export function roundedRect({ x, y, width: w, height: h }: Rect, cornerRadiusMm: number): VectorContour {
  const r = Math.max(0, Math.min(cornerRadiusMm, Math.min(w, h) / 2))
  if (r <= 1e-4) return polygonContour([pt(x, y), pt(x + w, y), pt(x + w, y + h), pt(x, y + h)])
  const k = r * Kappa
  const straightV = h > 2 * r + 1e-4
  const straightH = w > 2 * r + 1e-4
  // Start at the top edge after the top-left corner, go clockwise.
  return VectorContour.make(pt(x + r, y), [
    LineTo(pt(x + w - r, y)),
    CubicTo(pt(x + w - r + k, y), pt(x + w, y + r - k), pt(x + w, y + r)),
    ...(straightV ? [LineTo(pt(x + w, y + h - r))] : []),
    CubicTo(pt(x + w, y + h - r + k), pt(x + w - r + k, y + h), pt(x + w - r, y + h)),
    ...(straightH ? [LineTo(pt(x + r, y + h))] : []),
    CubicTo(pt(x + r - k, y + h), pt(x, y + h - r + k), pt(x, y + h - r)),
    ...(straightV ? [LineTo(pt(x, y + r))] : []),
    CubicTo(pt(x, y + r - k), pt(x + r - k, y), pt(x + r, y)),
  ])
}

export function ellipse(box: Rect): VectorContour {
  const cx = Rect.centerX(box)
  const cy = Rect.centerY(box)
  const rx = box.width / 2
  const ry = box.height / 2
  const kx = rx * Kappa
  const ky = ry * Kappa
  return VectorContour.make(pt(cx, cy - ry), [
    CubicTo(pt(cx + kx, cy - ry), pt(cx + rx, cy - ky), pt(cx + rx, cy)),
    CubicTo(pt(cx + rx, cy + ky), pt(cx + kx, cy + ry), pt(cx, cy + ry)),
    CubicTo(pt(cx - kx, cy + ry), pt(cx - rx, cy + ky), pt(cx - rx, cy)),
    CubicTo(pt(cx - rx, cy - ky), pt(cx - kx, cy - ry), pt(cx, cy - ry)),
  ])
}

export function regularPolygon(box: Rect, sides: number, cornerRadiusMm: number): VectorContour {
  const n = Math.max(3, sides)
  // Odd polygons start with a vertex at the top, even ones (hexagon, octagon) get a flat top.
  const angle0 = n % 2 === 0 ? TOP + Math.PI / n : TOP
  const raw = range(n, i => {
    const a = angle0 + (TAU * i) / n
    return { x: Math.cos(a), y: Math.sin(a) }
  })
  const verts = fitPointsToBox(raw, box)
  return cornerRadiusMm <= 1e-4 ? polygonContour(verts) : roundedPolygonContour(verts, cornerRadiusMm)
}

export function star(box: Rect, points: number, innerRatio: number): VectorContour {
  const n = Math.max(3, points)
  const ratio = Math.max(0.15, Math.min(0.95, innerRatio))
  const raw = range(2 * n, i => {
    const a = TOP + (Math.PI * i) / n
    const r = i % 2 === 0 ? 1 : ratio
    return { x: Math.cos(a) * r, y: Math.sin(a) * r }
  })
  return polygonContour(fitPointsToBox(raw, box))
}

export function heart(box: Rect): VectorContour {
  // Symmetric 4-cubic heart normalized to [0..1] x [0..1], then mapped into the box.
  const m = (nx: number, ny: number) => pt(box.x + nx * box.width, box.y + ny * box.height)
  return VectorContour.make(m(0.5, 0.22), [
    CubicTo(m(0.62, 0), m(0.98, 0.02), m(1, 0.32)),
    CubicTo(m(1, 0.58), m(0.76, 0.78), m(0.5, 1)),
    CubicTo(m(0.24, 0.78), m(0, 0.58), m(0, 0.32)),
    CubicTo(m(0.02, 0.02), m(0.38, 0), m(0.5, 0.22)),
  ])
}

export function arch({ x, y, width: w, height: h }: Rect): VectorContour {
  const rx = w / 2
  const ry = Math.min(rx, h)
  const kx = rx * Kappa
  const ky = ry * Kappa
  const legs = h > ry + 1e-4
  return VectorContour.make(pt(x + rx, y), [
    CubicTo(pt(x + rx + kx, y), pt(x + w, y + ry - ky), pt(x + w, y + ry)),
    ...(legs ? [LineTo(pt(x + w, y + h))] : []),
    LineTo(pt(x, y + h)),
    ...(legs ? [LineTo(pt(x, y + ry))] : []),
    CubicTo(pt(x, y + ry - ky), pt(x + rx - kx, y), pt(x + rx, y)),
  ])
}

export function scallopedBadge(box: Rect, scallops: number): VectorContour {
  const n = Math.max(4, scallops)
  const depth = 0.085
  const valley = 1 - depth
  const peak = 1 + depth * 0.35
  const step = TAU / n
  const onOval = (angle: number, scale: number) =>
    pt(
      Rect.centerX(box) + ((Math.cos(angle) * box.width) / 2) * scale,
      Rect.centerY(box) + ((Math.sin(angle) * box.height) / 2) * scale,
    )
  return VectorContour.make(
    onOval(TOP, valley),
    range(n, i => {
      const a = TOP + i * step
      return CubicTo(onOval(a + step * 0.28, peak), onOval(a + step * 0.72, peak), onOval(a + step, valley))
    }),
  )
}

const boundsOf = (pts: readonly Point[]): Rect => {
  let minX = Number.POSITIVE_INFINITY
  let minY = Number.POSITIVE_INFINITY
  let maxX = Number.NEGATIVE_INFINITY
  let maxY = Number.NEGATIVE_INFINITY
  for (const p of pts) {
    minX = Math.min(minX, p.x)
    minY = Math.min(minY, p.y)
    maxX = Math.max(maxX, p.x)
    maxY = Math.max(maxY, p.y)
  }
  return Rect.make(minX, minY, maxX - minX, maxY - minY)
}

const fitPointsToBox = (raw: readonly Point[], box: Rect): Point[] => {
  const b = boundsOf(raw)
  const spanX = Math.max(1e-6, b.width)
  const spanY = Math.max(1e-6, b.height)
  return raw.map(p => pt(box.x + ((p.x - b.x) / spanX) * box.width, box.y + ((p.y - b.y) / spanY) * box.height))
}

const polygonContour = (verts: readonly Point[]): VectorContour => {
  const [first, ...rest] = verts
  return first ? VectorContour.make(first, [...rest, first].map(LineTo)) : VectorContour.make({ x: 0, y: 0 }, [])
}

/** Joins the entry & exit points inset along the edges adjacent to each corner by a cubic Bézier. */
function roundedPolygonContour(verts: readonly Point[], radiusMm: number): VectorContour {
  const n = verts.length
  const corners = verts.map((curr, i) => {
    const prev = verts[(i + n - 1) % n]!
    const next = verts[(i + 1) % n]!
    const l1 = dist(prev, curr)
    const l2 = dist(next, curr)
    const d = Math.min(radiusMm, Math.min(l1, l2) * 0.45)
    const towards = (to: Point, len: number) =>
      len > 1e-6 ? pt(curr.x + ((to.x - curr.x) / len) * d, curr.y + ((to.y - curr.y) / len) * d) : curr
    const entry = towards(prev, l1)
    const exit = towards(next, l2)
    // Elevates the quadratic (entry, curr, exit) to a cubic.
    const control = (p: Point) => pt(p.x + (curr.x - p.x) * (2 / 3), p.y + (curr.y - p.y) * (2 / 3))
    return { entry, exit, c1: control(entry), c2: control(exit) }
  })
  return VectorContour.make(
    corners[0]!.entry,
    corners.flatMap(({ c1, c2, exit }, i) => {
      const { entry } = corners[(i + 1) % n]!
      const curve = CubicTo(c1, c2, exit)
      return dist(entry, exit) > 1e-4 ? [curve, LineTo(entry)] : [curve]
    }),
  )
}

// ── SVG serialization ───────────────────────────────────────────────────────

/** Serializes a [[VectorPath]] into an SVG `d` path string scaled by `scale` (default: the renderer's units per mm). */
export function toSvgPathD(path: VectorPath, scale = U): string {
  const at = (p: Point) => `${num(p.x * scale)} ${num(p.y * scale)}`
  return path.contours
    .filter(c => !VectorContour.isEmpty(c))
    .map(c => {
      const segments = c.segments.map(s =>
        s._tag === 'LineTo' ? ` L${at(s.to)}` : ` C${at(s.c1)} ${at(s.c2)} ${at(s.to)}`,
      )
      return `M${at(c.start)}${segments.join('')}Z`
    })
    .join(' ')
}

// ── Sampling & geometric queries ────────────────────────────────────────────

/** Flattens a contour into a closed sequence of vertices (without duplicating the closing point). */
export function sampleContour(contour: VectorContour, samplesPerCubic = 12): Point[] {
  if (VectorContour.isEmpty(contour)) return []
  const n = Math.max(2, samplesPerCubic)
  const out: Point[] = [contour.start]
  let cur = contour.start
  for (const s of contour.segments) {
    if (s._tag === 'LineTo') out.push(s.to)
    else
      for (let i = 1; i <= n; i++) {
        const t = i / n
        const mt = 1 - t
        const b0 = mt * mt * mt
        const b1 = 3 * mt * mt * t
        const b2 = 3 * mt * t * t
        const b3 = t * t * t
        out.push({
          x: b0 * cur.x + b1 * s.c1.x + b2 * s.c2.x + b3 * s.to.x,
          y: b0 * cur.y + b1 * s.c1.y + b2 * s.c2.y + b3 * s.to.y,
        })
      }
    cur = s.to
  }
  return withoutClosingPoint(out)
}

const withoutClosingPoint = (pts: Point[]): Point[] =>
  pts.length > 1 && dist(pts[0]!, pts.at(-1)!) < 1e-4 ? pts.slice(0, -1) : pts

export function bounds(path: VectorPath): Rect | undefined {
  const pts = path.contours.flatMap(c => sampleContour(c, 8))
  return pts.length ? boundsOf(pts) : undefined
}

/** Shoelace signed area in mm² (positive for clockwise in screen Y-down coordinates). */
export function signedArea(pts: readonly Point[]): number {
  if (pts.length < 3) return 0
  let sum = 0
  let a = pts.at(-1)!
  for (const b of pts) {
    sum += a.x * b.y - b.x * a.y
    a = b
  }
  return sum / 2
}

export const area = (contour: VectorContour): number => Math.abs(signedArea(sampleContour(contour)))

/** Ray-casting point-in-polygon test. */
export function pointInPolygon(pts: readonly Point[], p: Point): boolean {
  if (pts.length < 3) return false
  let inside = false
  let b = pts.at(-1)!
  for (const a of pts) {
    if (a.y > p.y !== b.y > p.y && p.x < ((b.x - a.x) * (p.y - a.y)) / (b.y - a.y) + a.x) inside = !inside
    b = a
  }
  return inside
}

const insideEvenOdd = (polys: readonly Point[][], p: Point): boolean =>
  polys.filter(poly => pointInPolygon(poly, p)).length % 2 === 1

/** Even-odd point-in-path test (handles outer islands and inner holes). */
export const containsPoint = (path: VectorPath, p: Point): boolean =>
  insideEvenOdd(
    path.contours.map(c => sampleContour(c)),
    p,
  )

/** Minimum distance from `p` to any edge of the closed polygon `pts`. */
export const distanceToPolygon = (pts: readonly Point[], p: Point): number =>
  pts.reduce(
    (best, a, i) => Math.min(best, distToSegment(p, a, pts[(i + 1) % pts.length]!)),
    Number.POSITIVE_INFINITY,
  )

const samplePolygons = (path: VectorPath, samplesPerCubic: number): Point[][] =>
  path.contours.map(c => sampleContour(c, samplesPerCubic)).filter(pts => pts.length >= 3)

/** Whether loop `i` is nested inside an even number of the other loops (an outer island, not a hole). */
export const isOuterLoop = (loops: readonly (readonly Point[])[], i: number): boolean => {
  const probe = loops[i]![0]!
  return loops.filter((loop, j) => j !== i && pointInPolygon(loop, probe)).length % 2 === 0
}

/** Counts top-level outer loops. */
export function outerLoopCount(path: VectorPath): number {
  const loops = samplePolygons(path, 8)
  return loops.filter((_, i) => isOuterLoop(loops, i)).length
}

/** Minimum corner angle (degrees, 0..180) of a contour.
 *
 * Evaluates tangent continuity at segment joins, so smooth cubic curves report ~180° while acute spikes (narrow star
 * tips, sharp corners) report their true angle.
 */
export function minCornerAngleDeg(contour: VectorContour): number {
  const segs = contour.segments
  const n = segs.length
  if (n < 2) return 180
  const startOf = (i: number) => (i === 0 ? contour.start : segs[i - 1]!.to)
  let minAngle = 180
  for (let i = 0; i < n; i++) {
    const prev = (i + n - 1) % n
    const incoming = endTangent(startOf(prev), segs[prev]!)
    const outgoing = startTangent(startOf(i), segs[i]!)
    if (!incoming || !outgoing) continue
    // Interior angle between the backward incoming edge and the forward outgoing edge.
    const dot = Math.max(-1, Math.min(1, -incoming.x * outgoing.x - incoming.y * outgoing.y))
    minAngle = Math.min(minAngle, Math.acos(dot) * (180 / Math.PI))
  }
  return minAngle
}

/** Checks whether a rotated frame stays strictly inside `path` with at least `safeMarginMm` clearance. */
export function isFrameInsideSafe(path: VectorPath, frame: Placement, safeMarginMm: number, epsilon = 0.05): boolean {
  const polys = samplePolygons(path, 10)
  if (polys.length === 0) return true
  const corners = Placement.corners(frame)
  const midpoints = corners.map((a, i) => {
    const b = corners[(i + 1) % 4]!
    return { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 }
  })
  const required = Math.max(0, safeMarginMm - epsilon)
  return [...corners, ...midpoints, Placement.center(frame)].every(
    p => insideEvenOdd(polys, p) && polys.every(poly => distanceToPolygon(poly, p) >= required),
  )
}

/** Offsets every contour of `path` inward by `insetMm` (white / special-ink underprint choke); contours that collapse
 * are dropped.
 */
export function insetPath(path: VectorPath, insetMm: number): VectorPath {
  if (insetMm <= 1e-4) return path
  return VectorPath.make(path.contours.flatMap(c => insetContour(c, insetMm) ?? []))
}

/** Offsets a single closed contour inward by `insetMm` using miter-clamped edge normals; `undefined` when nothing
 * sensible is left.
 */
export function insetContour(contour: VectorContour, insetMm: number): VectorContour | undefined {
  if (insetMm <= 1e-4) return contour
  // Without consecutive near-identical vertices, so edge normals are well-defined.
  const verts: Point[] = []
  for (const p of sampleContour(contour, 16)) if (!verts.length || dist(verts.at(-1)!, p) >= 1e-4) verts.push(p)
  const cleaned = withoutClosingPoint(verts)
  const n = cleaned.length
  const before = 2 * signedArea(cleaned)
  if (n < 3 || Math.abs(before) < 1e-4) return undefined

  // In Y-down mm coordinates a positive area is clockwise → the inward normal of (dx, dy) is (-dy, dx)/len.
  const sign = before > 0 ? 1 : -1
  const normals = cleaned.map((a, i) => {
    const b = cleaned[(i + 1) % n]!
    const len = dist(a, b)
    return len <= 1e-6 ? { x: 0, y: 0 } : { x: (-sign * (b.y - a.y)) / len, y: (sign * (b.x - a.x)) / len }
  })
  const maxMiter = insetMm * 2.5
  const shifted = cleaned.map((p, i) => {
    const n1 = normals[(i + n - 1) % n]!
    const n2 = normals[i]!
    const bisector = unitVec(n1.x + n2.x, n1.y + n2.y)
    if (!bisector) return pt(p.x + n2.x * insetMm, p.y + n2.y * insetMm)
    const cos = Math.max(0.25, n1.x * bisector.x + n1.y * bisector.y)
    const d = Math.min(maxMiter, insetMm / cos)
    return pt(p.x + bisector.x * d, p.y + bisector.y * d)
  })

  // Drop it when the inset collapsed, inverted, or flipped edge directions past the centre.
  const after = 2 * signedArea(shifted)
  const reversedEdges = cleaned.filter((p, i) => {
    const next = (i + 1) % n
    const dot =
      (cleaned[next]!.x - p.x) * (shifted[next]!.x - shifted[i]!.x) +
      (cleaned[next]!.y - p.y) * (shifted[next]!.y - shifted[i]!.y)
    return dot <= 0
  }).length
  const collapsed = after * before <= 0 || Math.abs(after) >= Math.abs(before) || Math.abs(after) < 1e-2
  return collapsed || reversedEdges > Math.floor(n / 2) ? undefined : polygonContour(shifted)
}

const unitVec = (dx: number, dy: number): Point | undefined => {
  const len = Math.hypot(dx, dy)
  return len <= 1e-6 ? undefined : { x: dx / len, y: dy / len }
}

/** The direction leaving `start`; control points coinciding with it are skipped. */
const startTangent = (start: Point, seg: PathSegment): Point | undefined => {
  const controls = seg._tag === 'LineTo' ? [] : [seg.c1, seg.c2]
  const target = controls.find(c => dist(start, c) > 1e-5) ?? seg.to
  return unitVec(target.x - start.x, target.y - start.y)
}

/** The direction arriving at the end of `seg`. */
const endTangent = (start: Point, seg: PathSegment): Point | undefined => {
  const controls = seg._tag === 'LineTo' ? [] : [seg.c2, seg.c1]
  const from = controls.find(c => dist(c, seg.to) > 1e-5) ?? start
  return unitVec(seg.to.x - from.x, seg.to.y - from.y)
}

const dist = (a: Point, b: Point): number => Math.hypot(a.x - b.x, a.y - b.y)

const distToSegment = (p: Point, a: Point, b: Point): number => {
  const dx = b.x - a.x
  const dy = b.y - a.y
  const l2 = dx * dx + dy * dy
  if (l2 <= 1e-12) return dist(p, a)
  const t = Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / l2))
  return Math.hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
}
