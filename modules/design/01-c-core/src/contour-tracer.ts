import * as CutGeometry from './cut-geometry.ts'
import { PathSegment, VectorContour, VectorPath } from './format.ts'
import type { Point, Rect } from './geometry.ts'

/** Automatic die-cut contour tracer (no dependencies, browser and server).
 *
 * Pipeline:
 *   1. Threshold alpha into a padded foreground mask (so offset borders never clip at image edges).
 *   2. Exact 2D Euclidean distance transform (Felzenszwalb & Huttenlocher, O(W·H)) for rounded offsets.
 *   3. Optional morphological closing (`bridgeGapsMm`) to merge detached letters/islands into one sticker.
 *   4. Marching squares iso-contouring with sub-pixel interpolation and saddle disambiguation.
 *   5. Nesting classification (outer islands vs. inner holes) + small-speck filtering.
 *   6. Closed-loop Ramer–Douglas–Peucker simplification + corner-preserving Catmull–Rom cubic Bézier fit.
 */

/** Alpha raster mask mapped onto physical page space (mm, trim-box origin). */
export type AlphaMask = {
  width: number
  height: number
  /** Row-major alpha values (0..255) of length `width * height`. */
  alpha: Uint8Array | Uint8ClampedArray
  /** Physical rectangle covered by this mask in mm (trim-box coordinates). */
  boundsMm: Rect
}

export type TraceOptions = {
  /** Outward offset around opaque artwork (mm). */
  offsetMm: number
  /** Simplification tolerance (mm) — higher values produce fewer, smoother curve segments. */
  smoothingMm: number
  /** Morphological closing radius (mm) used to bridge narrow gaps and merge nearby islands/letters. */
  bridgeGapsMm: number
  /** Whether to retain interior cutout holes (usually `false` for stickers). */
  includeHoles: boolean
  /** Minimum alpha (0..255) considered opaque foreground. */
  alphaThreshold: number
  /** Minimum enclosed loop area (mm²) kept; smaller noise specks are discarded. */
  minLoopAreaMm2: number
}
const defaults: TraceOptions = {
  offsetMm: 2.5,
  smoothingMm: 0.25,
  bridgeGapsMm: 2,
  includeHoles: false,
  alphaThreshold: 16,
  minLoopAreaMm2: 2,
}

export type TraceResult = {
  path: VectorPath
  /** Number of top-level outer loops (1 = single contiguous sticker; > 1 = disconnected pieces). */
  islandCount: number
  /** Number of retained inner cutout holes. */
  holeCount: number
  /** `true` when the source mask contained transparent pixels (not a solid opaque rectangle). */
  hasTransparency: boolean
}

/** Precomputed padded distance field of a raster mask. Caching it lets the editor update the border-width slider
 * interactively without recomputing the distance transform on every drag event.
 */
export type CachedDistanceField = {
  paddedWidth: number
  paddedHeight: number
  padPx: number
  pxPerMmX: number
  pxPerMmY: number
  boundsMm: Rect
  distToForeground: Float64Array
  hasOpaque: boolean
  hasTransparency: boolean
}

const FAR = 1e18

/** One-shot trace from an [[AlphaMask]] to a smooth cubic-Bézier path. */
export function trace(mask: AlphaMask, options: Partial<TraceOptions> = {}): TraceResult {
  const opts = { ...defaults, ...options }
  const maxPadMm = Math.max(0, opts.offsetMm) + Math.max(0, opts.bridgeGapsMm)
  return traceFromField(buildDistanceField(mask, maxPadMm, opts.alphaThreshold), opts)
}

