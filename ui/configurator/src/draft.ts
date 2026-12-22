import type { ArtworkSubmissionView } from '@mpb/artwork-core'
import {
  type CategoryPreset,
  type ComponentTemplate,
  type ConfigureProductCmd,
  type FinishParamSchema,
  type FinishParams,
  type FinishSelection,
  InkConfiguration,
  type PresetId,
  type ProductCatalog,
  ProductCategory,
  type ProductSpecs,
} from '@mpb/catalog-core'
import {
  absurd,
  type CategoryId,
  ComponentKey,
  Decimals,
  type DesignId,
  Dimension2D,
  deepEqual,
  type ManufacturingSpeed,
  type MaterialId,
  type PrintingMethodId,
  Quantity,
  VersionCount,
} from '@mpb/shared'

/** The configuration of one component of the product being configured. */
export type DraftComponent = {
  key: ComponentKey
  materialId: MaterialId
  printingMethodId?: PrintingMethodId | undefined
  inkConfiguration?: InkConfiguration | undefined
  finishes: FinishSelection[]
}

/** Everything the shopper has configured. */
export type DraftConfig = {
  categoryId: CategoryId
  activePresetId?: PresetId | undefined
  activeComponentKey: ComponentKey
  components: DraftComponent[]
  specs: ProductSpecs
  speed: ManufacturingSpeed
  /** Attached draft artwork per component. */
  artworks: Readonly<Record<string, ArtworkSubmissionView>>
  /** The artworks among them designed in the Visual Editor (re-openable with "Edit design"). */
  designs: Readonly<Record<string, DesignId>>
}

type Entry = { enabled: boolean }
/** The catalog entry of `id` while it is enabled. */
export const enabledEntry = <V extends Entry>(entries: Readonly<Record<string, V>>, id: string): V | undefined => {
  const entry = Object.hasOwn(entries, id) ? entries[id] : undefined
  return entry?.enabled ? entry : undefined
}

const keysOf = <K extends string>(entries: Readonly<Record<string, unknown>>): K[] => Object.keys(entries) as K[]

/** The first category in showcase order that can be ordered. */
export function firstEnabledCategory(catalog: ProductCatalog): ProductCategory | undefined {
  const listed = Object.values(catalog.showcases)
    .filter(s => s.enabled)
    .sort((a, b) => a.sortOrder - b.sortOrder)
  for (const { categoryId } of listed) {
    const category = enabledEntry(catalog.categories, categoryId)
    if (category) return category
  }
  return Object.values(catalog.categories).find(c => c.enabled)
}

/** Whether everything a preset uses is enabled. */
export const isPresetAvailable = (preset: CategoryPreset, catalog: ProductCatalog): boolean =>
  preset.components.every(
    c =>
      enabledEntry(catalog.materials, c.materialId) &&
      (c.printingMethodId === undefined || enabledEntry(catalog.printingMethods, c.printingMethodId)) &&
      c.finishes.every(f => enabledEntry(catalog.finishes, f.finishId)),
  )

/** The printing methods a component may use: its own, else the category's, else all. */
export function allowedMethodIds(
  catalog: ProductCatalog,
  category: ProductCategory,
  template: ComponentTemplate | undefined,
): PrintingMethodId[] {
  const ids = template?.allowedPrintingMethodIds ?? category.allowedPrintingMethodIds
  return ids.length > 0 ? ids : keysOf(catalog.printingMethods)
}

/** Whether two drafts configure the same priced product. */
export const samePricing = (a: DraftConfig, b: DraftConfig): boolean =>
  a.categoryId === b.categoryId &&
  a.speed === b.speed &&
  deepEqual(a.components, b.components) &&
  deepEqual(a.specs, b.specs)

const newDraft = (
  draft: Omit<DraftConfig, 'activeComponentKey' | 'artworks' | 'designs' | 'speed'> & { speed?: ManufacturingSpeed },
): DraftConfig => ({
  speed: 'Standard',
  ...draft,
  activeComponentKey: draft.components[0]?.key ?? ComponentKey.Main,
  artworks: {},
  designs: {},
})

/** The draft of a validated configuration (cart line, assistant proposal): no preset, no artworks. */
export const draftFromCmd = (cmd: ConfigureProductCmd, speed: ManufacturingSpeed): DraftConfig =>
  newDraft({ categoryId: cmd.categoryId, components: cmd.components, specs: cmd.specs, speed })

export const draftFromPreset = (category: ProductCategory, preset: CategoryPreset): DraftConfig =>
  newDraft({
    categoryId: category.id,
    activePresetId: preset.id,
    components: preset.components,
    specs: preset.defaultSpecs,
  })

