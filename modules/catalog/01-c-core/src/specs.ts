import {
  Dimension2D,
  Dimension3D,
  NonNegativeMm,
  PositiveMm,
  Quantity,
  tagged,
  VersionCount,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

export const Orientation = z.enum(['Portrait', 'Landscape'])
export type Orientation = z.infer<typeof Orientation>

const foldType = z.enum(['Half', 'Tri', 'Gate', 'Accordion', 'ZFold', 'RollFold', 'FrenchFold', 'CrossFold'])
export type FoldType = z.infer<typeof foldType>

const PANELS: Record<FoldType, readonly [columns: number, rows: number]> = {
  Half: [2, 1],
  Tri: [3, 1],
  Gate: [3, 1],
  Accordion: [3, 1],
  ZFold: [3, 1],
  RollFold: [3, 1],
  FrenchFold: [2, 2],
  CrossFold: [2, 2],
}
export const FoldType = Object.assign(foldType, {
  /** Number of panels along width and height when unfolded into a flat sheet. */
  panelLayout: (f: FoldType): readonly [columns: number, rows: number] => PANELS[f],
})

export const BindingMethod = z.enum(['SaddleStitch', 'PerfectBinding', 'SpiralBinding', 'WireOBinding', 'CaseBinding'])
export type BindingMethod = z.infer<typeof BindingMethod>

const productDimensions = tagged(
  /** Flat sheet or wide-format print (business cards, flyers, banners, roll-up film). */
  variant('Flat2D', { size: Dimension2D }),
  /** Folded piece: `finishedSize` is the folded size, the flat size follows from `FoldType.panelLayout`. */
  variant('Folded2D', { finishedSize: Dimension2D, foldType: FoldType }),
  /** 3D packaging box with an optional exact custom dieline flat size. */
  variant('Box3D', { box: Dimension3D, customBlankSize: Dimension2D.optional() }),
  /** Circular item (round stickers, pin badges). */
  variant('Circular', { diameter: PositiveMm }),
  /** Discrete promotional item with a defined print area (T-shirt, mug, tote bag). */
  variant('PrintArea', { area: Dimension2D, variantLabel: z.string().optional() }),
)
/** Explicit physical dimension semantics per product archetype. */
export type ProductDimensions = z.infer<typeof productDimensions>
export const ProductDimensions = Object.assign(productDimensions, {
  finishedBoundingBox: (d: ProductDimensions): Dimension2D => {
    switch (d._tag) {
      case 'Flat2D':
        return d.size
      case 'Folded2D':
        return d.finishedSize
      case 'Box3D':
        return d.customBlankSize ?? Dimension3D.approximateBlank2D(d.box)
      case 'Circular':
        return { width: d.diameter, height: d.diameter }
      case 'PrintArea':
        return d.area
    }
  },
  foldTypeOpt: (d: ProductDimensions): FoldType | undefined => (d._tag === 'Folded2D' ? d.foldType : undefined),
})

export const BindingSpec = z.object({
  method: BindingMethod,
  totalPages: z.int(),
  selfCover: z.boolean().default(false),
})
export type BindingSpec = z.infer<typeof BindingSpec>

export const DeliveryFormat = tagged(
  variant('CutSingles'),
  variant('KissCutSheets'),
  variant('RollLabels', { coreDiameterMm: z.int(), unwindDirection: z.int() }),
  variant('PackedUnits'),
)
export type DeliveryFormat = z.infer<typeof DeliveryFormat>

/** Typed physical specifications of a product (no fulfilment or speed fields here). */
export const ProductSpecs = z.object({
  dimensions: ProductDimensions,
  quantity: Quantity,
  versionCount: VersionCount.default(VersionCount.single),
  orientation: Orientation.optional(),
  bleed: NonNegativeMm.optional(),
  binding: BindingSpec.optional(),
  deliveryFormat: DeliveryFormat.default({ _tag: 'CutSingles' }),
})
export type ProductSpecs = z.infer<typeof ProductSpecs>