/** Builds a reusable padded distance field supporting offsets up to `maxExpandMm`. */
export function buildDistanceField(mask: AlphaMask, maxExpandMm = 12, alphaThreshold = 16): CachedDistanceField {
  const { width: w, height: h, alpha, boundsMm } = mask
  if (w <= 0 || h <= 0 || alpha.length < w * h || boundsMm.width <= 0 || boundsMm.height <= 0)
    return {
      paddedWidth: 0,
      paddedHeight: 0,
      padPx: 0,
      pxPerMmX: 1,
      pxPerMmY: 1,
      boundsMm,
      distToForeground: new Float64Array(),
      hasOpaque: false,
      hasTransparency: false,
    }
  const pxPerMmX = w / boundsMm.width
  const pxPerMmY = h / boundsMm.height
  const padPx = Math.ceil(Math.max(0, maxExpandMm) * Math.max(pxPerMmX, pxPerMmY)) + 3
  const paddedWidth = w + 2 * padPx
  const paddedHeight = h + 2 * padPx
  const foreground = new Uint8Array(paddedWidth * paddedHeight)
  let opaque = 0
  for (let y = 0; y < h; y++) {
    const row = (y + padPx) * paddedWidth + padPx
    for (let x = 0; x < w; x++)
      if (alpha[y * w + x]! >= alphaThreshold) {
        foreground[row + x] = 1
        opaque++
      }
  }
  return {
    paddedWidth,
    paddedHeight,
    padPx,
    pxPerMmX,
    pxPerMmY,
    boundsMm,
    distToForeground:
      opaque > 0
        ? distanceTransform(foreground, paddedWidth, paddedHeight)
        : new Float64Array(foreground.length).fill(FAR),
    hasOpaque: opaque > 0,
    hasTransparency: opaque < w * h,
  }
}

/** Traces contours from a precomputed [[CachedDistanceField]]. */
export function traceFromField(field: CachedDistanceField, options: Partial<TraceOptions> = {}): TraceResult {
  const opts = { ...defaults, ...options }
  const { paddedWidth: w, paddedHeight: h, hasTransparency } = field
  if (!field.hasOpaque || w <= 1 || h <= 1)
    return { path: VectorPath.empty, islandCount: 0, holeCount: 0, hasTransparency }

  // Pixel-centre coordinates back to mm (trim-box origin), without small noise loops.
  const minArea = Math.max(0, opts.minLoopAreaMm2)
  const loops = marchingSquares(stickerField(field, opts), w, h)
    .map(loop =>
      loop.map(p => ({
        x: field.boundsMm.x + (p.x - field.padPx + 0.5) / field.pxPerMmX,
        y: field.boundsMm.y + (p.y - field.padPx + 0.5) / field.pxPerMmY,
      })),
    )
    .filter(pts => Math.abs(CutGeometry.signedArea(pts)) >= minArea)

  const outers = loops.filter((_, i) => CutGeometry.isOuterLoop(loops, i))
  const holes = opts.includeHoles ? loops.filter((_, i) => !CutGeometry.isOuterLoop(loops, i)) : []
  const eps = Math.max(0.04, opts.smoothingMm)
  return {
    path: VectorPath.make(
      [...outers, ...holes]
        .map(pts => fitSmoothContour(simplifyClosedRdp(pts, eps)))
        .filter(c => !VectorContour.isEmpty(c)),
    ),
    islandCount: outers.length,
    holeCount: holes.length,
    hasTransparency,
  }
}

/** Signed scalar field of the target sticker contour: positive inside, negative outside. */
function stickerField(field: CachedDistanceField, opts: TraceOptions): Float64Array {
  const { paddedWidth: w, paddedHeight: h, distToForeground } = field
  const pxPerMm = (field.pxPerMmX + field.pxPerMmY) / 2
  const offsetPx = Math.max(0, opts.offsetMm) * pxPerMm
  const bridgePx = Math.max(0, opts.bridgeGapsMm) * pxPerMm
  let scalar: Float64Array
  if (bridgePx >= 1) {
    // Closing: expand by offset + bridge, then shrink by bridge (distance to the background of the expansion).
    const background = Uint8Array.from(distToForeground, d => (d <= offsetPx + bridgePx ? 0 : 1))
    scalar = distanceTransform(background, w, h).map(d => d - bridgePx)
  } else {
    // Half a pixel more, so that at offset 0 opaque pixel centres sit cleanly inside.
    scalar = distToForeground.map(d => offsetPx + 0.5 - d)
  }
  // A strictly negative outer border closes every contour.
  for (let x = 0; x < w; x++) scalar[x] = scalar[(h - 1) * w + x] = -1
  for (let y = 0; y < h; y++) scalar[y * w] = scalar[y * w + w - 1] = -1
  return scalar
}

