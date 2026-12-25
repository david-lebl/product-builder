import {
  type Brand,
  CategoryId,
  ComponentKey,
  dict,
  FinishId,
  idType,
  LocalizedString,
  list,
  MaterialId,
  PrintingMethodId,
  Version,
} from '@mpb/shared'
import { z } from 'zod'
import { Finish, FinishSelection } from './finishes.ts'
import { Material } from './materials.ts'
import { InkConfiguration, PrintingMethod } from './printing.ts'
import { ProductSpecs } from './specs.ts'

export type PresetId = Brand<string, 'PresetId'>
export const PresetId = idType<PresetId>('PresetId')

export const ComponentTemplate = z.object({
  key: ComponentKey,
  label: LocalizedString,
  required: z.boolean().default(true),
  printable: z.boolean().default(true),
  allowedMaterialIds: list(MaterialId),
  allowedFinishIds: list(FinishId),
  /** Overrides the category's `allowedPrintingMethodIds`. */
  allowedPrintingMethodIds: z.array(PrintingMethodId).optional(),
})
export type ComponentTemplate = z.infer<typeof ComponentTemplate>

export const SpecRequirements = z.object({
  requiresFoldedDimensions: z.boolean().default(false),
  requiresBinding: z.boolean().default(false),
  requiresOrientation: z.boolean().default(false),
})
export type SpecRequirements = z.infer<typeof SpecRequirements>

export const ComponentPreset = z.object({
  key: ComponentKey,
  materialId: MaterialId,
  printingMethodId: PrintingMethodId.optional(),
  inkConfiguration: InkConfiguration.optional(),
  finishes: list(FinishSelection),
})
export type ComponentPreset = z.infer<typeof ComponentPreset>

export const CategoryPreset = z.object({
  id: PresetId,
  name: LocalizedString,
  description: LocalizedString.optional(),
  components: z.array(ComponentPreset).min(1),
  defaultSpecs: ProductSpecs,
})
export type CategoryPreset = z.infer<typeof CategoryPreset>

const productCategory = z.object({
  id: CategoryId,
  name: LocalizedString,
  components: z.array(ComponentTemplate).min(1),
  specRequirements: SpecRequirements.prefault({}),
  /** Empty = every method. */
  allowedPrintingMethodIds: list(PrintingMethodId),
  presets: list(CategoryPreset),
  description: LocalizedString.optional(),
  enabled: z.boolean().default(true),
})
export type ProductCategory = z.infer<typeof productCategory>
export const ProductCategory = Object.assign(productCategory, {
  templateFor: (c: ProductCategory, key: ComponentKey): ComponentTemplate | undefined =>
    c.components.find(t => t.key === key),
  isMultiComponent: (c: ProductCategory): boolean => c.components.length > 1,
})

export const CatalogGroup = z.enum(['Sheet', 'LargeFormat', 'Bound', 'Specialty', 'Promotional'])
export type CatalogGroup = z.infer<typeof CatalogGroup>

export const ShowcaseListing = z.object({
  categoryId: CategoryId,
  group: CatalogGroup,
  tagline: LocalizedString,
  detailedDescription: LocalizedString,
  sortOrder: z.int().default(0),
  imageUrl: z.string().optional(),
  enabled: z.boolean().default(true),
})
export type ShowcaseListing = z.infer<typeof ShowcaseListing>

/** The versioned catalog document; every map is keyed by the id of its values. */
export const ProductCatalog = z.object({
  version: Version,
  categories: dict(ProductCategory),
  materials: dict(Material),
  finishes: dict(Finish),
  printingMethods: dict(PrintingMethod),
  showcases: dict(ShowcaseListing),
})
export type ProductCatalog = z.infer<typeof ProductCatalog>
