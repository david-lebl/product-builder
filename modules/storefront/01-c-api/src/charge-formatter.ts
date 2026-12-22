import type { ProductCatalog } from '@mpb/catalog-core'
import { type ChargeKind, type ChargeLine, InkBillingKey, type PriceQuote, type PricingTarget } from '@mpb/pricing-core'
import { absurd, Decimals, type Language, LocalizedString } from '@mpb/shared'
import type { LocalizedChargeLine } from './models.ts'

/** The display name of a catalog entity; its raw id once it left the catalog. */
const nameIn = (entities: Readonly<Record<string, { name: LocalizedString }>>, id: string, lang: Language): string => {
  const found = entities[id]
  return found ? LocalizedString.text(found.name, lang) : id
}

function targetLabel(target: PricingTarget, catalog: ProductCatalog, lang: Language): string {
  switch (target._tag) {
    case 'FinishRate':
      return nameIn(catalog.finishes, target.finishId, lang)
    case 'FinishTypeRate':
      return target.finishTypeKey
    case 'PrintingMethodRate':
      return nameIn(catalog.printingMethods, target.printingMethodId, lang)
    case 'FoldRate':
      return target.foldKey
    case 'BindingRate':
      return target.bindingKey
    case 'MaterialRate':
      return nameIn(catalog.materials, target.materialId, lang)
    case 'InkRate':
      return `${nameIn(catalog.printingMethods, target.printingMethodId, lang)} ${InkBillingKey.notation(target.inkKey)}`
    case 'PrintingProcessRate':
      return target.processKey
    case 'CategoryRate':
      return nameIn(catalog.categories, target.categoryId, lang)
    case 'GuillotineCutting':
    case 'VersionChange':
      return target._tag
    default:
      return absurd(target)
  }
}

function labelFor(kind: ChargeKind, catalog: ProductCatalog, lang: Language): string {
  const text = (en: string, cs: string) => (lang === 'Cs' ? cs : en)
  switch (kind._tag) {
    case 'MaterialCharge':
      return nameIn(catalog.materials, kind.materialId, lang)
    case 'CuttingCharge':
      return text(`Guillotine cutting (${kind.cutsPerSheet} cuts/sheet)`, `Řezání (${kind.cutsPerSheet} řezů/arch)`)
    case 'InkCharge': {
      const method = nameIn(catalog.printingMethods, kind.printingMethodId, lang)
      const notation = InkBillingKey.notation(kind.inkKey)
      return text(`${method} ink (${notation})`, `Tisk ${method} (${notation})`)
    }
    case 'FinishCharge':
      return catalog.finishes[kind.finishId] ? nameIn(catalog.finishes, kind.finishId, lang) : kind.finishTypeKey
    case 'PrintingMethodCharge':
      return nameIn(catalog.printingMethods, kind.printingMethodId, lang)
    case 'PrintingProcessCharge':
      return text(`Printing process (${kind.processKey})`, `Tiskový proces (${kind.processKey})`)
    case 'CategoryCharge':
      return nameIn(catalog.categories, kind.categoryId, lang)
    case 'FoldCharge':
      return text(`Folding (${kind.foldKey})`, `Skládání (${kind.foldKey})`)
    case 'BindingCharge':
      return text(`Binding (${kind.bindingKey})`, `Vazba (${kind.bindingKey})`)
    case 'VersionChangeCharge':
      return text(`Artwork version change (+${kind.extraVersions})`, `Změna grafické verze (+${kind.extraVersions})`)
    case 'SpeedAdjustment': {
      const percent = Decimals.round(kind.effectiveMultiplier.minus(1).times(100), 0)
      const change = `${kind.speed}, ${percent.gte(0) ? '+' : ''}${percent}%`
      return text(`Production speed (${change})`, `Rychlost výroby (${change})`)
    }
    case 'SetupFee': {
      const label = targetLabel(kind.target, catalog, lang)
      return text(`Setup fee — ${label}`, `Příprava výroby — ${label}`)
    }
    case 'MinimumOrderAdjustment':
      return text(`Minimum order adjustment (${kind.floorNet})`, `Dorovnání minimální objednávky (${kind.floorNet})`)
    case 'PromoDiscount':
      return text(`Promo code ${kind.code}`, `Slevový kód ${kind.code}`)
    default:
      return absurd(kind)
  }
}

const toLocalized = (line: ChargeLine, catalog: ProductCatalog, lang: Language): LocalizedChargeLine => ({
  label: labelFor(line.kind, catalog, lang),
  componentKey: line.componentKey,
  unitPrice: line.unitPrice,
  quantity: line.quantity,
  total: line.total,
})

/** Localized labels for the language-independent charges of a quote. */
export const ChargeFormatter = {
  labelFor,
  toLocalized,
  /** Every charge in calculation order: components, order charges, speed, setup fees, minimum, promo. */
  formatQuote: (quote: PriceQuote, catalog: ProductCatalog, lang: Language): LocalizedChargeLine[] =>
    [
      ...quote.componentQuotes.flatMap(c => [c.materialLine, c.cuttingLine, c.inkLine, ...c.finishLines]),
      ...quote.orderCharges,
      quote.speedAdjustment,
      ...quote.setupFees,
      quote.minimumAdjustment,
      quote.promoDiscount,
    ]
      .filter(line => line !== undefined)
      .map(line => toLocalized(line, catalog, lang)),
}