// ── 2D Euclidean distance transform (Felzenszwalb & Huttenlocher) ───────────

/** Exact squared distance transform in 1D (O(n)) of `f` into `d`; `v` and `z` are scratch buffers. */
function transform1d(f: Float64Array, n: number, d: Float64Array, v: Int32Array, z: Float64Array): void {
  let k = 0
  v[0] = 0
  z[0] = Number.NEGATIVE_INFINITY
  z[1] = Number.POSITIVE_INFINITY
  for (let q = 1; q < n; q++) {
    const intersection = () => {
      const p = v[k]!
      return (f[q]! + q * q - (f[p]! + p * p)) / (2 * (q - p))
    }
    let s = intersection()
    while (k > 0 && s <= z[k]!) {
      k--
      s = intersection()
    }
    k++
    v[k] = q
    z[k] = s
    z[k + 1] = Number.POSITIVE_INFINITY
  }
  k = 0
  for (let q = 0; q < n; q++) {
    while (z[k + 1]! < q) k++
    const diff = q - v[k]!
    d[q] = diff * diff + f[v[k]!]!
  }
}

/** Exact Euclidean distance of every pixel to the nearest non-zero pixel of `mask`. */
export function distanceTransform(mask: Uint8Array, w: number, h: number): Float64Array {
  const grid = Float64Array.from(mask, m => (m ? 0 : FAR))
  const size = Math.max(w, h)
  const f = new Float64Array(size)
  const d = new Float64Array(size)
  const v = new Int32Array(size)
  const z = new Float64Array(size + 1)
  for (let x = 0; x < w; x++) {
    for (let y = 0; y < h; y++) f[y] = grid[y * w + x]!
    transform1d(f, h, d, v, z)
    for (let y = 0; y < h; y++) grid[y * w + x] = d[y]!
  }
  for (let row = 0; row < w * h; row += w) {
    for (let x = 0; x < w; x++) f[x] = grid[row + x]!
    transform1d(f, w, d, v, z)
    for (let x = 0; x < w; x++) grid[row + x] = Math.sqrt(Math.max(0, d[x]!))
  }
  return grid
}

// ── Marching squares ────────────────────────────────────────────────────────

type Segment = readonly [from: Point, to: Point]
type Edge = 'top' | 'right' | 'bottom' | 'left'

/** Directed cell segments by corner code (TL 8, TR 4, BR 2, BL 1), keeping the inside on the right (clockwise). */
const CELLS: Record<number, readonly (readonly [Edge, Edge])[]> = {
  1: [['bottom', 'left']],
  2: [['right', 'bottom']],
  3: [['right', 'left']],
  4: [['top', 'right']],
  6: [['top', 'bottom']],
  7: [['top', 'left']],
  8: [['left', 'top']],
  9: [['bottom', 'top']],
  11: [['right', 'top']],
  12: [['left', 'right']],
  13: [['bottom', 'right']],
  14: [['left', 'bottom']],
}
/** Saddles, by whether the cell centre is inside. */
const SADDLES: Record<number, { inside: readonly [Edge, Edge][]; outside: readonly [Edge, Edge][] }> = {
  5: {
    inside: [
      ['top', 'left'],
      ['bottom', 'right'],
    ],
    outside: [
      ['top', 'right'],
      ['bottom', 'left'],
    ],
  },
  10: {
    inside: [
      ['left', 'bottom'],
      ['right', 'top'],
    ],
    outside: [
      ['left', 'top'],
      ['right', 'bottom'],
    ],
  },
}

