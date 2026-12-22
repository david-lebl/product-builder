import {
  absurd,
  type CategoryId,
  type ComponentKey,
  type Decimal,
  Decimals,
  Dimension2D,
  deepEqual,
  type Quantity,
} from '@mpb/shared'
import type { ConfigurationWarning, ConfiguredComponent } from './configuration.ts'
import type { CatalogError } from './errors.ts'
import { type Finish, FinishParams, FinishSidePolicy, FinishType, type SelectedFinish } from './finishes.ts'
import { type Material, MaterialWeight } from './materials.ts'
import { InkConfiguration, type PrintingMethod, type SideInk } from './printing.ts'
import type {
  BindingPredicate,
  CompatibilityRule,
  CompatibilityRuleset,
  ComponentPredicate,
  ConfigPredicate,
  DimensionPredicate,
  FoldPredicate,
  QuantityPredicate,
} from './rules.ts'
import { type BindingSpec, type FoldType, ProductDimensions, type ProductSpecs } from './specs.ts'

/** The single evaluator of compatibility rules, used both to validate a full configuration ([[evaluateAll]]) and to
 * filter options of a partial one ([[isCandidateFinishCompatible]], [[finishParameterLimits]]), so the two never drift.
 */
export function evaluateAll(
  ruleset: CompatibilityRuleset,
  categoryId: CategoryId,
  components: readonly ConfiguredComponent[],
  specs: ProductSpecs,
): { errors: CatalogError[]; warnings: ConfigurationWarning[] } {
  const errors: CatalogError[] = []
  const warnings: ConfigurationWarning[] = []
  for (const rule of applicableRules(ruleset, categoryId)) {
    if (!evalConfig(rule.when, components, specs) || evalConfig(rule.mustHold, components, specs)) continue
    if (rule.severity === 'Error') errors.push({ _tag: 'RuleViolation', ruleId: rule.id, reason: rule.reason })
    else warnings.push({ ruleId: rule.id, reason: rule.reason })
  }
  return { errors, warnings }
}

const applicableRules = (ruleset: CompatibilityRuleset, categoryId: CategoryId): CompatibilityRule[] =>
  ruleset.rules.filter(r => r.enabled && (r.scope._tag === 'Global' || r.scope.categoryId === categoryId))

/** A partially configured component: what the customer has picked so far. */
export type PartialSelection = {
  readonly categoryId: CategoryId
  readonly componentKey: ComponentKey
  readonly material: Material
  readonly printingMethod: PrintingMethod | undefined
}

/** Whether adding `candidate` to a partial selection breaks no component-level `Error` rule. Rules about specs, or
 * about printing while no method is chosen yet, are left to the full validation.
 */
export function isCandidateFinishCompatible(
  ruleset: CompatibilityRuleset,
  selection: PartialSelection,
  existingFinishes: readonly SelectedFinish[],
  candidate: Finish,
): boolean {
  const component = syntheticComponent(selection, [...existingFinishes, withDefaultSide(candidate)])
  return applicableRules(ruleset, selection.categoryId)
    .filter(
      r =>
        r.severity === 'Error' &&
        !mentionsSpec(r.when) &&
        !mentionsSpec(r.mustHold) &&
        (selection.printingMethod || (!mentionsPrinting(r.when) && !mentionsPrinting(r.mustHold))),
    )
    .every(r => !evalConfig(r.when, [component]) || evalConfig(r.mustHold, [component]))
}

export const withDefaultSide = (finish: Finish): SelectedFinish => ({
  finish,
  appliedSide: FinishSidePolicy.defaultSide(finish.sidePolicy),
})

/** Numeric upper bounds per finish type (e.g. maximum creases): the tightest cap over the triggered `Error` rules,
 * known before the customer picks the finish.
 */
export function finishParameterLimits(
  ruleset: CompatibilityRuleset,
  selection: PartialSelection,
): Partial<Record<FinishType, Decimal>> {
  const component = syntheticComponent(selection, [])
  const limits: Partial<Record<FinishType, Decimal>> = {}
  for (const rule of applicableRules(ruleset, selection.categoryId)) {
    if (rule.severity !== 'Error' || mentionsSpec(rule.when)) continue
    if (!selection.printingMethod && mentionsPrinting(rule.when)) continue
    if (!evalConfig(assumeFinishes(rule.when), [component])) continue
    for (const [type, cap] of paramCaps(rule.mustHold, component)) {
      const known = limits[type]
      limits[type] = known ? Decimals.min(known, cap) : cap
    }
  }
  return limits
}

