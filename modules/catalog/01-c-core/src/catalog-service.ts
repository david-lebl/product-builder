import {
  type AsyncResult,
  type Case,
  type CategoryId,
  err,
  ok,
  type PrintingMethodId,
  type Result,
  Version,
} from '@mpb/shared'
import type { ConfigurationResult } from './configuration.ts'
import { configure } from './configuration-engine.ts'
import type { CatalogError } from './errors.ts'
import { lookup } from './lookup.ts'
import type { CatalogRepository } from './ports.ts'
import { type ComponentTemplate, type ProductCatalog, ProductCategory } from './product-catalog.ts'
import {
  finishParameterLimits,
  isCandidateFinishCompatible,
  type PartialSelection,
  withDefaultSide,
} from './rule-engine.ts'
import type { CompatibilityRule, CompatibilityRuleset } from './rules.ts'
import type { CatalogService } from './service.ts'

export function createCatalogService(repo: CatalogRepository): CatalogService {
  /** Publishes the next catalog version with `change` applied. */
  const publish = async (catalog: ProductCatalog, change: Partial<ProductCatalog>): Promise<ProductCatalog> => {
    const next = { ...catalog, ...change, version: bumpVersion(catalog.version) }
    await repo.saveCatalog(next)
    return next
  }
  const publishRules = async (ruleset: CompatibilityRuleset, rules: CompatibilityRule[]) => {
    const next = { version: bumpVersion(ruleset.version), rules }
    await repo.saveRuleset(next)
    return next
  }

  /** Deletes an entity that no category component refers to any more. */
  const deleteUnreferenced = async (
    collection: 'materials' | 'finishes' | 'printingMethods',
    entityType: string,
    id: string,
    notFound: CatalogError,
    refersTo: (template: ComponentTemplate) => boolean,
  ): AsyncResult<ProductCatalog, CatalogError> => {
    const catalog = await repo.loadCatalog()
    if (!lookup<unknown>(catalog[collection], id)) return err(notFound)
    const usedBy = Object.values(catalog.categories)
      .filter(c => c.components.some(refersTo))
      .map(c => c.id)
    if (usedBy.length > 0) return err({ _tag: 'EntityInUse', entityType, entityId: id, usedBy })
    return ok(await publish(catalog, { [collection]: without<unknown>(catalog[collection], id) }))
  }

  const resolvePartial = async (
    categoryId: CategoryId,
    componentKey: PartialSelection['componentKey'],
    materialId: PartialSelection['material']['id'],
    methodId: PrintingMethodId | undefined,
  ): AsyncResult<
    { catalog: ProductCatalog; template: ComponentTemplate; selection: PartialSelection },
    CatalogError
  > => {
    const catalog = await repo.loadCatalog()
    const category = findCategory(catalog, categoryId)
    if (!category.ok) return category
    const template = ProductCategory.templateFor(category.value, componentKey)
    if (!template) return err({ _tag: 'UnexpectedComponent', categoryId, key: componentKey })
    const material = lookup(catalog.materials, materialId)
    if (!material) return err({ _tag: 'MaterialNotFound', materialId })
    const printingMethod = methodId && lookup(catalog.printingMethods, methodId)
    if (methodId && !printingMethod) return err({ _tag: 'PrintingMethodNotFound', methodId })
    return ok({ catalog, template, selection: { categoryId, componentKey, material, printingMethod } })
  }

  return {
    getCatalog: () => repo.loadCatalog(),
    getCategory: async id => findCategory(await repo.loadCatalog(), id),
    getMaterial: async id => {
      const material = lookup((await repo.loadCatalog()).materials, id)
      return material ? ok(material) : err({ _tag: 'MaterialNotFound', materialId: id })
    },
    getFinish: async id => {
      const finish = lookup((await repo.loadCatalog()).finishes, id)
      return finish ? ok(finish) : err({ _tag: 'FinishNotFound', finishId: id })
    },
    getPrintingMethod: async id => {
      const method = lookup((await repo.loadCatalog()).printingMethods, id)
      return method ? ok(method) : err({ _tag: 'PrintingMethodNotFound', methodId: id })
    },

    async compatibleFinishes(categoryId, componentKey, materialId, printingMethodId, selectedIds = []) {
      const partial = await resolvePartial(categoryId, componentKey, materialId, printingMethodId)
      if (!partial.ok) return partial
      const { catalog, template, selection } = partial.value
      const ruleset = await repo.loadRuleset()
      const existing = selectedIds.flatMap(id => lookup(catalog.finishes, id) ?? []).map(withDefaultSide)
      const candidates = template.allowedFinishIds.flatMap(id => lookup(catalog.finishes, id) ?? [])
      return ok(
        candidates.filter(
          f =>
            f.enabled && (selectedIds.includes(f.id) || isCandidateFinishCompatible(ruleset, selection, existing, f)),
        ),
      )
    },

    async finishParameterLimits(categoryId, componentKey, materialId, printingMethodId) {
      const partial = await resolvePartial(categoryId, componentKey, materialId, printingMethodId)
      if (!partial.ok) return partial
      return ok(finishParameterLimits(await repo.loadRuleset(), partial.value.selection))
    },

    async configure(cmd): AsyncResult<ConfigurationResult, CatalogError> {
      const result = configure(cmd, await repo.loadCatalog(), await repo.loadRuleset())
      if (result.ok) return result
      const [first, ...rest] = result.error
      return err(rest.length === 0 ? first : { _tag: 'ConfigurationValidationFailed', errors: [first, ...rest] })
    },

    getRuleset: () => repo.loadRuleset(),

    async upsertCategory(category) {
      const catalog = await repo.loadCatalog()
      return ok(await publish(catalog, { categories: { ...catalog.categories, [category.id]: category } }))
    },
    async deleteCategory(id) {
      const catalog = await repo.loadCatalog()
      const category = findCategory(catalog, id)
      if (!category.ok) return category
      return ok(
        await publish(catalog, {
          categories: without(catalog.categories, id),
          showcases: without(catalog.showcases, id),
        }),
      )
    },
    async upsertMaterial(material) {
      const catalog = await repo.loadCatalog()
      return ok(await publish(catalog, { materials: { ...catalog.materials, [material.id]: material } }))
    },
    deleteMaterial: id =>
      deleteUnreferenced('materials', 'Material', id, { _tag: 'MaterialNotFound', materialId: id }, t =>
        t.allowedMaterialIds.includes(id),
      ),
    async upsertFinish(finish) {
      const catalog = await repo.loadCatalog()
      return ok(await publish(catalog, { finishes: { ...catalog.finishes, [finish.id]: finish } }))
    },
    deleteFinish: id =>
      deleteUnreferenced('finishes', 'Finish', id, { _tag: 'FinishNotFound', finishId: id }, t =>
        t.allowedFinishIds.includes(id),
      ),
    async upsertPrintingMethod(method) {
      const catalog = await repo.loadCatalog()
      return ok(await publish(catalog, { printingMethods: { ...catalog.printingMethods, [method.id]: method } }))
    },
    deletePrintingMethod: id =>
      deleteUnreferenced(
        'printingMethods',
        'PrintingMethod',
        id,
        { _tag: 'PrintingMethodNotFound', methodId: id },
        t => t.allowedPrintingMethodIds?.includes(id) ?? false,
      ),
    async upsertShowcaseListing(listing) {
      const catalog = await repo.loadCatalog()
      const category = findCategory(catalog, listing.categoryId)
      if (!category.ok) return category
      return ok(await publish(catalog, { showcases: { ...catalog.showcases, [listing.categoryId]: listing } }))
    },
    async deleteShowcaseListing(categoryId) {
      const catalog = await repo.loadCatalog()
      return ok(await publish(catalog, { showcases: without(catalog.showcases, categoryId) }))
    },

    async upsertRule(rule) {
      const ruleset = await repo.loadRuleset()
      const { rules } = ruleset
      const known = rules.some(r => r.id === rule.id)
      return ok(await publishRules(ruleset, known ? rules.map(r => (r.id === rule.id ? rule : r)) : [...rules, rule]))
    },
    async deleteRule(id) {
      const ruleset = await repo.loadRuleset()
      const rules = ruleset.rules.filter(r => r.id !== id)
      if (rules.length === ruleset.rules.length) return err({ _tag: 'RuleNotFound', ruleId: id })
      return ok(await publishRules(ruleset, rules))
    },
  }
}

const findCategory = (
  catalog: ProductCatalog,
  categoryId: CategoryId,
): Result<ProductCategory, Case<CatalogError, 'CategoryNotFound'>> => {
  const category = lookup(catalog.categories, categoryId)
  return category ? ok(category) : err({ _tag: 'CategoryNotFound', categoryId })
}

const without = <V>(map: Readonly<Record<string, V>>, id: string): Record<string, V> => {
  const { [id]: _, ...rest } = map
  return rest
}

/** Increments the last numeric segment (`2026.1` → `2026.2`), or appends one (`beta` → `beta.1`). */
const bumpVersion = (v: Version): Version => {
  const [, prefix = '', last = ''] = /^(.*\.)?([^.]*)$/s.exec(v) ?? []
  return Version.unsafe(/^[+-]?\d+$/.test(last) ? `${prefix}${Number(last) + 1}` : `${v}.1`)
}
