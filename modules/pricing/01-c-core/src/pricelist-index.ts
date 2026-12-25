import { absurd, type CategoryId, type PrintingMethodId } from '@mpb/shared'
import { type ChargePhase, type PriceEntry, type Pricelist, PricingScope, type PricingTarget } from './models.ts'

/** Entries by target, the most specific scope first (list order among equals). */
export type PricelistIndex = { readonly [P in ChargePhase]: ReadonlyMap<string, readonly PriceEntry[]> }

/** Pricelists are immutable and cached by the repositories, so each is indexed once and then hit by every quote. */
const indexes = new WeakMap<Pricelist, PricelistIndex>()

export function indexOf(pricelist: Pricelist): PricelistIndex {
  const known = indexes.get(pricelist)
  if (known) return known
  const index = { VariableDiscountable: new Map<string, PriceEntry[]>(), OneTimeSetup: new Map<string, PriceEntry[]>() }
  for (const entry of pricelist.entries) {
    const key = targetKey(entry.target)
    const entries = index[entry.phase].get(key)
    if (entries) entries.push(entry)
    else index[entry.phase].set(key, [entry])
  }
  for (const byTarget of Object.values(index))
    for (const entries of byTarget.values())
      entries.sort((a, b) => PricingScope.specificity(b.scope) - PricingScope.specificity(a.scope))
  indexes.set(pricelist, index)
  return index
}

/** The entry for exactly `target` whose scope matches most specifically. */
export function findEntry(
  index: PricelistIndex,
  phase: ChargePhase,
  target: PricingTarget,
  categoryId: CategoryId,
  printingMethodId: PrintingMethodId | undefined,
): PriceEntry | undefined {
  const entries = index[phase].get(targetKey(target))
  if (entries) for (const e of entries) if (PricingScope.matches(e.scope, categoryId, printingMethodId)) return e
  return undefined
}

/** Equal exactly for equal targets; `\n` separates the parts of compound ones. */
function targetKey(t: PricingTarget): string {
  switch (t._tag) {
    case 'MaterialRate':
      return t.stockFormatId === undefined ? `material:${t.materialId}` : `sheet:${t.materialId}\n${t.stockFormatId}`
    case 'InkRate':
      return `ink:${t.printingMethodId}\n${t.inkKey.frontNotation}\n${t.inkKey.backNotation}`
    case 'FinishRate':
      return `${t.multiplyBySides ? 'finish×' : 'finish'}:${t.finishId}`
    case 'FinishTypeRate':
      return `${t.multiplyBySides ? 'finishType×' : 'finishType'}:${t.finishTypeKey}`
    case 'PrintingMethodRate':
      return `method:${t.printingMethodId}`
    case 'PrintingProcessRate':
      return `process:${t.processKey}`
    case 'FoldRate':
      return `fold:${t.foldKey}`
    case 'BindingRate':
      return `binding:${t.bindingKey}`
    case 'CategoryRate':
      return `category:${t.categoryId}`
    case 'GuillotineCutting':
    case 'VersionChange':
      return t._tag
    default:
      return absurd(t)
  }
}