/** A stand-in component for a partial selection; its geometry is a placeholder no component predicate looks at. */
const syntheticComponent = (
  { componentKey, material, printingMethod }: PartialSelection,
  finishes: SelectedFinish[],
): ConfiguredComponent => ({
  key: componentKey,
  material,
  print: printingMethod && { printingMethod, ink: InkConfiguration.cmyk4_0 },
  finishes,
  geometry: {
    finishedSize: Dimension2D.A4,
    flatSize: Dimension2D.A4,
    unitsPerProduct: 1,
    totalFlatUnits: 1,
    areaPerUnitSqM: Dimension2D.areaSqM(Dimension2D.A4),
    perimeterPerUnitM: Dimension2D.perimeterMeters(Dimension2D.A4),
    imposition: { _tag: 'DiscreteUnit', totalUnits: 1 },
  },
})

type ParamCap = readonly [FinishType, Decimal]

function paramCaps(p: ConfigPredicate, component: ConfiguredComponent): ParamCap[] {
  switch (p._tag) {
    case 'ForAllComponents':
    case 'ExistsComponent':
      return componentParamCaps(p.predicate, component)
    case 'ForComponent':
      return p.key === component.key ? componentParamCaps(p.predicate, component) : []
    case 'And':
      return [...paramCaps(p.left, component), ...paramCaps(p.right, component)]
    default:
      return []
  }
}

function componentParamCaps(p: ComponentPredicate, component: ConfiguredComponent): ParamCap[] {
  switch (p._tag) {
    case 'FinishParamMax':
      return [[p.finishType, p.maxValue]]
    case 'And':
      return [...componentParamCaps(p.left, component), ...componentParamCaps(p.right, component)]
    case 'Or': {
      // `!guard || caps` is an implication: the caps apply when the guard holds.
      const [guard, caps] =
        p.left._tag === 'Not' ? [p.left.inner, p.right] : p.right._tag === 'Not' ? [p.right.inner, p.left] : []
      return guard && caps && evalComponent(assumeComponentFinishes(guard), component)
        ? componentParamCaps(caps, component)
        : []
    }
    default:
      return []
  }
}

/** `p` with its finish-presence conjuncts taken as true. */
function assumeFinishes(p: ConfigPredicate): ConfigPredicate {
  switch (p._tag) {
    case 'ForAllComponents':
    case 'ExistsComponent':
    case 'ForComponent':
      return { ...p, predicate: assumeComponentFinishes(p.predicate) }
    case 'And':
      return { _tag: 'And', left: assumeFinishes(p.left), right: assumeFinishes(p.right) }
    default:
      return p
  }
}

function assumeComponentFinishes(p: ComponentPredicate): ComponentPredicate {
  switch (p._tag) {
    case 'HasFinish':
    case 'HasFinishType':
      return { _tag: 'AnyComponent' }
    case 'And':
      return { _tag: 'And', left: assumeComponentFinishes(p.left), right: assumeComponentFinishes(p.right) }
    default:
      return p
  }
}

/** Without `specs` (partial selection) every spec check counts as satisfied. */
function evalConfig(p: ConfigPredicate, components: readonly ConfiguredComponent[], specs?: ProductSpecs): boolean {
  switch (p._tag) {
    case 'Always':
      return true
    case 'ForAllComponents':
      return components.every(c => evalComponent(p.predicate, c))
    case 'ExistsComponent':
      return components.some(c => evalComponent(p.predicate, c))
    case 'ForComponent': {
      const component = components.find(c => c.key === p.key)
      return component !== undefined && evalComponent(p.predicate, component)
    }
    case 'DimensionCheck':
      return !specs || evalDimension(p.predicate, specs.dimensions)
    case 'QuantityCheck':
      return !specs || evalQuantity(p.predicate, specs.quantity)
    case 'BindingCheck':
      return !specs || evalBinding(p.predicate, specs.binding)
    case 'FoldCheck':
      return !specs || evalFold(p.predicate, ProductDimensions.foldTypeOpt(specs.dimensions))
    case 'And':
      return evalConfig(p.left, components, specs) && evalConfig(p.right, components, specs)
    case 'Or':
      return evalConfig(p.left, components, specs) || evalConfig(p.right, components, specs)
    case 'Not':
      return !evalConfig(p.inner, components, specs)
    default:
      return absurd(p)
  }
}

