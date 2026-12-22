import {
  type CategoryPreset,
  type ConfigurationId,
  type ConfiguredComponent,
  type ConfiguredProduct,
  type ConfigureProductCmd,
  type FinishParams,
  type FinishSelection,
  type FinishType,
  PrintingProcessType,
  ProductDimensions,
  type ProductSpecs,
  SelectedFinish,
  SideInk,
} from '@mpb/catalog-core'
import type { CustomerView } from '@mpb/customers-core'
import type { FinishingOperation } from '@mpb/manufacturing-core'
import {
  type CartLine,
  type FinishSnapshot,
  type LinePriceSnapshot,
  type OrderCustomerSnapshot,
  type OrderLineId,
  ProductionNote,
  type ProductSnapshot,
  type ProductSpecSnapshot,
} from '@mpb/ordering-core'
import {
  InkBillingKey,
  type PriceQuote,
  type PricingComponent,
  type PricingFinish,
  type PricingSubject,
} from '@mpb/pricing-core'
import {
  type CategoryId,
  type ManufacturingSpeed,
  NonEmptyString,
  NonNegativeMm,
  Quantity,
  type VersionCount,
} from '@mpb/shared'
import type { ArtworkIds } from '@mpb/storefront-api'

/** Pure translations between the public models of the contexts, so that no context depends on another one. The ordering
 * snapshots mirror the catalog's configuration model value by value; the compiler checks that they stay alike.
 */

export const presetToConfigureCmd = (
  configurationId: ConfigurationId,
  categoryId: CategoryId,
  preset: CategoryPreset,
  specsOverride?: ProductSpecs,
): ConfigureProductCmd => ({
  configurationId,
  categoryId,
  components: preset.components.map(c => ({
    key: c.key,
    materialId: c.materialId,
    printingMethodId: c.printingMethodId,
    inkConfiguration: c.inkConfiguration,
    finishes: c.finishes,
  })),
  specs: specsOverride ?? preset.defaultSpecs,
})

// ── Catalog → pricing ────────────────────────────────────────────────────────

/** The setting of a finish its price scales with. */
const pricedParam = (params: FinishParams | undefined): Pick<PricingFinish, 'discreteParam' | 'linearMeters'> => {
  switch (params?._tag) {
    case 'Scoring':
      return { discreteParam: params.creaseCount }
    case 'Grommets':
      return { discreteParam: params.spacingMm }
    case 'Perforation':
      return { discreteParam: params.pitchMm }
    case 'RoundCorners':
      return { discreteParam: params.cornerCount }
    case 'LinearLength':
      return { linearMeters: params.lengthMeters }
    default:
      return {}
  }
}

const toPricingComponent = ({ key, material, print, finishes, geometry }: ConfiguredComponent): PricingComponent => {
  const { imposition } = geometry
  const sheets = imposition._tag === 'SheetImposition' ? imposition : undefined
  return {
    key,
    materialId: material.id,
    stockFormatId: imposition._tag === 'DiscreteUnit' ? undefined : imposition.stockFormatId,
    printingMethodId: print?.printingMethod.id,
    printingProcessKey: print?.printingMethod.processType,
    inkKey: print && InkBillingKey.make(SideInk.notation(print.ink.front), SideInk.notation(print.ink.back)),
    unitsPerProduct: geometry.unitsPerProduct,
    totalFlatUnits: geometry.totalFlatUnits,
    sheetsUsed: sheets?.sheetsNeeded ?? 0,
    guillotineCutsPerSheet: sheets?.guillotineCutsPerSheet ?? 0,
    areaPerUnitSqM: geometry.areaPerUnitSqM,
    perimeterPerUnitM: geometry.perimeterPerUnitM,
    finishes: finishes.map(f => ({
      finishId: f.finish.id,
      finishTypeKey: f.finish.finishType,
      sideMultiplier: SelectedFinish.sideMultiplier(f),
      ...pricedParam(f.params),
    })),
  }
}

export const toPricingSubject = (
  product: ConfiguredProduct,
  speed: ManufacturingSpeed = 'Standard',
): PricingSubject => ({
  categoryId: product.categoryId,
  quantity: product.specs.quantity,
  versionCount: product.specs.versionCount,
  components: product.components.map(toPricingComponent) as unknown as PricingSubject['components'],
  foldKey: ProductDimensions.foldTypeOpt(product.specs.dimensions),
  bindingKey: product.specs.binding?.method,
  speed,
})

// ── Catalog → manufacturing ──────────────────────────────────────────────────

const FINISHING_OPERATIONS: Record<FinishType, FinishingOperation | undefined> = {
  Lamination: 'Lamination',
  Overlamination: 'Lamination',
  SoftTouchCoating: 'Lamination',
  UVCoating: 'UVOrAqueousCoating',
  AqueousCoating: 'UVOrAqueousCoating',
  Varnish: 'UVOrAqueousCoating',
  Embossing: 'EmbossingOrFoil',
  Debossing: 'EmbossingOrFoil',
  FoilStamping: 'EmbossingOrFoil',
  Thermography: 'EmbossingOrFoil',
  Embroidery: 'Embroidery',
  DieCut: 'DieOrContourCut',
  ContourCut: 'DieOrContourCut',
  KissCut: 'DieOrContourCut',
  RoundCorners: 'DieOrContourCut',
  Scoring: 'ScoringOrPerforation',
  Perforation: 'ScoringOrPerforation',
  Grommets: 'LargeFormatHardware',
  Hem: 'LargeFormatHardware',
  PolePocket: 'LargeFormatHardware',
  RopeAccessory: 'LargeFormatHardware',
  HardwareAttachment: 'HardwareAssembly',
  HeatTransfer: 'HardwareAssembly',
  Mounting: 'HardwareAssembly',
  Drilling: 'HardwareAssembly',
  EdgePainting: undefined,
  Numbering: undefined,
  ProtectivePackaging: undefined,
}
/** `undefined` for finishes without a shop-floor operation of their own. */
export const toFinishingOperation = (finishType: FinishType): FinishingOperation | undefined =>
  FINISHING_OPERATIONS[finishType]

