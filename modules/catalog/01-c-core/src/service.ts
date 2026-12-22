import type {
  AsyncResult,
  Case,
  CategoryId,
  ComponentKey,
  Decimal,
  DomainEvent,
  FinishId,
  MaterialId,
  PrintingMethodId,
  Version,
} from '@mpb/shared'
import type { ConfigurationResult, ConfigureProductCmd } from './configuration.ts'
import type { CatalogError } from './errors.ts'
import type { Finish, FinishType } from './finishes.ts'
import type { Material } from './materials.ts'
import type { PrintingMethod } from './printing.ts'
import type { ProductCatalog, ProductCategory, ShowcaseListing } from './product-catalog.ts'
import type { CompatibilityRule, CompatibilityRuleset, RuleId } from './rules.ts'

export type CatalogPublished = DomainEvent & {
  readonly _tag: 'CatalogPublished'
  readonly catalogVersion: Version
  readonly rulesetVersion: Version
}

export type CatalogService = {
  getCatalog(): Promise<ProductCatalog>
  getCategory(id: CategoryId): AsyncResult<ProductCategory, Case<CatalogError, 'CategoryNotFound'>>
  getMaterial(id: MaterialId): AsyncResult<Material, Case<CatalogError, 'MaterialNotFound'>>
  getFinish(id: FinishId): AsyncResult<Finish, Case<CatalogError, 'FinishNotFound'>>
  getPrintingMethod(id: PrintingMethodId): AsyncResult<PrintingMethod, Case<CatalogError, 'PrintingMethodNotFound'>>

  /** Finishes compatible with a partial component selection, judged by the same rule engine as [[configure]]. */
  compatibleFinishes(
    categoryId: CategoryId,
    componentKey: ComponentKey,
    materialId: MaterialId,
    printingMethodId: PrintingMethodId | undefined,
    alreadySelectedFinishIds?: readonly FinishId[],
  ): AsyncResult<Finish[], CatalogError>

  /** Effective numeric upper bounds of parameterised finishes (e.g. maximum creases), derived from the rules so the UI
   * never duplicates them.
   */
  finishParameterLimits(
    categoryId: CategoryId,
    componentKey: ComponentKey,
    materialId: MaterialId,
    printingMethodId?: PrintingMethodId,
  ): AsyncResult<Partial<Record<FinishType, Decimal>>, CatalogError>

  /** Several failures arrive together as `ConfigurationValidationFailed`, a single one as itself. */
  configure(cmd: ConfigureProductCmd): AsyncResult<ConfigurationResult, CatalogError>

  // Administration: every edit publishes a new version of the catalog or ruleset, which is returned.
  getRuleset(): Promise<CompatibilityRuleset>
  upsertCategory(category: ProductCategory): AsyncResult<ProductCatalog, CatalogError>
  deleteCategory(id: CategoryId): AsyncResult<ProductCatalog, CatalogError>
  upsertMaterial(material: Material): AsyncResult<ProductCatalog, CatalogError>
  deleteMaterial(id: MaterialId): AsyncResult<ProductCatalog, CatalogError>
  upsertFinish(finish: Finish): AsyncResult<ProductCatalog, CatalogError>
  deleteFinish(id: FinishId): AsyncResult<ProductCatalog, CatalogError>
  upsertPrintingMethod(method: PrintingMethod): AsyncResult<ProductCatalog, CatalogError>
  deletePrintingMethod(id: PrintingMethodId): AsyncResult<ProductCatalog, CatalogError>
  upsertShowcaseListing(listing: ShowcaseListing): AsyncResult<ProductCatalog, CatalogError>
  deleteShowcaseListing(categoryId: CategoryId): AsyncResult<ProductCatalog, CatalogError>
  upsertRule(rule: CompatibilityRule): AsyncResult<CompatibilityRuleset, CatalogError>
  deleteRule(id: RuleId): AsyncResult<CompatibilityRuleset, CatalogError>
}