/** The category's first available preset, or sensible defaults when it has none. */
export function initialDraftForCategory(category: ProductCategory, catalog: ProductCatalog): DraftConfig {
  const preset = category.presets.find(p => isPresetAvailable(p, catalog))
  if (preset) return draftFromPreset(category, preset)

  const { requiresFoldedDimensions, requiresBinding, requiresOrientation } = category.specRequirements
  const component = (template: ComponentTemplate): DraftComponent => {
    const materials = template.allowedMaterialIds
    const methods = allowedMethodIds(catalog, category, template)
    return {
      key: template.key,
      materialId:
        materials.find(id => enabledEntry(catalog.materials, id)) ??
        materials[0] ??
        (keysOf(catalog.materials)[0] as MaterialId),
      printingMethodId: template.printable
        ? (methods.find(id => enabledEntry(catalog.printingMethods, id)) ?? methods[0])
        : undefined,
      inkConfiguration: template.printable ? InkConfiguration.cmyk4_0 : undefined,
      finishes: [],
    }
  }
  return newDraft({
    categoryId: category.id,
    components: category.components.map(component),
    specs: {
      dimensions: requiresFoldedDimensions
        ? { _tag: 'Folded2D', finishedSize: Dimension2D.A5, foldType: 'Half' }
        : { _tag: 'Flat2D', size: Dimension2D.A5 },
      quantity: Quantity.unsafe(100),
      versionCount: VersionCount.single,
      orientation: requiresOrientation ? 'Portrait' : undefined,
      binding: requiresBinding ? { method: 'SaddleStitch', totalPages: 16, selfCover: false } : undefined,
      deliveryFormat: { _tag: 'CutSingles' },
    },
  })
}

/** `draft` without what `catalog` no longer offers: disabled materials and printing methods are replaced by an enabled
 * one, disabled finishes and presets dropped; a disabled category starts over with the first enabled one.
 */
export function adaptToCatalog(draft: DraftConfig, catalog: ProductCatalog): DraftConfig {
  const category = enabledEntry(catalog.categories, draft.categoryId)
  if (!category) {
    const fallback = firstEnabledCategory(catalog)
    return fallback ? initialDraftForCategory(fallback, catalog) : draft
  }
  const component = (c: DraftComponent): DraftComponent => {
    const template = ProductCategory.templateFor(category, c.key)
    const material = (id: MaterialId) => enabledEntry(catalog.materials, id)
    const method = (id: PrintingMethodId | undefined) =>
      id !== undefined && enabledEntry(catalog.printingMethods, id) !== undefined
    return {
      ...c,
      materialId: material(c.materialId)
        ? c.materialId
        : ((template?.allowedMaterialIds ?? keysOf<MaterialId>(catalog.materials)).find(material) ?? c.materialId),
      printingMethodId:
        template?.printable === false
          ? undefined
          : method(c.printingMethodId)
            ? c.printingMethodId
            : allowedMethodIds(catalog, category, template).find(method),
      finishes: c.finishes.filter(f => enabledEntry(catalog.finishes, f.finishId)),
    }
  }
  const preset = category.presets.find(p => p.id === draft.activePresetId)
  return {
    ...draft,
    activePresetId: preset && isPresetAvailable(preset, catalog) ? preset.id : undefined,
    components: draft.components.map(component),
  }
}

/** The parameters a finish starts with when it is added. */
export function defaultParamsFor(schema: FinishParamSchema): FinishParams | undefined {
  switch (schema._tag) {
    case 'NoParams':
      return undefined
    case 'RoundCornersSchema':
      return {
        _tag: 'RoundCorners',
        cornerCount: schema.allowedCornerCounts.length > 0 ? Math.max(...schema.allowedCornerCounts) : 4,
        radiusMm: Math.max(schema.minRadiusMm, 3),
      }
    case 'FoilColorSchema':
      return { _tag: 'FoilStamping', color: schema.allowedColors[0] ?? 'Gold' }
    case 'GrommetSpacingSchema':
      return {
        _tag: 'Grommets',
        spacingMm: schema.allowedSpacingsMm.length > 0 ? Math.min(...schema.allowedSpacingsMm) : 500,
      }
    case 'PerforationSchema':
      return { _tag: 'Perforation', pitchMm: Math.max(schema.minPitchMm, 50) }
    case 'LinearLengthSchema':
      return { _tag: 'LinearLength', lengthMeters: Decimals.max(schema.minMeters, Decimals.one) }
    case 'CreaseCountSchema':
      return { _tag: 'Scoring', creaseCount: Math.max(schema.minCreases, 1) }
    default:
      return absurd(schema)
  }
}
