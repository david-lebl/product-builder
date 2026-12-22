import { type Decimal, DecimalSchema, dec, FinishId, LocalizedString, list, tagged, variant } from '@mpb/shared'
import { z } from 'zod'

export const FinishCategory = z.enum(['Surface', 'Decorative', 'Structural', 'LargeFormat', 'Assembly', 'Packaging'])
export type FinishCategory = z.infer<typeof FinishCategory>

const finishType = z.enum([
  'Lamination',
  'Overlamination',
  'UVCoating',
  'AqueousCoating',
  'SoftTouchCoating',
  'Varnish',
  'Embossing',
  'Debossing',
  'FoilStamping',
  'Thermography',
  'EdgePainting',
  'Embroidery',
  'DieCut',
  'ContourCut',
  'KissCut',
  'Scoring',
  'Perforation',
  'RoundCorners',
  'Drilling',
  'Numbering',
  'Mounting',
  'Grommets',
  'Hem',
  'PolePocket',
  'RopeAccessory',
  'HeatTransfer',
  'HardwareAttachment',
  'ProtectivePackaging',
])
export type FinishType = z.infer<typeof finishType>

const CATEGORY_OF: Record<FinishType, FinishCategory> = {
  Lamination: 'Surface',
  Overlamination: 'Surface',
  UVCoating: 'Surface',
  AqueousCoating: 'Surface',
  SoftTouchCoating: 'Surface',
  Varnish: 'Decorative',
  Embossing: 'Decorative',
  Debossing: 'Decorative',
  FoilStamping: 'Decorative',
  Thermography: 'Decorative',
  EdgePainting: 'Decorative',
  Embroidery: 'Decorative',
  DieCut: 'Structural',
  ContourCut: 'Structural',
  KissCut: 'Structural',
  Scoring: 'Structural',
  Perforation: 'Structural',
  RoundCorners: 'Structural',
  Drilling: 'Structural',
  Numbering: 'Structural',
  Mounting: 'Structural',
  Grommets: 'LargeFormat',
  Hem: 'LargeFormat',
  PolePocket: 'LargeFormat',
  RopeAccessory: 'LargeFormat',
  HeatTransfer: 'Assembly',
  HardwareAttachment: 'Assembly',
  ProtectivePackaging: 'Packaging',
}
export const FinishType = Object.assign(finishType, { category: (t: FinishType): FinishCategory => CATEGORY_OF[t] })

export const FinishSide = z.enum(['Front', 'Back', 'Both'])
export type FinishSide = z.infer<typeof FinishSide>

const finishSidePolicy = tagged(
  variant('NotApplicable'),
  variant('Fixed', { side: FinishSide }),
  variant('Selectable', { allowed: list(FinishSide), default: FinishSide }),
)
/** Single source of truth for how sides work on a finish. */
export type FinishSidePolicy = z.infer<typeof finishSidePolicy>
export const FinishSidePolicy = Object.assign(finishSidePolicy, {
  /** The side applied when the customer requests none. */
  defaultSide: (p: FinishSidePolicy): FinishSide | undefined =>
    p._tag === 'Fixed' ? p.side : p._tag === 'Selectable' ? p.default : undefined,
})

export const FoilColor = z.enum(['Gold', 'Silver', 'Copper', 'RoseGold', 'Holographic'])
export type FoilColor = z.infer<typeof FoilColor>

/** Parameter schema owned by the [[Finish]] definition, so validation is declarative and exhaustive. */
export const FinishParamSchema = tagged(
  variant('NoParams'),
  variant('RoundCornersSchema', {
    allowedCornerCounts: list(z.int()),
    minRadiusMm: z.int(),
    maxRadiusMm: z.int(),
  }),
  variant('FoilColorSchema', { allowedColors: list(FoilColor) }),
  variant('GrommetSpacingSchema', { allowedSpacingsMm: list(z.int()) }),
  variant('PerforationSchema', { minPitchMm: z.int(), maxPitchMm: z.int() }),
  variant('LinearLengthSchema', { minMeters: DecimalSchema, maxMeters: DecimalSchema }),
  variant('CreaseCountSchema', { minCreases: z.int(), maxCreases: z.int() }),
)
export type FinishParamSchema = z.infer<typeof FinishParamSchema>

const finishParams = tagged(
  variant('RoundCorners', { cornerCount: z.int(), radiusMm: z.int() }),
  variant('FoilStamping', { color: FoilColor }),
  variant('Grommets', { spacingMm: z.int() }),
  variant('Perforation', { pitchMm: z.int() }),
  variant('LinearLength', { lengthMeters: DecimalSchema }),
  variant('Scoring', { creaseCount: z.int() }),
)
export type FinishParams = z.infer<typeof finishParams>
export const FinishParams = Object.assign(finishParams, {
  /** The number that prices and `FinishParamMax` rules look at. */
  numericMetric: (p: FinishParams): Decimal | undefined => {
    switch (p._tag) {
      case 'Scoring':
        return dec(p.creaseCount)
      case 'Grommets':
        return dec(p.spacingMm)
      case 'Perforation':
        return dec(p.pitchMm)
      case 'LinearLength':
        return p.lengthMeters
      case 'RoundCorners':
        return dec(p.cornerCount)
      case 'FoilStamping':
        return undefined
    }
  },
})

export const Finish = z.object({
  id: FinishId,
  name: LocalizedString,
  finishType: FinishType,
  sidePolicy: FinishSidePolicy,
  paramSchema: FinishParamSchema.default({ _tag: 'NoParams' }),
  description: LocalizedString.optional(),
  enabled: z.boolean().default(true),
})
export type Finish = z.infer<typeof Finish>

export const FinishSelection = z.object({
  finishId: FinishId,
  requestedSide: FinishSide.optional(),
  params: FinishParams.optional(),
})
export type FinishSelection = z.infer<typeof FinishSelection>

const selectedFinish = z.object({
  finish: Finish,
  appliedSide: FinishSide.optional(),
  params: FinishParams.optional(),
})
/** A finish applied to a component, with its side and parameters resolved. */
export type SelectedFinish = z.infer<typeof selectedFinish>
export const SelectedFinish = Object.assign(selectedFinish, {
  sideMultiplier: (f: SelectedFinish): number => (f.appliedSide === 'Both' ? 2 : 1),
})
