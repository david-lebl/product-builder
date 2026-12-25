import {
  type CategoryPreset,
  type ComponentSelection,
  type ComponentTemplate,
  ConfigurationId,
  type Finish,
  type FinishSelection,
  type FinishSide,
  FinishType,
  InkConfiguration,
  type Material,
  MaterialWeight,
  type ProductCatalog,
  ProductCategory,
  SideInk,
} from '@mpb/catalog-core'
import { absurd, type ComponentKey, LocalizedString, Quantity } from '@mpb/shared'
import { ConfiguratorController } from '@mpb/ui-configurator'
import type { AssistantDraft } from './models.ts'
import {
  type DemoProduct,
  demoProducts,
  type FinishChoice,
  fold,
  type Look,
  type Parsed,
  type Sides,
} from './parsed-message.ts'

/** Catalog lookups of the scripted assistant: by attributes, not by hard-coded ids. */

export const AssistantConfigurationId = ConfigurationId.unsafe('cfg-assistant')

const byId = (a: { id: string }, b: { id: string }): number => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0)

export function findCategory(catalog: ProductCatalog, product: DemoProduct): ProductCategory | undefined {
  const names = demoProducts.find(p => p.product === product)!.categoryNames
  return Object.values(catalog.categories)
    .filter(c => c.enabled)
    .sort(byId)
    .find(c => {
      const [en, cs] = [fold(LocalizedString.text(c.name, 'En')), fold(LocalizedString.text(c.name, 'Cs'))]
      return names.some(n => en.includes(n) || cs.includes(n))
    })
}

export const allowedFinishes = (catalog: ProductCatalog, template: ComponentTemplate | undefined): Finish[] =>
  (template?.allowedFinishIds ?? [])
    .flatMap(id => catalog.finishes[id] ?? [])
    .filter(f => f.enabled)
    .sort(byId)

/** The rounded-corners finish the component `key` of `cat` allows. */
export const cornersFinish = (catalog: ProductCatalog, cat: ProductCategory, key: ComponentKey): Finish | undefined =>
  allowedFinishes(catalog, ProductCategory.templateFor(cat, key)).find(f => f.finishType === 'RoundCorners')

/** The finish for a choice among the finishes the category's main component allows. Gloss and matte lamination share a
 * finish type, so they are told apart by the catalog's English name.
 */
export function resolveFinish(catalog: ProductCatalog, cat: ProductCategory, choice: FinishChoice): Finish | undefined {
  const finishes = allowedFinishes(catalog, cat.components[0])
  const lamination = (word: string) =>
    finishes.find(f => f.finishType === 'Lamination' && fold(LocalizedString.text(f.name, 'En')).includes(word))
  switch (choice) {
    case 'GlossLamination':
      return lamination('gloss')
    case 'MatteLamination':
      return lamination('matt')
    case 'SpotUv':
      return finishes.find(f => f.finishType === 'UVCoating')
    case 'SoftTouch':
      return finishes.find(f => f.finishType === 'SoftTouchCoating')
    case 'GoldFoil':
      return finishes.find(
        f =>
          f.finishType === 'FoilStamping' &&
          (f.paramSchema._tag !== 'FoilColorSchema' || f.paramSchema.allowedColors.includes('Gold')),
      )
    case 'NoFinish':
      return undefined
    default:
      return absurd(choice)
  }
}

/** Surface and decorative finishes: the "look" a finish choice replaces (structural ones such as rounded corners or
 * kiss-cut stay).
 */
const isLook = (f: Finish): boolean => ['Surface', 'Decorative'].includes(FinishType.category(f.finishType))

export const withoutLook = (catalog: ProductCatalog, finishes: readonly FinishSelection[]): FinishSelection[] =>
  finishes.filter(s => {
    const finish = catalog.finishes[s.finishId]
    return !finish || !isLook(finish)
  })

function sideFor(f: Finish, twoSided: boolean): FinishSide | undefined {
  const policy = f.sidePolicy
  switch (policy._tag) {
    case 'NotApplicable':
      return undefined
    case 'Fixed':
      return policy.side
    case 'Selectable': {
      // A lamination covers every printed side; a highlight (UV, foil) goes on the front.
      const coversAll = f.finishType === 'Lamination' || f.finishType === 'SoftTouchCoating'
      if (coversAll && twoSided && policy.allowed.includes('Both')) return 'Both'
      return policy.allowed.includes('Front') ? 'Front' : policy.default
    }
    default:
      return absurd(policy)
  }
}

export const selectionFor = (f: Finish, choice: FinishChoice, twoSided: boolean): FinishSelection => ({
  finishId: f.id,
  requestedSide: sideFor(f, twoSided),
  params:
    choice === 'GoldFoil'
      ? { _tag: 'FoilStamping', color: 'Gold' }
      : ConfiguratorController.defaultParamsFor(f.paramSchema),
})

