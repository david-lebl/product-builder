import {
  Dimension2D,
  Grams,
  LocalizedString,
  list,
  MaterialId,
  NonNegativeMm,
  PaperWeight,
  PositiveMm,
  StockFormatId,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

export const MaterialFamily = z.enum([
  'Paper',
  'Synthetic',
  'Adhesive',
  'Vinyl',
  'Cardboard',
  'RigidBoard',
  'Fabric',
  'Ceramic',
  'Metal',
  'Wood',
  'Hardware',
])
export type MaterialFamily = z.infer<typeof MaterialFamily>

/** Intrinsic substrate surface coating (distinct from post-press applied finishes). */
export const SurfaceCoating = z.enum([
  'Uncoated',
  'CoatedGloss',
  'CoatedSilk',
  'CoatedMatte',
  'NaturalTextured',
  'TransparentFilm',
  'Metallic',
  'Glazed',
])
export type SurfaceCoating = z.infer<typeof SurfaceCoating>

export const MaterialProperty = z.enum([
  'Recyclable',
  'WaterResistant',
  'TearResistant',
  'SelfAdhesive',
  'Transparent',
  'SmoothSurface',
  'Textured',
  'Writable',
  'OutdoorRated',
  'FoodSafe',
  'Carbonless',
])
export type MaterialProperty = z.infer<typeof MaterialProperty>

const materialWeight = tagged(
  /** Paper, fabric or vinyl banner grammage (g/m²). */
  variant('Grammage', { weight: PaperWeight }),
  /** Rigid board or plastic sheet thickness with an optional area density for weight estimates. */
  variant('Thickness', { thicknessMm: PositiveMm, densityGsm: PaperWeight.optional() }),
  /** Fixed weight per discrete blank item (e.g. ceramic mug 320 g, aluminium roll-up stand 2000 g). */
  variant('UnitWeight', { grams: Grams }),
)
/** Physical weight or thickness in the form appropriate to the substrate family. */
export type MaterialWeight = z.infer<typeof materialWeight>
export const MaterialWeight = Object.assign(materialWeight, {
  grammageGsm: (w: MaterialWeight): number | undefined =>
    w._tag === 'Grammage' ? w.weight : w._tag === 'Thickness' ? w.densityGsm : undefined,
})

/** Physical stock/media format owned by the catalog (NOT duplicated across currency pricelists). */
export const MediaFormat = tagged(
  variant('SheetStock', {
    formatId: StockFormatId,
    sheetSize: Dimension2D,
    defaultBleed: NonNegativeMm,
    defaultGutter: NonNegativeMm,
  }),
  variant('RollStock', {
    formatId: StockFormatId,
    rollWidth: PositiveMm,
    printableWidth: PositiveMm,
    maxLength: PositiveMm.optional(),
  }),
  variant('DiscreteBlank', { blankSize: Dimension2D.optional() }),
)
export type MediaFormat = z.infer<typeof MediaFormat>

export const Material = z.object({
  id: MaterialId,
  name: LocalizedString,
  family: MaterialFamily,
  surfaceCoating: SurfaceCoating,
  weight: MaterialWeight,
  stockFormats: z.array(MediaFormat).min(1),
  properties: list(MaterialProperty),
  description: LocalizedString.optional(),
  enabled: z.boolean().default(true),
})
export type Material = z.infer<typeof Material>
