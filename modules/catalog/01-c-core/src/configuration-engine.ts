import {
  type Case,
  ComponentKey,
  Decimals,
  err,
  type FinishId,
  isNonEmpty,
  type NonEmpty,
  ok,
  Result,
} from '@mpb/shared'
import type {
  ComponentSelection,
  ConfigurationResult,
  ConfiguredComponent,
  ConfigureProductCmd,
  PrintSpec,
} from './configuration.ts'
import type { CatalogError } from './errors.ts'
import type {
  Finish,
  FinishParamSchema,
  FinishParams,
  FinishSelection,
  FinishSide,
  SelectedFinish,
} from './finishes.ts'
import { computeWeight, resolveComponentGeometry } from './geometry-resolver.ts'
import { lookup } from './lookup.ts'
import type { Material } from './materials.ts'
import { InkConfiguration } from './printing.ts'
import { type ComponentTemplate, type ProductCatalog, ProductCategory } from './product-catalog.ts'
import { evaluateAll } from './rule-engine.ts'
import type { CompatibilityRuleset } from './rules.ts'
import { ProductDimensions, type ProductSpecs } from './specs.ts'

type Validated<A> = Result<A, NonEmpty<CatalogError>>

const fail = (error: CatalogError): Validated<never> => err([error])
/** `value` unless there are errors. */
const unless = <A>(errors: readonly CatalogError[], value: A): Validated<A> =>
  isNonEmpty(errors) ? err(errors) : ok(value)
/** All the errors of `results`, at least one of which has failed. */
const failures = (...results: Validated<unknown>[]): Validated<never> =>
  err(results.flatMap(r => (r.ok ? [] : r.error)) as unknown as NonEmpty<CatalogError>)

/** Turns a customer's selection into a resolved product, or returns ALL its errors together: catalog references,
 * component roles, printing capabilities, finish sides and parameters, stock imposition. Compatibility rules are
 * evaluated only on a structurally valid product.
 */
export function configure(
  cmd: ConfigureProductCmd,
  catalog: ProductCatalog,
  ruleset: CompatibilityRuleset,
): Validated<ConfigurationResult> {
  const { categoryId, specs } = cmd
  const category = lookup(catalog.categories, categoryId)
  if (!category) return fail({ _tag: 'CategoryNotFound', categoryId })
  if (!category.enabled) return fail({ _tag: 'CategoryDisabled', categoryId })

  const resolved = Result.accumulate(cmd.components.map(sel => resolveComponent(category, sel, specs, catalog)))
  const structure = unless(
    [...duplicates(cmd.components), ...roleErrors(category, cmd.components), ...specErrors(category, specs)],
    undefined,
  )
  if (!structure.ok || !resolved.ok) return failures(structure, resolved)

  const components = resolved.value
  if (components.length === 0) return fail({ _tag: 'MissingRequiredComponent', categoryId, key: ComponentKey.Main })

  const { errors, warnings } = evaluateAll(ruleset, category.id, components, specs)
  return unless(errors, {
    product: {
      id: cmd.configurationId,
      catalogVersion: catalog.version,
      rulesetVersion: ruleset.version,
      categoryId: category.id,
      categoryName: category.name,
      components,
      specs,
      weight: computeWeight(components, specs.quantity),
    },
    warnings,
  })
}

function duplicates(selections: readonly ComponentSelection[]): CatalogError[] {
  const keys = selections.map(s => s.key)
  const repeated = new Set(keys.filter((k, i) => keys.indexOf(k) !== i))
  return [...repeated].map(key => ({ _tag: 'DuplicateComponent', key }))
}

function roleErrors(category: ProductCategory, selections: readonly ComponentSelection[]): CatalogError[] {
  const actual = new Set(selections.map(s => s.key))
  const missing = category.components.filter(t => t.required && !actual.has(t.key))
  const unexpected = [...actual].filter(key => !ProductCategory.templateFor(category, key))
  return [
    ...missing.map(t => ({ _tag: 'MissingRequiredComponent' as const, categoryId: category.id, key: t.key })),
    ...unexpected.map(key => ({ _tag: 'UnexpectedComponent' as const, categoryId: category.id, key })),
  ]
}

