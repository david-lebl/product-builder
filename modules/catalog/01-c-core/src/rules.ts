import {
  type Brand,
  CategoryId,
  ComponentKey,
  type Decimal,
  DecimalSchema,
  Dimension2D,
  FinishId,
  idType,
  LocalizedString,
  list,
  MaterialId,
  PositiveMm,
  PrintingMethodId,
  tagged,
  Version,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import { FinishCategory, FinishType } from './finishes.ts'
import { MaterialFamily, MaterialProperty, SurfaceCoating } from './materials.ts'
import { PrintingProcessType, ProcessInk, SpecialInk } from './printing.ts'
import { BindingMethod, FoldType } from './specs.ts'

export type RuleId = Brand<string, 'RuleId'>
export const RuleId = idType<RuleId>('RuleId')

/** `Error` blocks configuration and checkout; `Warning` is an advisory for the customer and prepress. */
export const RuleSeverity = z.enum(['Error', 'Warning'])
export type RuleSeverity = z.infer<typeof RuleSeverity>

export const RuleScope = tagged(variant('Global'), variant('Category', { categoryId: CategoryId }))
export type RuleScope = z.infer<typeof RuleScope>

export const DimensionPredicate = tagged(
  variant('MinSize', { minWidth: PositiveMm, minHeight: PositiveMm }),
  variant('MaxSize', { maxWidth: PositiveMm, maxHeight: PositiveMm }),
  variant('IsSquare'),
  variant('AllowedExactSizes', { sizes: list(Dimension2D) }),
)
export type DimensionPredicate = z.infer<typeof DimensionPredicate>

export const QuantityPredicate = tagged(
  variant('MinQuantity', { min: z.int() }),
  variant('MaxQuantity', { max: z.int() }),
)
export type QuantityPredicate = z.infer<typeof QuantityPredicate>

export const BindingPredicate = tagged(
  variant('AllowedMethods', { methods: list(BindingMethod) }),
  variant('MethodIn', { methods: list(BindingMethod) }),
  variant('MinPages', { min: z.int() }),
  variant('MaxPages', { max: z.int() }),
  variant('PagesDivisibleBy', { divisor: z.int() }),
)
export type BindingPredicate = z.infer<typeof BindingPredicate>

export const FoldPredicate = tagged(
  variant('AllowedFolds', { folds: list(FoldType) }),
  variant('FoldIs', { fold: FoldType }),
)
export type FoldPredicate = z.infer<typeof FoldPredicate>

/** Predicates over a single component, so a rule never leaks across components (e.g. cover vs body weight). */
export type ComponentPredicate =
  | { _tag: 'AnyComponent' }
  | { _tag: 'KeyIs'; key: ComponentKey }
  | { _tag: 'MaterialIs'; materialId: MaterialId }
  | { _tag: 'MaterialFamilyIs'; family: MaterialFamily }
  | { _tag: 'SurfaceCoatingIs'; coating: SurfaceCoating }
  | { _tag: 'HasMaterialProperty'; property: MaterialProperty }
  | { _tag: 'MinGrammage'; minGsm: number }
  | { _tag: 'MaxGrammage'; maxGsm: number }
  | { _tag: 'HasFinish'; finishId: FinishId }
  | { _tag: 'HasFinishType'; finishType: FinishType }
  | { _tag: 'FinishCategoryCountAtMost'; category: FinishCategory; maxCount: number }
  | { _tag: 'FinishParamMax'; finishType: FinishType; maxValue: Decimal }
  | { _tag: 'HasPrintingProcess'; processType: PrintingProcessType }
  | { _tag: 'HasPrintingMethod'; methodId: PrintingMethodId }
  | { _tag: 'AllowedProcessInks'; inks: ProcessInk[] }
  | { _tag: 'HasSpecialInk'; ink: SpecialInk }
  | { _tag: 'MaxColorsPerSide'; max: number }
  | { _tag: 'IsSingleSided' }
  | { _tag: 'IsPrintable' }
  | { _tag: 'And'; left: ComponentPredicate; right: ComponentPredicate }
  | { _tag: 'Or'; left: ComponentPredicate; right: ComponentPredicate }
  | { _tag: 'Not'; inner: ComponentPredicate }

const component: z.ZodType<ComponentPredicate> = z.lazy(() => ComponentPredicate)
export const ComponentPredicate: z.ZodType<ComponentPredicate> = tagged(
  variant('AnyComponent'),
  variant('KeyIs', { key: ComponentKey }),
  variant('MaterialIs', { materialId: MaterialId }),
  variant('MaterialFamilyIs', { family: MaterialFamily }),
  variant('SurfaceCoatingIs', { coating: SurfaceCoating }),
  variant('HasMaterialProperty', { property: MaterialProperty }),
  variant('MinGrammage', { minGsm: z.int() }),
  variant('MaxGrammage', { maxGsm: z.int() }),
  variant('HasFinish', { finishId: FinishId }),
  variant('HasFinishType', { finishType: FinishType }),
  variant('FinishCategoryCountAtMost', { category: FinishCategory, maxCount: z.int() }),
  variant('FinishParamMax', { finishType: FinishType, maxValue: DecimalSchema }),
  variant('HasPrintingProcess', { processType: PrintingProcessType }),
  variant('HasPrintingMethod', { methodId: PrintingMethodId }),
  variant('AllowedProcessInks', { inks: list(ProcessInk) }),
  variant('HasSpecialInk', { ink: SpecialInk }),
  variant('MaxColorsPerSide', { max: z.int() }),
  variant('IsSingleSided'),
  variant('IsPrintable'),
  variant('And', { left: component, right: component }),
  variant('Or', { left: component, right: component }),
  variant('Not', { inner: component }),
)

/** Predicates over a whole product configuration, with explicit component quantifiers. */
export type ConfigPredicate =
  | { _tag: 'Always' }
  | { _tag: 'ForAllComponents'; predicate: ComponentPredicate }
  | { _tag: 'ExistsComponent'; predicate: ComponentPredicate }
  | { _tag: 'ForComponent'; key: ComponentKey; predicate: ComponentPredicate }
  | { _tag: 'DimensionCheck'; predicate: DimensionPredicate }
  | { _tag: 'QuantityCheck'; predicate: QuantityPredicate }
  | { _tag: 'BindingCheck'; predicate: BindingPredicate }
  | { _tag: 'FoldCheck'; predicate: FoldPredicate }
  | { _tag: 'And'; left: ConfigPredicate; right: ConfigPredicate }
  | { _tag: 'Or'; left: ConfigPredicate; right: ConfigPredicate }
  | { _tag: 'Not'; inner: ConfigPredicate }

const config: z.ZodType<ConfigPredicate> = z.lazy(() => ConfigPredicate)
export const ConfigPredicate: z.ZodType<ConfigPredicate> = tagged(
  variant('Always'),
  variant('ForAllComponents', { predicate: ComponentPredicate }),
  variant('ExistsComponent', { predicate: ComponentPredicate }),
  variant('ForComponent', { key: ComponentKey, predicate: ComponentPredicate }),
  variant('DimensionCheck', { predicate: DimensionPredicate }),
  variant('QuantityCheck', { predicate: QuantityPredicate }),
  variant('BindingCheck', { predicate: BindingPredicate }),
  variant('FoldCheck', { predicate: FoldPredicate }),
  variant('And', { left: config, right: config }),
  variant('Or', { left: config, right: config }),
  variant('Not', { inner: config }),
)

/** Implication rule: if `when` then `mustHold`, with a localized reason and a severity. */
export const CompatibilityRule = z.object({
  id: RuleId,
  scope: RuleScope,
  severity: RuleSeverity,
  when: ConfigPredicate,
  mustHold: ConfigPredicate,
  reason: LocalizedString,
  enabled: z.boolean().default(true),
})
export type CompatibilityRule = z.infer<typeof CompatibilityRule>

export const CompatibilityRuleset = z.object({ version: Version, rules: list(CompatibilityRule) })
export type CompatibilityRuleset = z.infer<typeof CompatibilityRuleset>
