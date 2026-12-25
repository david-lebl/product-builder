import { absurd, list, tagged, variant } from '@mpb/shared'
import { z } from 'zod'
import { Point, Rect } from './geometry.ts'
import { ElementId } from './ids.ts'
import { DesignColor } from './paint.ts'

export const BindingEdge = z.enum(['Top', 'Left', 'Right', 'Bottom'])
export type BindingEdge = z.infer<typeof BindingEdge>

/** A no-content strip reserved for wire-o / spiral binding holes. */
export const BindingGuide = z.object({ edge: BindingEdge, depthMm: z.number() })
export type BindingGuide = z.infer<typeof BindingGuide>

// ── Die-cut / kiss-cut geometry ─────────────────────────────────────────────

/** One segment of a closed vector contour in mm (trim-box coordinates). */
const pathSegment = tagged(variant('LineTo', { to: Point }), variant('CubicTo', { c1: Point, c2: Point, to: Point }))
export type PathSegment = z.infer<typeof pathSegment>
export const PathSegment = Object.assign(pathSegment, {
  LineTo: (to: Point): PathSegment => ({ _tag: 'LineTo', to }),
  CubicTo: (c1: Point, c2: Point, to: Point): PathSegment => ({ _tag: 'CubicTo', c1, c2, to }),
})

/** A single closed vector loop (outer cut contour or inner cutout hole) starting at `start` and closing back to it. */
const vectorContour = z.object({ start: Point, segments: list(pathSegment) })
export type VectorContour = z.infer<typeof vectorContour>
export const VectorContour = Object.assign(vectorContour, {
  make: (start: Point, segments: PathSegment[]): VectorContour => ({ start, segments }),
  isEmpty: (c: VectorContour): boolean => c.segments.length === 0,
})

/** One or more closed vector contours in mm (trim-box coordinates). */
const vectorPath = z.object({ contours: list(vectorContour) })
export type VectorPath = z.infer<typeof vectorPath>
export const VectorPath = Object.assign(vectorPath, {
  empty: { contours: [] } as VectorPath,
  make: (contours: VectorContour[]): VectorPath => ({ contours }),
  isEmpty: (p: VectorPath): boolean => p.contours.every(VectorContour.isEmpty),
  segmentCount: (p: VectorPath): number => p.contours.reduce((n, c) => n + c.segments.length, 0),
})

/** `ThruCut` (die-cut) cuts through face stock and backing liner into the custom shape; `KissCut` cuts only the face
 * film, leaving a rectangular backing liner intact.
 */
export const CutKind = z.enum(['ThruCut', 'KissCut'])
export type CutKind = z.infer<typeof CutKind>

const contourSource = tagged(
  /** Trace the union of all visible elements on the page. */
  variant('WholePage'),
  /** Trace a single image or graphic element on the page. */
  variant('Element', { elementId: ElementId }),
)
export type ContourSource = z.infer<typeof contourSource>
export const ContourSource = Object.assign(contourSource, {
  WholePage: { _tag: 'WholePage' } as ContourSource,
  Element: (elementId: ElementId): ContourSource => ({ _tag: 'Element', elementId }),
})

const borderFill = tagged(
  /** Bare substrate shows inside the cut border (white vinyl, clear, holographic, etc.). */
  variant('Material'),
  /** Solid colour fills the area inside the cut contour behind artwork. */
  variant('Solid', { color: DesignColor }),
  /** Artwork runs full-bleed past the cut line into the bleed zone. */
  variant('FullBleed'),
)
export type BorderFill = z.infer<typeof borderFill>
export const BorderFill = Object.assign(borderFill, {
  Material: { _tag: 'Material' } as BorderFill,
  Solid: (color: DesignColor): BorderFill => ({ _tag: 'Solid', color }),
  FullBleed: { _tag: 'FullBleed' } as BorderFill,
})

const autoContour = variant('AutoContour', {
  source: contourSource.default(ContourSource.WholePage),
  offsetMm: z.number().default(2.5),
  smoothingMm: z.number().default(0.25),
  bridgeGapsMm: z.number().default(2),
  includeHoles: z.boolean().default(false),
  cachedPath: vectorPath.default(VectorPath.empty),
})
export type AutoContour = z.infer<typeof autoContour>
const defaultAutoContour = autoContour.parse({ _tag: 'AutoContour' })

const cutShape = tagged(
  variant('Rectangle', { cornerRadiusMm: z.number().default(0) }),
  variant('Ellipse'),
  variant('Pill'),
  variant('Polygon', { sides: z.int().default(6), cornerRadiusMm: z.number().default(0) }),
  variant('Star', { points: z.int().default(5), innerRatio: z.number().default(0.5) }),
  variant('Heart'),
  variant('Arch'),
  variant('ScallopedBadge', { scallops: z.int().default(12) }),
  /** Auto-traced contour around transparent artwork. `cachedPath` stores the computed Bézier path in mm so every
   * renderer reproduces the approved cut line without re-tracing pixels.
   */
  autoContour,
)
export type CutShape = z.infer<typeof cutShape>
export const CutShape = Object.assign(cutShape, {
  Rectangle: (cornerRadiusMm = 0): CutShape => ({ _tag: 'Rectangle', cornerRadiusMm }),
  Ellipse: { _tag: 'Ellipse' } as CutShape,
  Pill: { _tag: 'Pill' } as CutShape,
  Polygon: (sides = 6, cornerRadiusMm = 0): CutShape => ({ _tag: 'Polygon', sides, cornerRadiusMm }),
  Star: (points = 5, innerRatio = 0.5): CutShape => ({ _tag: 'Star', points, innerRatio }),
  Heart: { _tag: 'Heart' } as CutShape,
  Arch: { _tag: 'Arch' } as CutShape,
  ScallopedBadge: (scallops = 12): CutShape => ({ _tag: 'ScallopedBadge', scallops }),
  AutoContour: (rest: Partial<Omit<AutoContour, '_tag'>> = {}): AutoContour => ({ ...defaultAutoContour, ...rest }),
})