function specErrors({ id, specRequirements: required }: ProductCategory, specs: ProductSpecs): CatalogError[] {
  const missing: string[] = []
  if (required.requiresFoldedDimensions && !ProductDimensions.foldTypeOpt(specs.dimensions))
    missing.push('Folded2D dimensions')
  if (required.requiresBinding && !specs.binding) missing.push('BindingSpec')
  if (required.requiresOrientation && !specs.orientation) missing.push('Orientation')
  return missing.map(specName => ({ _tag: 'MissingRequiredSpecification', categoryId: id, specName }))
}

function resolveComponent(
  category: ProductCategory,
  sel: ComponentSelection,
  specs: ProductSpecs,
  catalog: ProductCatalog,
): Validated<ConfiguredComponent> {
  const template = ProductCategory.templateFor(category, sel.key)
  if (!template) return fail({ _tag: 'UnexpectedComponent', categoryId: category.id, key: sel.key })

  const material = resolveMaterial(category, template, sel, catalog)
  const print = resolvePrintSpec(category, template, sel, catalog)
  const finishes = Result.accumulate(sel.finishes.map(fs => resolveFinish(category, template, fs, catalog)))
  if (!material.ok || !print.ok || !finishes.ok) return failures(material, print, finishes)

  const geometry = resolveComponentGeometry(sel.key, material.value, template.printable, specs)
  if (!geometry.ok) return fail(geometry.error)
  return ok({
    key: sel.key,
    material: material.value,
    print: print.value,
    finishes: finishes.value,
    geometry: geometry.value,
  })
}

function resolveMaterial(
  category: ProductCategory,
  template: ComponentTemplate,
  { key, materialId }: ComponentSelection,
  catalog: ProductCatalog,
): Validated<Material> {
  const material = lookup(catalog.materials, materialId)
  if (!material) return fail({ _tag: 'MaterialNotFound', materialId })
  if (!material.enabled) return fail({ _tag: 'MaterialDisabled', materialId })
  if (!template.allowedMaterialIds.includes(materialId))
    return fail({ _tag: 'MaterialNotAllowed', categoryId: category.id, key, materialId })
  return ok(material)
}

function resolvePrintSpec(
  category: ProductCategory,
  template: ComponentTemplate,
  { key, printingMethodId: methodId, inkConfiguration: ink }: ComponentSelection,
  catalog: ProductCatalog,
): Validated<PrintSpec | undefined> {
  if (!template.printable) return methodId || ink ? fail({ _tag: 'UnexpectedPrintSpec', key }) : ok(undefined)
  if (!methodId || !ink) return fail({ _tag: 'MissingPrintSpec', key })

  const method = lookup(catalog.printingMethods, methodId)
  if (!method) return fail({ _tag: 'PrintingMethodNotFound', methodId })
  if (!method.enabled) return fail({ _tag: 'PrintingMethodDisabled', methodId })

  const errors: CatalogError[] = []
  const allowed = template.allowedPrintingMethodIds ?? category.allowedPrintingMethodIds
  if (allowed.length > 0 && !allowed.includes(methodId))
    errors.push({ _tag: 'PrintingMethodNotAllowed', categoryId: category.id, key, methodId })
  const actual = InkConfiguration.maxChannelsPerSide(ink)
  const maxAllowed = method.maxColorsPerSide
  if (maxAllowed !== undefined && actual > maxAllowed)
    errors.push({ _tag: 'InkExceedsMethodColorLimit', methodId, key, actual, maxAllowed })
  if (InkConfiguration.isDoubleSided(ink) && !method.supportsDoubleSided)
    errors.push({ _tag: 'DoubleSidedNotSupported', methodId, key })
  for (const special of InkConfiguration.allSpecialInks(ink))
    if (!method.supportedSpecialInks.includes(special))
      errors.push({ _tag: 'UnsupportedSpecialInk', methodId, key, ink: special })
  return unless(errors, { printingMethod: method, ink })
}