// ── Catalog → ordering (frozen product of a line) ────────────────────────────

const usesLargeFormatInkjet = (product: ConfiguredProduct): boolean =>
  product.components.some(c => c.print && PrintingProcessType.isLargeFormatInkjet(c.print.printingMethod.processType))

/** Bleed when the customer did not choose one: 5 mm for large-format inkjet, 3 mm otherwise. */
export const defaultBleed = (product: ConfiguredProduct): NonNegativeMm =>
  NonNegativeMm.unsafe(usesLargeFormatInkjet(product) ? 5 : 3)

export const toProductSpecSnapshot = (product: ConfiguredProduct): ProductSpecSnapshot => {
  const { dimensions, orientation, bleed, binding, deliveryFormat } = product.specs
  return { dimensions, orientation, bleed: bleed ?? defaultBleed(product), binding, deliveryFormat }
}

export const toFinishSnapshot = ({ finish, appliedSide, params }: SelectedFinish): FinishSnapshot => ({
  finishId: finish.id,
  name: finish.name,
  finishType: finish.finishType,
  side: appliedSide,
  params,
})

export const toProductSnapshot = (product: ConfiguredProduct, summaryNotes?: string): ProductSnapshot => ({
  categoryId: product.categoryId,
  categoryName: product.categoryName,
  catalogVersion: product.catalogVersion,
  components: product.components.map(c => ({
    key: c.key,
    materialId: c.material.id,
    materialName: c.material.name,
    printingMethodId: c.print?.printingMethod.id,
    ink: c.print?.ink,
    finishes: c.finishes.map(toFinishSnapshot),
    flatSize: c.geometry.flatSize,
    finishedSize: c.geometry.finishedSize,
    sheetsUsed: c.geometry.imposition._tag === 'SheetImposition' ? c.geometry.imposition.sheetsNeeded : 0,
  })),
  specs: toProductSpecSnapshot(product),
  summaryNotes,
})

export const toLinePriceSnapshot = (quote: PriceQuote): LinePriceSnapshot => ({
  quoteId: quote.quoteId,
  pricelistId: quote.pricelistId,
  pricelistVersion: quote.pricelistVersion,
  currency: quote.currency,
  netAmount: quote.netTotal,
  taxRate: quote.tax.rate,
  taxAmount: quote.tax.taxAmount,
  grossAmount: quote.grossTotal,
})

export const toCartLine = (line: {
  lineId: OrderLineId
  product: ConfiguredProduct
  speed: ManufacturingSpeed
  quote: PriceQuote
  /** Default 1. */
  copies?: Quantity | undefined
  artworkIds?: ArtworkIds | undefined
  productionNote?: string | undefined
}): CartLine => ({
  lineId: line.lineId,
  product: toProductSnapshot(line.product),
  runQuantity: line.product.specs.quantity,
  versionCount: line.product.specs.versionCount,
  speed: line.speed,
  price: toLinePriceSnapshot(line.quote),
  artworkIds: { ...line.artworkIds },
  copies: line.copies ?? Quantity.one,
  weightGrams: line.product.weight?.totalWeight,
  productionNote: ProductionNote.normalize(line.productionNote),
})

// ── Ordering → catalog (re-opening a cart line in the configurator) ──────────

/** The frozen side is the side that was applied, so requesting it again reproduces the same finish. */
export const fromFinishSnapshot = ({ finishId, side, params }: FinishSnapshot): FinishSelection => ({
  finishId,
  requestedSide: side,
  params,
})

/** The configuration request that reproduces a frozen line product. The snapshot keeps the *effective* bleed, so the
 * result requests it explicitly; callers that know the default can drop it again (see the facade).
 */
export const toConfigureCmd = (
  configurationId: ConfigurationId,
  product: ProductSnapshot,
  quantity: Quantity,
  versionCount: VersionCount,
): ConfigureProductCmd => ({
  configurationId,
  categoryId: product.categoryId,
  components: product.components.map(c => ({
    key: c.key,
    materialId: c.materialId,
    printingMethodId: c.printingMethodId,
    inkConfiguration: c.ink,
    finishes: c.finishes.map(fromFinishSnapshot),
  })),
  specs: { ...product.specs, quantity, versionCount },
})

// ── Customers → ordering ─────────────────────────────────────────────────────

export const fullName = ({ contact }: CustomerView): NonEmptyString =>
  NonEmptyString.unsafe(`${contact.firstName} ${contact.lastName}`)

export const toOrderCustomerSnapshot = (customer: CustomerView): OrderCustomerSnapshot => ({
  customerId: customer.id,
  segment: customer.segment,
  fullName: fullName(customer),
  email: customer.contact.email,
  phone: customer.contact.phone,
  companyName: customer.company?.legalName,
  companyRegNo: customer.company?.registrationNumber,
  vatId: customer.company?.vatId,
  language: 'Cs',
})