function matchesStyle(style: Look, m: Material): boolean {
  switch (style) {
    case 'Shiny':
      return m.surfaceCoating === 'CoatedGloss'
    case 'Matte':
      return m.surfaceCoating === 'CoatedMatte' || m.surfaceCoating === 'CoatedSilk'
    case 'Eco':
      return (
        m.properties.includes('Recyclable') &&
        (m.surfaceCoating === 'NaturalTextured' || m.surfaceCoating === 'Uncoated')
      )
    default:
      return absurd(style)
  }
}

const grammage = (m: Material | undefined): number | undefined =>
  m?.weight._tag === 'Grammage' ? MaterialWeight.grammageGsm(m.weight) : undefined

const isDoubleSided = (ink: InkConfiguration | undefined): boolean =>
  ink !== undefined && InkConfiguration.isDoubleSided(ink)

/** The preset closest to what was asked: its stock matches the style, its sides match (the first one on a tie). */
export function closestPreset(
  catalog: ProductCatalog,
  presets: readonly CategoryPreset[],
  slots: Parsed,
): CategoryPreset {
  const score = (p: CategoryPreset): number => {
    const main = p.components[0]!
    const material = catalog.materials[main.materialId]
    const style = slots.style !== undefined && material !== undefined && matchesStyle(slots.style, material)
    const sides = slots.sides !== undefined && isDoubleSided(main.inkConfiguration) === (slots.sides === 'Both')
    return (style ? 2 : 0) + (sides ? 1 : 0)
  }
  return presets.reduce((best, p) => (score(p) > score(best) ? p : best))
}

/** Self-adhesive stock and single-sided printing methods print on one side only: no need to ask. */
export function singleSidedOnly(catalog: ProductCatalog, preset: CategoryPreset): boolean {
  const main = preset.components[0]!
  const method = main.printingMethodId && catalog.printingMethods[main.printingMethodId]
  return (
    (catalog.materials[main.materialId]?.properties.includes('SelfAdhesive') ?? false) ||
    (method !== undefined && !method.supportsDoubleSided)
  )
}

export const presetSides = (preset: CategoryPreset): Sides =>
  isDoubleSided(preset.components[0]!.inkConfiguration) ? 'Both' : 'One'

/** The preset's stock when it suits `style`, else the closest suitable one the component allows. */
function materialFor(
  catalog: ProductCatalog,
  template: ComponentTemplate | undefined,
  presetMaterial: Material | undefined,
  style: Look,
): Material | undefined {
  if (presetMaterial && matchesStyle(style, presetMaterial)) return presetMaterial
  const target = grammage(presetMaterial) ?? 300
  const rank = (m: Material): readonly [number, number] => {
    const gsm = grammage(m)
    return [
      style === 'Eco' && m.surfaceCoating !== 'NaturalTextured' ? 1 : 0,
      gsm === undefined ? Number.MAX_SAFE_INTEGER : Math.abs(gsm - target),
    ]
  }
  return (template?.allowedMaterialIds ?? [])
    .flatMap(id => catalog.materials[id] ?? [])
    .filter(m => m.enabled && matchesStyle(style, m))
    .sort((a, b) => {
      const [[coatingA, distanceA], [coatingB, distanceB]] = [rank(a), rank(b)]
      return coatingA - coatingB || distanceA - distanceB || byId(a, b)
    })[0]
}

/** What replaces a preset's surface and decorative finishes: nothing given keeps them, `'None'` drops them. */
export type LookFinish = { choice: FinishChoice; finish: Finish } | 'None'

/** The preset with the asked quantity, sides, a stock of the asked style and the chosen look. */
export function buildFromPreset(
  catalog: ProductCatalog,
  cat: ProductCategory,
  preset: CategoryPreset,
  wanted: { style?: Look | undefined; quantity: number; sides: Sides; look?: LookFinish | undefined },
): AssistantDraft {
  const { style, sides, look } = wanted
  const main = preset.components[0]!
  const material =
    style && materialFor(catalog, ProductCategory.templateFor(cat, main.key), catalog.materials[main.materialId], style)
  const printed = main.inkConfiguration
  const ink =
    printed &&
    (sides === 'One'
      ? { front: printed.front, back: SideInk.blank }
      : isDoubleSided(printed)
        ? printed
        : { front: printed.front, back: printed.front })
  const structural = withoutLook(catalog, main.finishes)
  const finishes =
    look === undefined
      ? main.finishes
      : look === 'None'
        ? structural
        : [...structural, selectionFor(look.finish, look.choice, isDoubleSided(ink))]
  const selection: ComponentSelection = {
    key: main.key,
    materialId: material?.id ?? main.materialId,
    printingMethodId: main.printingMethodId,
    inkConfiguration: ink,
    finishes,
  }
  return {
    cmd: {
      configurationId: AssistantConfigurationId,
      categoryId: cat.id,
      components: [selection, ...preset.components.slice(1)],
      specs: { ...preset.defaultSpecs, quantity: Quantity.unsafe(wanted.quantity) },
    },
    speed: 'Standard',
  }
}
