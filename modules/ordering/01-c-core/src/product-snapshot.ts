import {
  CategoryId,
  ComponentKey,
  DecimalSchema,
  Dimension2D,
  Dimension3D,
  FinishId,
  LocalizedString,
  list,
  MaterialId,
  NonNegativeMm,
  PositiveMm,
  PrintingMethodId,
  tagged,
  Version,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

/** Immutable product snapshots. The types mirror the catalog's configuration model so an order line carries the
 * complete production specification without `ordering` depending on `catalog` (translated by the BFFs).
 */

export const FinishSnapshotSide = z.enum(['Front', 'Back', 'Both'])
export type FinishSnapshotSide = z.infer<typeof FinishSnapshotSide>

export const FinishSnapshotFoilColor = z.enum(['Gold', 'Silver', 'Copper', 'RoseGold', 'Holographic'])
export type FinishSnapshotFoilColor = z.infer<typeof FinishSnapshotFoilColor>

export const FinishSnapshotParams = tagged(
  variant('RoundCorners', { cornerCount: z.int(), radiusMm: z.int() }),
  variant('FoilStamping', { color: FinishSnapshotFoilColor }),
  variant('Grommets', { spacingMm: z.int() }),
  variant('Perforation', { pitchMm: z.int() }),
  variant('LinearLength', { lengthMeters: DecimalSchema }),
  variant('Scoring', { creaseCount: z.int() }),
)
export type FinishSnapshotParams = z.infer<typeof FinishSnapshotParams>

/** Frozen finish selection of a component: which finish, on which side, with which settings. */
export const FinishSnapshot = z.object({
  finishId: FinishId,
  name: LocalizedString,
  /** Catalog `FinishType` key (e.g. `Lamination`, `RoundCorners`). */
  finishType: z.string(),
  /** Absent when the finish has no side (e.g. die cut, grommets). */
  side: FinishSnapshotSide.optional(),
  /** Absent when the finish takes no settings. */
  params: FinishSnapshotParams.optional(),
})
export type FinishSnapshot = z.infer<typeof FinishSnapshot>

const process = tagged(
  variant('None'),
  variant('Grayscale'),
  variant('CMYK'),
  variant('ExtendedGamut', { channels: z.int() }),
)
export type SideInkSnapshotProcess = z.infer<typeof process>
export const SideInkSnapshotProcess = Object.assign(process, {
  channelCount: (p: SideInkSnapshotProcess): number => {
    switch (p._tag) {
      case 'None':
        return 0
      case 'Grayscale':
        return 1
      case 'CMYK':
        return 4
      case 'ExtendedGamut':
        return p.channels
    }
  },
})

/** In the catalog's `SpecialInk` order (the notation sorts by it). */
const specialInk = z.enum(['White', 'MetallicGold', 'MetallicSilver', 'ClearSpotVarnish', 'Fluorescent'])
export type SideInkSnapshotSpecialInk = z.infer<typeof specialInk>
const specialInkCodes: Record<SideInkSnapshotSpecialInk, string> = {
  White: 'W',
  MetallicGold: 'Au',
  MetallicSilver: 'Ag',
  ClearSpotVarnish: 'V',
  Fluorescent: 'Fl',
}
export const SideInkSnapshotSpecialInk = Object.assign(specialInk, {
  code: (i: SideInkSnapshotSpecialInk): string => specialInkCodes[i],
})

/** Frozen ink channels of one printed side (mirror of the catalog `SideInk`). Kept structured, not as a notation
 * string, because notations are ambiguous (`4` is CMYK or four spot colours) and a cart line must be re-openable in the
 * configurator exactly as it was configured.
 */
const sideInk = z.object({
  process: SideInkSnapshotProcess,
  spotColors: z.int().default(0),
  specialInks: list(SideInkSnapshotSpecialInk),
})
export type SideInkSnapshot = z.infer<typeof sideInk>
const baseChannels = (s: SideInkSnapshot) => SideInkSnapshotProcess.channelCount(s.process) + Math.max(0, s.spotColors)
const totalChannels = (s: SideInkSnapshot) => baseChannels(s) + s.specialInks.length
const plainSide = (tag: 'None' | 'Grayscale' | 'CMYK'): SideInkSnapshot => ({
  process: { _tag: tag },
  spotColors: 0,
  specialInks: [],
})
export const SideInkSnapshot = Object.assign(sideInk, {
  totalChannels,
  isBlank: (s: SideInkSnapshot): boolean => totalChannels(s) === 0,
  /** Same notation as the catalog `SideInk` (`4`, `4+W`, `1`, `0`). */
  notation: (s: SideInkSnapshot): string =>
    [
      String(baseChannels(s)),
      ...specialInk.options.filter(i => s.specialInks.includes(i)).map(i => specialInkCodes[i]),
    ].join('+'),
  blank: plainSide('None'),
  grayscale: plainSide('Grayscale'),
  cmyk: plainSide('CMYK'),
})

/** Frozen ink configuration of a printed component (mirror of the catalog `InkConfiguration`). */
const ink = z.object({ front: SideInkSnapshot, back: SideInkSnapshot })
export type InkSnapshot = z.infer<typeof ink>
export const InkSnapshot = Object.assign(ink, {
  notation: (i: InkSnapshot): string => `${SideInkSnapshot.notation(i.front)}/${SideInkSnapshot.notation(i.back)}`,
  isDoubleSided: (i: InkSnapshot): boolean => !SideInkSnapshot.isBlank(i.back),
  cmyk4_0: { front: SideInkSnapshot.cmyk, back: SideInkSnapshot.blank } as InkSnapshot,
  cmyk4_4: { front: SideInkSnapshot.cmyk, back: SideInkSnapshot.cmyk } as InkSnapshot,
})

const component = z.object({
  key: ComponentKey,
  materialId: MaterialId,
  materialName: LocalizedString,
  printingMethodId: PrintingMethodId.optional(),
  /** Absent for unprinted components. */
  ink: InkSnapshot.optional(),
  finishes: list(FinishSnapshot),
  flatSize: Dimension2D,
  finishedSize: Dimension2D,
  sheetsUsed: z.int(),
})
export type ComponentSnapshot = z.infer<typeof component>
export const ComponentSnapshot = Object.assign(component, {
  inkNotation: (c: ComponentSnapshot): string | undefined => c.ink && InkSnapshot.notation(c.ink),
  isDoubleSidedPrint: (c: ComponentSnapshot): boolean => c.ink !== undefined && InkSnapshot.isDoubleSided(c.ink),
  /** Whether the customer has to supply artwork for this component. */
  isPrinted: (c: ComponentSnapshot): boolean =>
    c.ink !== undefined && !(SideInkSnapshot.isBlank(c.ink.front) && SideInkSnapshot.isBlank(c.ink.back)),
})

export const ProductSpecSnapshotOrientation = z.enum(['Portrait', 'Landscape'])
export type ProductSpecSnapshotOrientation = z.infer<typeof ProductSpecSnapshotOrientation>

export const ProductSpecSnapshotFoldType = z.enum([
  'Half',
  'Tri',
  'Gate',
  'Accordion',
  'ZFold',
  'RollFold',
  'FrenchFold',
  'CrossFold',
])
export type ProductSpecSnapshotFoldType = z.infer<typeof ProductSpecSnapshotFoldType>

export const ProductSpecSnapshotDimensions = tagged(
  variant('Flat2D', { size: Dimension2D }),
  variant('Folded2D', { finishedSize: Dimension2D, foldType: ProductSpecSnapshotFoldType }),
  variant('Box3D', { box: Dimension3D, customBlankSize: Dimension2D.optional() }),
  variant('Circular', { diameter: PositiveMm }),
  variant('PrintArea', { area: Dimension2D, variantLabel: z.string().optional() }),
)
export type ProductSpecSnapshotDimensions = z.infer<typeof ProductSpecSnapshotDimensions>

export const ProductSpecSnapshotBindingMethod = z.enum([
  'SaddleStitch',
  'PerfectBinding',
  'SpiralBinding',
  'WireOBinding',
  'CaseBinding',
])
export type ProductSpecSnapshotBindingMethod = z.infer<typeof ProductSpecSnapshotBindingMethod>

export const ProductSpecSnapshotBinding = z.object({
  method: ProductSpecSnapshotBindingMethod,
  totalPages: z.int(),
  selfCover: z.boolean(),
})
export type ProductSpecSnapshotBinding = z.infer<typeof ProductSpecSnapshotBinding>

export const ProductSpecSnapshotDeliveryFormat = tagged(
  variant('CutSingles'),
  variant('KissCutSheets'),
  variant('RollLabels', { coreDiameterMm: z.int(), unwindDirection: z.int() }),
  variant('PackedUnits'),
)
export type ProductSpecSnapshotDeliveryFormat = z.infer<typeof ProductSpecSnapshotDeliveryFormat>

/** Frozen physical specification of the ordered product (catalog `ProductSpecs` without quantity / versions, which live
 * on the line itself).
 */
export const ProductSpecSnapshot = z.object({
  dimensions: ProductSpecSnapshotDimensions,
  /** Absent for products without an orientation (e.g. circular, packaging). */
  orientation: ProductSpecSnapshotOrientation.optional(),
  /** Effective bleed: the customer's choice or the default for the printing process, resolved when frozen. */
  bleed: NonNegativeMm,
  /** Absent for unbound products. */
  binding: ProductSpecSnapshotBinding.optional(),
  deliveryFormat: ProductSpecSnapshotDeliveryFormat,
})
export type ProductSpecSnapshot = z.infer<typeof ProductSpecSnapshot>

/** Frozen product specification persisted with an order line. */
const product = z.object({
  categoryId: CategoryId,
  categoryName: LocalizedString,
  catalogVersion: Version,
  /** Never empty. */
  components: z.array(ComponentSnapshot).min(1),
  specs: ProductSpecSnapshot,
  summaryNotes: z.string().optional(),
})
export type ProductSnapshot = z.infer<typeof product>
const componentOf = (p: ProductSnapshot, key: ComponentKey): ComponentSnapshot =>
  p.components.find(c => c.key === key) ?? p.components[0]!
export const ProductSnapshot = Object.assign(product, {
  /** The component with `key`, else the first one. */
  component: componentOf,
  bleed: (p: ProductSnapshot): NonNegativeMm => p.specs.bleed,
  /** Pages the customer's artwork for `key` must have: the bound page count for a booklet body (minus a separate
   * 4-page cover), otherwise one page per printed side.
   */
  expectedArtworkPages: (p: ProductSnapshot, key: ComponentKey): number => {
    const c = componentOf(p, key)
    const { binding } = p.specs
    if (binding && c.key === ComponentKey.Body) return Math.max(1, binding.totalPages - (binding.selfCover ? 0 : 4))
    return ComponentSnapshot.isDoubleSidedPrint(c) ? 2 : 1
  },
})