function evalComponent(p: ComponentPredicate, component: ConfiguredComponent): boolean {
  const { key, material, print, finishes } = component
  const gsm = MaterialWeight.grammageGsm(material.weight)
  switch (p._tag) {
    case 'AnyComponent':
      return true
    case 'KeyIs':
      return key === p.key
    case 'MaterialIs':
      return material.id === p.materialId
    case 'MaterialFamilyIs':
      return material.family === p.family
    case 'SurfaceCoatingIs':
      return material.surfaceCoating === p.coating
    case 'HasMaterialProperty':
      return material.properties.includes(p.property)
    case 'MinGrammage':
      return gsm !== undefined && gsm >= p.minGsm
    case 'MaxGrammage':
      return gsm !== undefined && gsm <= p.maxGsm
    case 'HasFinish':
      return finishes.some(f => f.finish.id === p.finishId)
    case 'HasFinishType':
      return finishes.some(f => f.finish.finishType === p.finishType)
    case 'FinishCategoryCountAtMost':
      return finishes.filter(f => FinishType.category(f.finish.finishType) === p.category).length <= p.maxCount
    case 'FinishParamMax':
      return finishes
        .filter(f => f.finish.finishType === p.finishType)
        .every(f => !f.params || (FinishParams.numericMetric(f.params)?.lte(p.maxValue) ?? true))
    case 'HasPrintingProcess':
      return print?.printingMethod.processType === p.processType
    case 'HasPrintingMethod':
      return print?.printingMethod.id === p.methodId
    case 'AllowedProcessInks': {
      const allowed = ({ process }: SideInk) => process._tag === 'None' || p.inks.some(i => deepEqual(i, process))
      return !print || (allowed(print.ink.front) && allowed(print.ink.back))
    }
    case 'HasSpecialInk':
      return print !== undefined && InkConfiguration.allSpecialInks(print.ink).includes(p.ink)
    case 'MaxColorsPerSide':
      return !print || InkConfiguration.maxChannelsPerSide(print.ink) <= p.max
    case 'IsSingleSided':
      return !print || InkConfiguration.isSingleSided(print.ink)
    case 'IsPrintable':
      return print !== undefined
    case 'And':
      return evalComponent(p.left, component) && evalComponent(p.right, component)
    case 'Or':
      return evalComponent(p.left, component) || evalComponent(p.right, component)
    case 'Not':
      return !evalComponent(p.inner, component)
    default:
      return absurd(p)
  }
}

function evalDimension(p: DimensionPredicate, dimensions: ProductDimensions): boolean {
  const box = ProductDimensions.finishedBoundingBox(dimensions)
  switch (p._tag) {
    case 'MinSize':
      return box.width.gte(p.minWidth) && box.height.gte(p.minHeight)
    case 'MaxSize':
      return box.width.lte(p.maxWidth) && box.height.lte(p.maxHeight)
    case 'IsSquare':
      return Dimension2D.isSquare(box)
    case 'AllowedExactSizes':
      return p.sizes.some(s => deepEqual(s, box) || deepEqual(s, Dimension2D.rotated(box)))
  }
}

const evalQuantity = (p: QuantityPredicate, quantity: Quantity): boolean =>
  p._tag === 'MinQuantity' ? quantity >= p.min : quantity <= p.max

/** Only `MethodIn` requires a binding; the constraints hold vacuously for unbound products. */
function evalBinding(p: BindingPredicate, binding: BindingSpec | undefined): boolean {
  if (!binding) return p._tag !== 'MethodIn'
  switch (p._tag) {
    case 'AllowedMethods':
    case 'MethodIn':
      return p.methods.includes(binding.method)
    case 'MinPages':
      return binding.totalPages >= p.min
    case 'MaxPages':
      return binding.totalPages <= p.max
    case 'PagesDivisibleBy':
      return p.divisor > 0 && binding.totalPages % p.divisor === 0
  }
}

const evalFold = (p: FoldPredicate, fold: FoldType | undefined): boolean =>
  p._tag === 'FoldIs' ? fold === p.fold : fold === undefined || p.folds.includes(fold)

function mentionsSpec(p: ConfigPredicate): boolean {
  switch (p._tag) {
    case 'DimensionCheck':
    case 'QuantityCheck':
    case 'BindingCheck':
    case 'FoldCheck':
      return true
    case 'And':
    case 'Or':
      return mentionsSpec(p.left) || mentionsSpec(p.right)
    case 'Not':
      return mentionsSpec(p.inner)
    default:
      return false
  }
}

function mentionsPrinting(p: ConfigPredicate): boolean {
  switch (p._tag) {
    case 'ForAllComponents':
    case 'ExistsComponent':
    case 'ForComponent':
      return componentMentionsPrinting(p.predicate)
    case 'And':
    case 'Or':
      return mentionsPrinting(p.left) || mentionsPrinting(p.right)
    case 'Not':
      return mentionsPrinting(p.inner)
    default:
      return false
  }
}

function componentMentionsPrinting(p: ComponentPredicate): boolean {
  switch (p._tag) {
    case 'HasPrintingProcess':
    case 'HasPrintingMethod':
    case 'AllowedProcessInks':
    case 'HasSpecialInk':
    case 'MaxColorsPerSide':
    case 'IsSingleSided':
      return true
    case 'And':
    case 'Or':
      return componentMentionsPrinting(p.left) || componentMentionsPrinting(p.right)
    case 'Not':
      return componentMentionsPrinting(p.inner)
    default:
      return false
  }
}