function resolveFinish(
  category: ProductCategory,
  template: ComponentTemplate,
  { finishId, requestedSide, params }: FinishSelection,
  catalog: ProductCatalog,
): Validated<SelectedFinish> {
  const finish = lookup(catalog.finishes, finishId)
  if (!finish) return fail({ _tag: 'FinishNotFound', finishId })
  if (!finish.enabled) return fail({ _tag: 'FinishDisabled', finishId })

  const side = resolveFinishSide(finish, requestedSide)
  const errors: CatalogError[] = []
  if (!template.allowedFinishIds.includes(finishId))
    errors.push({ _tag: 'FinishNotAllowed', categoryId: category.id, key: template.key, finishId })
  if (!side.ok) errors.push(side.error)
  for (const detail of paramErrors(finish.paramSchema, params))
    errors.push({ _tag: 'InvalidFinishParameters', finishId, detail })
  return unless(errors, { finish, appliedSide: Result.toOption(side), params })
}

function resolveFinishSide(
  { id, sidePolicy }: Finish,
  requested: FinishSide | undefined,
): Result<FinishSide | undefined, Case<CatalogError, 'InvalidFinishSide'>> {
  switch (sidePolicy._tag) {
    case 'NotApplicable':
      return requested ? invalidSide(id, `Finish does not accept a side (${requested})`) : ok(undefined)
    case 'Fixed':
      return requested && requested !== sidePolicy.side
        ? invalidSide(id, `Side is fixed to ${sidePolicy.side}, got ${requested}`)
        : ok(sidePolicy.side)
    case 'Selectable': {
      const chosen = requested ?? sidePolicy.default
      return sidePolicy.allowed.includes(chosen)
        ? ok(chosen)
        : invalidSide(id, `Side ${chosen} not in allowed set ${show(sidePolicy.allowed)}`)
    }
  }
}

const invalidSide = (finishId: FinishId, detail: string) =>
  err({ _tag: 'InvalidFinishSide' as const, finishId, detail })

/** Why `params` do not satisfy the finish's parameter schema; empty when they do. */
function paramErrors(schema: FinishParamSchema, params: FinishParams | undefined): string[] {
  if (schema._tag === 'NoParams') return params ? [`Finish accepts no parameters, got ${show(params)}`] : []
  if (!params) return [`Missing required parameters for schema ${show(schema)}`]

  const between = (what: string, value: number, unit: string, min: number, max: number): string[] =>
    value >= min && value <= max ? [] : [`${what} ${value}${unit} not in [${min}, ${max}]`]
  const oneOf = <A>(what: string, value: A, unit: string, allowed: readonly A[]): string[] =>
    allowed.includes(value) ? [] : [`${what} ${value}${unit} not in ${show(allowed)}`]

  if (schema._tag === 'RoundCornersSchema' && params._tag === 'RoundCorners')
    return [
      ...oneOf('cornerCount', params.cornerCount, '', schema.allowedCornerCounts),
      ...between('radiusMm', params.radiusMm, '', schema.minRadiusMm, schema.maxRadiusMm),
    ]
  if (schema._tag === 'FoilColorSchema' && params._tag === 'FoilStamping')
    return oneOf('Foil color', params.color, '', schema.allowedColors)
  if (schema._tag === 'GrommetSpacingSchema' && params._tag === 'Grommets')
    return oneOf('Grommet spacing', params.spacingMm, 'mm', schema.allowedSpacingsMm)
  if (schema._tag === 'PerforationSchema' && params._tag === 'Perforation')
    return between('Perforation pitch', params.pitchMm, 'mm', schema.minPitchMm, schema.maxPitchMm)
  if (schema._tag === 'CreaseCountSchema' && params._tag === 'Scoring')
    return between('Crease count', params.creaseCount, '', schema.minCreases, schema.maxCreases)
  if (schema._tag === 'LinearLengthSchema' && params._tag === 'LinearLength') {
    const { lengthMeters } = params
    return lengthMeters.gte(schema.minMeters) && lengthMeters.lte(schema.maxMeters)
      ? []
      : [`Length ${lengthMeters}m not in [${schema.minMeters}, ${schema.maxMeters}]`]
  }
  return [`Parameter ${show(params)} does not match schema ${show(schema)}`]
}

/** Compact text for error details: `RoundCorners(3,20)`, `Set(Front, Both)`. */
function show(value: unknown): string {
  if (Array.isArray(value)) return `Set(${value.map(show).join(', ')})`
  if (typeof value !== 'object' || value === null || Decimals.isDecimal(value)) return String(value)
  const { _tag, ...fields } = value as { _tag: string }
  const args = Object.values(fields)
  return args.length === 0 ? _tag : `${_tag}(${args.map(show).join(',')})`
}
