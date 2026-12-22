import {
  absurd,
  CategoryId,
  ComponentKey,
  Dimension2D,
  FinishId,
  LocalizedString,
  list,
  MaterialId,
  PrintingMethodId,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import { SpecialInk } from './printing.ts'
import { RuleId } from './rules.ts'

const single = [
  variant('CategoryNotFound', { categoryId: CategoryId }),
  variant('MaterialNotFound', { materialId: MaterialId }),
  variant('FinishNotFound', { finishId: FinishId }),
  variant('PrintingMethodNotFound', { methodId: PrintingMethodId }),
  variant('CategoryDisabled', { categoryId: CategoryId }),
  variant('MaterialDisabled', { materialId: MaterialId }),
  variant('FinishDisabled', { finishId: FinishId }),
  variant('PrintingMethodDisabled', { methodId: PrintingMethodId }),
  variant('MissingRequiredComponent', { categoryId: CategoryId, key: ComponentKey }),
  variant('UnexpectedComponent', { categoryId: CategoryId, key: ComponentKey }),
  variant('DuplicateComponent', { key: ComponentKey }),
  variant('MaterialNotAllowed', { categoryId: CategoryId, key: ComponentKey, materialId: MaterialId }),
  variant('FinishNotAllowed', { categoryId: CategoryId, key: ComponentKey, finishId: FinishId }),
  variant('PrintingMethodNotAllowed', { categoryId: CategoryId, key: ComponentKey, methodId: PrintingMethodId }),
  variant('MissingPrintSpec', { key: ComponentKey }),
  variant('UnexpectedPrintSpec', { key: ComponentKey }),
  variant('InkExceedsMethodColorLimit', {
    methodId: PrintingMethodId,
    key: ComponentKey,
    actual: z.int(),
    maxAllowed: z.int(),
  }),
  variant('DoubleSidedNotSupported', { methodId: PrintingMethodId, key: ComponentKey }),
  variant('UnsupportedSpecialInk', { methodId: PrintingMethodId, key: ComponentKey, ink: SpecialInk }),
  variant('InvalidFinishSide', { finishId: FinishId, detail: z.string() }),
  variant('InvalidFinishParameters', { finishId: FinishId, detail: z.string() }),
  variant('MissingRequiredSpecification', { categoryId: CategoryId, specName: z.string() }),
  variant('FlatSizeExceedsAllStockFormats', { key: ComponentKey, materialId: MaterialId, flatSize: Dimension2D }),
  variant('RuleViolation', { ruleId: RuleId, reason: LocalizedString }),
  variant('RuleNotFound', { ruleId: RuleId }),
  variant('EntityInUse', { entityType: z.string(), entityId: z.string(), usedBy: list(z.string()) }),
] as const

/** Typed domain errors of the catalog & configuration context. */
export type CatalogError =
  z.infer<(typeof single)[number]> | { _tag: 'ConfigurationValidationFailed'; errors: CatalogError[] }

const catalogError: z.ZodType<CatalogError> = tagged(
  ...single,
  variant('ConfigurationValidationFailed', {
    errors: z.array(z.lazy((): z.ZodType<CatalogError> => catalogError)).min(1),
  }),
)

const message = (e: CatalogError): string => {
  switch (e._tag) {
    case 'CategoryNotFound':
      return `Category '${e.categoryId}' not found`
    case 'MaterialNotFound':
      return `Material '${e.materialId}' not found`
    case 'FinishNotFound':
      return `Finish '${e.finishId}' not found`
    case 'PrintingMethodNotFound':
      return `Printing method '${e.methodId}' not found`
    case 'CategoryDisabled':
      return `Category '${e.categoryId}' is currently disabled`
    case 'MaterialDisabled':
      return `Material '${e.materialId}' is currently disabled`
    case 'FinishDisabled':
      return `Finish '${e.finishId}' is currently disabled`
    case 'PrintingMethodDisabled':
      return `Printing method '${e.methodId}' is currently disabled`
    case 'MissingRequiredComponent':
      return `Category '${e.categoryId}' requires component '${e.key}'`
    case 'UnexpectedComponent':
      return `Component '${e.key}' is not defined for category '${e.categoryId}'`
    case 'DuplicateComponent':
      return `Duplicate component '${e.key}' in configuration`
    case 'MaterialNotAllowed':
      return `Material '${e.materialId}' is not allowed for '${e.categoryId}/${e.key}'`
    case 'FinishNotAllowed':
      return `Finish '${e.finishId}' is not allowed for '${e.categoryId}/${e.key}'`
    case 'PrintingMethodNotAllowed':
      return `Printing method '${e.methodId}' is not allowed for '${e.categoryId}/${e.key}'`
    case 'MissingPrintSpec':
      return `Printable component '${e.key}' requires printing method and ink configuration`
    case 'UnexpectedPrintSpec':
      return `Non-printable component '${e.key}' must not carry printing method or ink`
    case 'InkExceedsMethodColorLimit':
      return `Ink colors (${e.actual}) on '${e.key}' exceed method '${e.methodId}' limit (${e.maxAllowed})`
    case 'DoubleSidedNotSupported':
      return `Printing method '${e.methodId}' does not support double-sided printing on '${e.key}'`
    case 'UnsupportedSpecialInk':
      return `Printing method '${e.methodId}' does not support special ink ${e.ink} on '${e.key}'`
    case 'InvalidFinishSide':
      return `Invalid finish side for '${e.finishId}': ${e.detail}`
    case 'InvalidFinishParameters':
      return `Invalid finish parameters for '${e.finishId}': ${e.detail}`
    case 'MissingRequiredSpecification':
      return `Category '${e.categoryId}' requires specification: ${e.specName}`
    case 'FlatSizeExceedsAllStockFormats':
      return `Flat size ${e.flatSize.width}×${e.flatSize.height}mm on '${e.key}' exceeds all stock formats of '${e.materialId}'`
    case 'RuleViolation':
      return `Rule '${e.ruleId}' violated: ${LocalizedString.text(e.reason, 'En')}`
    case 'RuleNotFound':
      return `Rule '${e.ruleId}' not found`
    case 'EntityInUse':
      return `Cannot delete ${e.entityType} '${e.entityId}': still referenced by ${e.usedBy.join(', ')}`
    case 'ConfigurationValidationFailed':
      return `Configuration failed with ${e.errors.length} error(s): ${e.errors.map(message).join('; ')}`
    default:
      return absurd(e)
  }
}
export const CatalogError = Object.assign(catalogError, { message })