/** Extracts closed iso-0 contours from `scalar` (positive = inside). */
function marchingSquares(scalar: Float64Array, w: number, h: number): Point[][] {
  const segments: Segment[] = []
  for (let y = 0; y < h - 1; y++)
    for (let x = 0; x < w - 1; x++) {
      const tl = scalar[y * w + x]!
      const tr = scalar[y * w + x + 1]!
      const br = scalar[(y + 1) * w + x + 1]!
      const bl = scalar[(y + 1) * w + x]!
      const code = (tl >= 0 ? 8 : 0) | (tr >= 0 ? 4 : 0) | (br >= 0 ? 2 : 0) | (bl >= 0 ? 1 : 0)
      if (code === 0 || code === 15) continue
      const crossing = (edge: Edge): Point => {
        switch (edge) {
          case 'top':
            return { x: x + zeroAt(tl, tr), y }
          case 'right':
            return { x: x + 1, y: y + zeroAt(tr, br) }
          case 'bottom':
            return { x: x + 1 - zeroAt(br, bl), y: y + 1 }
          case 'left':
            return { x, y: y + 1 - zeroAt(bl, tl) }
        }
      }
      const saddle = SADDLES[code]
      const cell = saddle ? saddle[(tl + tr + br + bl) / 4 >= 0 ? 'inside' : 'outside'] : CELLS[code]!
      for (const [from, to] of cell) segments.push([crossing(from), crossing(to)])
    }
  return stitchSegments(segments)
}

/** Where the line from `v0` (at 0) to `v1` (at 1) crosses zero. */
const zeroAt = (v0: number, v1: number): number => {
  const denom = v0 - v1
  return Math.abs(denom) < 1e-12 ? 0.5 : Math.max(0, Math.min(1, v0 / denom))
}

const quantKey = (p: Point): string => `${Math.round(p.x * 10000)},${Math.round(p.y * 10000)}`

/** Joins directed segments end-to-start into loops of at least three points. */
function stitchSegments(segments: readonly Segment[]): Point[][] {
  const outgoing = new Map<string, number[]>()
  segments.forEach(([from], i) => {
    const key = quantKey(from)
    const at = outgoing.get(key)
    if (at) at.push(i)
    else outgoing.set(key, [i])
  })
  const used = new Uint8Array(segments.length)
  const loops: Point[][] = []
  for (let first = 0; first < segments.length; first++) {
    if (used[first]) continue
    const start = quantKey(segments[first]![0])
    const loop: Point[] = []
    let cur: number | undefined = first
    while (cur !== undefined) {
      used[cur] = 1
      const [from, to]: Segment = segments[cur]!
      loop.push(from)
      const next = quantKey(to)
      cur = next === start ? undefined : outgoing.get(next)?.find(i => !used[i])
    }
    if (loop.length >= 3) loops.push(loop)
  }
  return loops
}

// ── Simplification & cubic Bézier fitting ───────────────────────────────────

/** Closed-loop Ramer–Douglas–Peucker simplification. */
export function simplifyClosedRdp(pts: Point[], epsilon: number): Point[] {
  const n = pts.length
  if (n <= 4) return pts
  // Split at the vertex farthest from the first, so the seam is an extreme point, not an arbitrary pixel edge.
  const first = pts[0]!
  let far = 1
  let maxD2 = -1
  for (let i = 1; i < n; i++) {
    const d2 = (pts[i]!.x - first.x) ** 2 + (pts[i]!.y - first.y) ** 2
    if (d2 > maxD2) {
      maxD2 = d2
      far = i
    }
  }
  const half1 = rdpOpen(pts.slice(0, far + 1), epsilon)
  const half2 = rdpOpen([...pts.slice(far), first], epsilon)
  const merged = [...half1.slice(0, -1), ...half2.slice(0, -1)]
  return merged.length >= 3 ? merged : pts.slice(0, 3)
}

