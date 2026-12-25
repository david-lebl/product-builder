import {
  type ConfiguredComponent,
  type ConfiguredProduct,
  ProductDimensions,
  SelectedFinish,
  SideInk,
} from '@mpb/catalog-core'
import { InkBillingKey, type PricingComponent, type PricingFinish, type PricingSubject } from '@mpb/pricing-core'
import { isNonEmpty, type ManufacturingSpeed } from '@mpb/shared'

const toPricingFinish = (sf: SelectedFinish): PricingFinish => {
  const base = {
    finishId: sf.finish.id,
    finishTypeKey: sf.finish.finishType,
    sideMultiplier: SelectedFinish.sideMultiplier(sf),
  }
  switch (sf.params?._tag) {
    case 'Scoring':
      return { ...base, discreteParam: sf.params.creaseCount }
    case 'Grommets':
      return { ...base, discreteParam: sf.params.spacingMm }
    case 'Perforation':
      return { ...base, discreteParam: sf.params.pitchMm }
    case 'RoundCorners':
      return { ...base, discreteParam: sf.params.cornerCount }
    case 'LinearLength':
      return { ...base, linearMeters: sf.params.lengthMeters }
    default:
      return base
  }
}

const toPricingComponent = ({ key, material, print, finishes, geometry }: ConfiguredComponent): PricingComponent => {
  const { imposition } = geometry
  const sheet = imposition._tag === 'SheetImposition' ? imposition : undefined
  return {
    key,
    materialId: material.id,
    stockFormatId: imposition._tag === 'DiscreteUnit' ? undefined : imposition.stockFormatId,
    printingMethodId: print?.printingMethod.id,
    printingProcessKey: print?.printingMethod.processType,
    inkKey: print && InkBillingKey.make(SideInk.notation(print.ink.front), SideInk.notation(print.ink.back)),
    unitsPerProduct: geometry.unitsPerProduct,
    totalFlatUnits: geometry.totalFlatUnits,
    sheetsUsed: sheet?.sheetsNeeded ?? 0,
    guillotineCutsPerSheet: sheet?.guillotineCutsPerSheet ?? 0,
    areaPerUnitSqM: geometry.areaPerUnitSqM,
    perimeterPerUnitM: geometry.perimeterPerUnitM,
    finishes: finishes.map(toPricingFinish),
  }
}

/** What the margin simulation prices: the catalog's configured product in pricing's terms. */
export const toPricingSubject = (product: ConfiguredProduct, speed: ManufacturingSpeed): PricingSubject => {
  const components = product.components.map(toPricingComponent)
  if (!isNonEmpty(components)) throw new Error('A configured product has at least one component')
  return {
    categoryId: product.categoryId,
    quantity: product.specs.quantity,
    versionCount: product.specs.versionCount,
    components,
    foldKey: ProductDimensions.foldTypeOpt(product.specs.dimensions),
    bindingKey: product.specs.binding?.method,
    speed,
  }
}