/** Die-cut / kiss-cut specification for shaped products (stickers, labels, tags). */
const cutSpec = z.object({
  kind: CutKind.default('ThruCut'),
  shape: cutShape.default(CutShape.Rectangle()),
  borderFill: borderFill.default(BorderFill.Material),
  backingPaddingMm: z.number().default(4),
})
export type CutSpec = z.infer<typeof cutSpec>
const defaultCutSpec = cutSpec.parse({})
export const CutSpec = Object.assign(cutSpec, {
  make: (spec: Partial<CutSpec> = {}): CutSpec => ({ ...defaultCutSpec, ...spec }),
})

// ── Page geometry ───────────────────────────────────────────────────────────

/** Physical page geometry of the product being designed. */
const designFormat = z.object({
  trimWidthMm: z.number(),
  trimHeightMm: z.number(),
  bleedMm: z.number().default(3),
  safeMarginMm: z.number().default(4),
  binding: BindingGuide.optional(),
  cut: cutSpec.optional(),
})
export type DesignFormat = z.infer<typeof designFormat>
const trimBox = (f: DesignFormat): Rect => Rect.make(0, 0, f.trimWidthMm, f.trimHeightMm)
export const DesignFormat = Object.assign(designFormat, {
  make: (
    trimWidthMm: number,
    trimHeightMm: number,
    rest: Partial<Omit<DesignFormat, 'trimWidthMm' | 'trimHeightMm'>> = {},
  ): DesignFormat => ({ trimWidthMm, trimHeightMm, bleedMm: 3, safeMarginMm: 4, ...rest }),
  trimBox,
  bleedBox: (f: DesignFormat): Rect =>
    Rect.make(0 - f.bleedMm, 0 - f.bleedMm, f.trimWidthMm + 2 * f.bleedMm, f.trimHeightMm + 2 * f.bleedMm),
  /** The trim box without the safe margin and the binding strip. */
  safeBox: (f: DesignFormat): Rect => {
    const base = Rect.inset(trimBox(f), f.safeMarginMm)
    if (!f.binding) return base
    const extra = Math.max(0, f.binding.depthMm - f.safeMarginMm)
    const height = Math.max(0, base.height - extra)
    const width = Math.max(0, base.width - extra)
    switch (f.binding.edge) {
      case 'Top':
        return { ...base, y: base.y + extra, height }
      case 'Bottom':
        return { ...base, height }
      case 'Left':
        return { ...base, x: base.x + extra, width }
      case 'Right':
        return { ...base, width }
      default:
        return absurd(f.binding.edge)
    }
  },
  bindingZone: (f: DesignFormat): Rect | undefined => {
    if (!f.binding) return undefined
    const { edge, depthMm: depth } = f.binding
    // `0 - b`: a product without bleed must not produce `-0`, which is not deep-equal to 0.
    const b = f.bleedMm
    switch (edge) {
      case 'Top':
        return Rect.make(0 - b, 0 - b, f.trimWidthMm + 2 * b, depth + b)
      case 'Bottom':
        return Rect.make(0 - b, f.trimHeightMm - depth, f.trimWidthMm + 2 * b, depth + b)
      case 'Left':
        return Rect.make(0 - b, 0 - b, depth + b, f.trimHeightMm + 2 * b)
      case 'Right':
        return Rect.make(f.trimWidthMm - depth, 0 - b, depth + b, f.trimHeightMm + 2 * b)
      default:
        return absurd(edge)
    }
  },
  isLandscape: (f: DesignFormat): boolean => f.trimWidthMm > f.trimHeightMm,
})

/** Allowed page count of the product (`step` = 2 for sheets of front+back, 4 for saddle stitch). */
const pagePolicy = z.object({ minPages: z.int(), maxPages: z.int(), step: z.int().default(1) })
export type PagePolicy = z.infer<typeof pagePolicy>
const step = (p: PagePolicy) => Math.max(1, p.step)
const allows = (p: PagePolicy, count: number): boolean =>
  count >= p.minPages && count <= p.maxPages && (count - p.minPages) % step(p) === 0
export const PagePolicy = Object.assign(pagePolicy, {
  make: (minPages: number, maxPages: number, step = 1): PagePolicy => ({ minPages, maxPages, step }),
  isFixed: (p: PagePolicy): boolean => p.minPages === p.maxPages,
  allows,
  canAdd: (p: PagePolicy, count: number): boolean => allows(p, count + step(p)),
  canRemove: (p: PagePolicy, count: number): boolean => allows(p, count - step(p)),
})