function rdpOpen(pts: Point[], epsilon: number): Point[] {
  if (pts.length <= 2) return pts
  const a = pts[0]!
  const b = pts.at(-1)!
  let idx = 0
  let maxD = -1
  for (let i = 1; i < pts.length - 1; i++) {
    const d = perpendicularDistance(pts[i]!, a, b)
    if (d > maxD) {
      maxD = d
      idx = i
    }
  }
  if (maxD <= epsilon) return [a, b]
  return [...rdpOpen(pts.slice(0, idx + 1), epsilon).slice(0, -1), ...rdpOpen(pts.slice(idx), epsilon)]
}

const perpendicularDistance = (p: Point, a: Point, b: Point): number => {
  const dx = b.x - a.x
  const dy = b.y - a.y
  const l2 = dx * dx + dy * dy
  return l2 <= 1e-12
    ? Math.hypot(p.x - a.x, p.y - a.y)
    : Math.abs(dy * p.x - dx * p.y + b.x * a.y - b.y * a.x) / Math.sqrt(l2)
}

/** Converts a simplified closed polygon into a smooth cubic-Bézier contour.
 *
 * Uses Catmull–Rom tangents clamped to 35% of each edge length to prevent loops or overshoot, while preserving crisp
 * corners (turn angle ≥ `sharpTurnDeg`) as clean `LineTo` joins.
 */
export function fitSmoothContour(pts: readonly Point[], sharpTurnDeg = 65): VectorContour {
  const n = pts.length
  if (n < 3) return VectorContour.make({ x: 0, y: 0 }, [])
  const at = (i: number) => pts[(i + n) % n]!
  const delta = (from: Point, to: Point): Point => ({ x: to.x - from.x, y: to.y - from.y })

  const isSharp = pts.map((curr, i) => {
    const v1 = delta(at(i - 1), curr)
    const v2 = delta(curr, at(i + 1))
    const l1 = Math.hypot(v1.x, v1.y)
    const l2 = Math.hypot(v2.x, v2.y)
    if (l1 <= 1e-6 || l2 <= 1e-6) return true
    const cosTurn = Math.max(-1, Math.min(1, (v1.x * v2.x + v1.y * v2.y) / (l1 * l2)))
    return Math.acos(cosTurn) * (180 / Math.PI) >= sharpTurnDeg
  })

  const segments = pts.map((p1, i) => {
    const p2 = at(i + 1)
    const end = CutGeometry.pt(p2.x, p2.y)
    const sharp1 = isSharp[i]
    const sharp2 = isSharp[(i + 1) % n]
    if (sharp1 && sharp2) return PathSegment.LineTo(end)
    const edge = delta(p1, p2)
    const maxHandle = Math.hypot(edge.x, edge.y) * 0.35
    const straight = { x: edge.x / 3, y: edge.y / 3 }
    const t1 = sharp1 ? straight : handle(delta(at(i - 1), p2), maxHandle)
    const t2 = sharp2 ? straight : handle(delta(p1, at(i + 2)), maxHandle)
    return PathSegment.CubicTo(CutGeometry.pt(p1.x + t1.x, p1.y + t1.y), CutGeometry.pt(p2.x - t2.x, p2.y - t2.y), end)
  })
  return VectorContour.make(CutGeometry.pt(pts[0]!.x, pts[0]!.y), segments)
}

/** The Catmull–Rom handle along `chord`, at most `maxLen` long. */
const handle = (chord: Point, maxLen: number): Point => {
  const v = { x: chord.x / 6, y: chord.y / 6 }
  const len = Math.hypot(v.x, v.y)
  return len > maxLen && len > 1e-9 ? { x: (v.x * maxLen) / len, y: (v.y * maxLen) / len } : v
}
