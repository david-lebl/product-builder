import {
  type Brand,
  CategoryId,
  ComponentKey,
  DecimalSchema,
  Dimension2D,
  Grams,
  idType,
  LocalizedString,
  list,
  MaterialId,
  PositiveMm,
  PrintingMethodId,
  SquareMeters,
  StockFormatId,
  tagged,
  Version,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import { FinishSelection, SelectedFinish } from './finishes.ts'
import { Material } from './materials.ts'
import { InkConfiguration, PrintingMethod } from './printing.ts'
import { RuleId } from './rules.ts'
import { ProductSpecs } from './specs.ts'

export type ConfigurationId = Brand<string, 'ConfigurationId'>
export const ConfigurationId = idType<ConfigurationId>('ConfigurationId')

/** Print specification, present only on printable components. */
export const PrintSpec = z.object({ printingMethod: PrintingMethod, ink: InkConfiguration })
export type PrintSpec = z.infer<typeof PrintSpec>

export const ComponentSelection = z.object({
  key: ComponentKey,
  materialId: MaterialId,
  printingMethodId: PrintingMethodId.optional(),
  inkConfiguration: InkConfiguration.optional(),
  finishes: list(FinishSelection),
})
export type ComponentSelection = z.infer<typeof ComponentSelection>

export const ConfigureProductCmd = z.object({
  configurationId: ConfigurationId,
  categoryId: CategoryId,
  components: z.array(ComponentSelection).min(1),
  specs: ProductSpecs,
})
export type ConfigureProductCmd = z.infer<typeof ConfigureProductCmd>

/** Press-sheet or roll imposition, computed once and shared by pricing, weight and manufacturing. */
export const ImpositionResult = tagged(
  variant('SheetImposition', {
    stockFormatId: StockFormatId,
    sheetSize: Dimension2D,
    piecesPerSheet: z.int(),
    sheetsNeeded: z.int(),
    guillotineCutsPerSheet: z.int(),
    wasteRatio: DecimalSchema,
  }),
  variant('RollImposition', {
    stockFormatId: StockFormatId,
    rollWidth: PositiveMm,
    piecesAcrossRoll: z.int(),
    linearMetersUsed: DecimalSchema,
    totalAreaSqM: SquareMeters,
  }),
  variant('DiscreteUnit', { totalUnits: z.int() }),
)
export type ImpositionResult = z.infer<typeof ImpositionResult>

export const ComponentGeometry = z.object({
  finishedSize: Dimension2D,
  flatSize: Dimension2D,
  unitsPerProduct: z.int(),
  totalFlatUnits: z.int(),
  areaPerUnitSqM: SquareMeters,
  perimeterPerUnitM: DecimalSchema,
  imposition: ImpositionResult,
})
export type ComponentGeometry = z.infer<typeof ComponentGeometry>

export const ComponentWeight = z.object({ key: ComponentKey, weightPerProduct: Grams, totalWeight: Grams })
export type ComponentWeight = z.infer<typeof ComponentWeight>

export const WeightSummary = z.object({
  components: z.array(ComponentWeight).min(1),
  weightPerProduct: Grams,
  totalWeight: Grams,
})
export type WeightSummary = z.infer<typeof WeightSummary>

export const ConfiguredComponent = z.object({
  key: ComponentKey,
  material: Material,
  print: PrintSpec.optional(),
  finishes: list(SelectedFinish),
  geometry: ComponentGeometry,
})
export type ConfiguredComponent = z.infer<typeof ConfiguredComponent>

export const ConfiguredProduct = z.object({
  id: ConfigurationId,
  catalogVersion: Version,
  rulesetVersion: Version,
  categoryId: CategoryId,
  categoryName: LocalizedString,
  components: z.array(ConfiguredComponent).min(1),
  specs: ProductSpecs,
  /** Absent when a material has no known weight. */
  weight: WeightSummary.optional(),
})
export type ConfiguredProduct = z.infer<typeof ConfiguredProduct>

export const ConfigurationWarning = z.object({ ruleId: RuleId, reason: LocalizedString })
export type ConfigurationWarning = z.infer<typeof ConfigurationWarning>

export const ConfigurationResult = z.object({ product: ConfiguredProduct, warnings: list(ConfigurationWarning) })
export type ConfigurationResult = z.infer<typeof ConfigurationResult>
