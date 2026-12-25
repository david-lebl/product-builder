import {
  type Brand,
  CategoryId,
  ComponentKey,
  Currency,
  CustomerId,
  CustomerSegment,
  CustomerTier,
  type Decimal,
  DecimalSchema,
  DiscountCodeId,
  dec,
  dict,
  enumDict,
  FinishId,
  Instant,
  idType,
  list,
  ManufacturingSpeed,
  MaterialId,
  Money,
  NonEmptyString,
  Percentage,
  Price,
  PricelistId,
  PrintingMethodId,
  Quantity,
  QuoteId,
  SquareMeters,
  StockFormatId,
  TaxRate,
  tagged,
  Version,
  VersionCount,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

const nonEmptyList = <S extends z.ZodType>(item: S) => z.array(item).min(1)

export type PriceEntryId = Brand<string, 'PriceEntryId'>
export const PriceEntryId = idType<PriceEntryId>('PriceEntryId')

// ── Orthogonal pricing algebra: target × rate model × scope × phase ──────────

/** Optional specialisation of rates and volume curves by category and/or printing method. */
const pricingScope = z.object({ categoryId: CategoryId.optional(), printingMethodId: PrintingMethodId.optional() })
export type PricingScope = z.infer<typeof pricingScope>
export const PricingScope = Object.assign(pricingScope, {
  global: {} as PricingScope,
  forCategory: (categoryId: CategoryId): PricingScope => ({ categoryId }),
  forMethod: (printingMethodId: PrintingMethodId): PricingScope => ({ printingMethodId }),
  forCategoryAndMethod: (categoryId: CategoryId, printingMethodId: PrintingMethodId): PricingScope => ({
    categoryId,
    printingMethodId,
  }),
  matches: (s: PricingScope, categoryId: CategoryId, printingMethodId: PrintingMethodId | undefined): boolean =>
    (s.categoryId === undefined || s.categoryId === categoryId) &&
    (s.printingMethodId === undefined || s.printingMethodId === printingMethodId),
  /** Higher wins when several rules match: category + method = 3, method = 2, category = 1, global = 0. */
  specificity: (s: PricingScope): number =>
    (s.categoryId === undefined ? 0 : 1) + (s.printingMethodId === undefined ? 0 : 2),
})

/** What a tier threshold is compared with: one piece's area, or the whole job's (`item area × quantity`). */
export const AreaTierBasis = z.enum(['PerItemArea', 'TotalJobArea'])
export type AreaTierBasis = z.infer<typeof AreaTierBasis>

export const AreaTier = z.object({ minArea: SquareMeters, ratePerSqM: Money })
export type AreaTier = z.infer<typeof AreaTier>

/** HOW a charge scales, independent of what is charged. */
const rateModel = tagged(
  variant('PerUnit', { rate: Money }),
  variant('PerSheet', { rate: Money }),
  variant('PerSqMeter', { rate: Money, minBillableArea: SquareMeters.optional() }),
  variant('TieredArea', { tiers: nonEmptyList(AreaTier), basis: AreaTierBasis.default('TotalJobArea') }),
  variant('PerLinearMeter', { rate: Money }),
  variant('PerPerimeterMeter', { rate: Money }),
  /** Lookup table keyed by an integer parameter (crease count, grommet spacing in mm). */
  variant('ByDiscreteParam', { rates: dict(Money), scaleByArea: z.boolean().default(false) }),
  variant('FlatFee', { amount: Money }),
)
export type RateModel = z.infer<typeof rateModel>
export const RateModel = Object.assign(rateModel, {
  /** Transforms every amount of any rate, so discounts can't silently skip a rate variant. */
  mapMoney: (r: RateModel, f: (m: Money) => Money): RateModel => {
    switch (r._tag) {
      case 'TieredArea':
        return { ...r, tiers: r.tiers.map(t => ({ ...t, ratePerSqM: f(t.ratePerSqM) })) }
      case 'ByDiscreteParam':
        return { ...r, rates: Object.fromEntries(Object.entries(r.rates).map(([k, m]) => [k, f(m)])) }
      case 'FlatFee':
        return { ...r, amount: f(r.amount) }
      default:
        return { ...r, rate: f(r.rate) }
    }
  },
})

/** `VariableDiscountable` charges take volume curves and speed multipliers; `OneTimeSetup` fees (tooling, plates) are
 * added after both.
 */
export const ChargePhase = z.enum(['VariableDiscountable', 'OneTimeSetup'])
export type ChargePhase = z.infer<typeof ChargePhase>

/** Canonical ink billing key: keeps special inks (`4+W/0`) apart from process ones (`4/1`). */
const inkBillingKey = z.object({ frontNotation: z.string(), backNotation: z.string() })
export type InkBillingKey = z.infer<typeof inkBillingKey>
export const InkBillingKey = Object.assign(inkBillingKey, {
  make: (frontNotation: string, backNotation: string): InkBillingKey => ({ frontNotation, backNotation }),
  notation: (k: InkBillingKey): string => `${k.frontNotation}/${k.backNotation}`,
})

/** WHAT is priced, independent of how it scales. */
export const PricingTarget = tagged(
  variant('MaterialRate', { materialId: MaterialId, stockFormatId: StockFormatId.optional() }),
  variant('InkRate', { printingMethodId: PrintingMethodId, inkKey: InkBillingKey }),
  variant('FinishRate', { finishId: FinishId, multiplyBySides: z.boolean().default(false) }),
  variant('FinishTypeRate', { finishTypeKey: z.string(), multiplyBySides: z.boolean().default(false) }),
  variant('PrintingMethodRate', { printingMethodId: PrintingMethodId }),
  variant('PrintingProcessRate', { processKey: z.string() }),
  variant('FoldRate', { foldKey: z.string() }),
  variant('BindingRate', { bindingKey: z.string() }),
  variant('CategoryRate', { categoryId: CategoryId }),
  variant('GuillotineCutting'),
  variant('VersionChange'),
)
export type PricingTarget = z.infer<typeof PricingTarget>

export const PriceEntry = z.object({
  id: PriceEntryId,
  target: PricingTarget,
  scope: PricingScope.default(PricingScope.global),
  phase: ChargePhase.default('VariableDiscountable'),
  rate: RateModel,
})
export type PriceEntry = z.infer<typeof PriceEntry>

// ── Volume curves, speed surge, tax ──────────────────────────────────────────

export const VolumeBasis = z.enum(['FinishedUnits', 'TotalPressSheets', 'TotalAreaSqM'])
export type VolumeBasis = z.infer<typeof VolumeBasis>

const volumeTier = z.object({
  minThreshold: DecimalSchema,
  maxThreshold: DecimalSchema.optional(),
  multiplier: DecimalSchema,
})
export type VolumeTier = z.infer<typeof volumeTier>
export const VolumeTier = Object.assign(volumeTier, {
  /** Both bounds are inclusive. */
  matches: (t: VolumeTier, volume: Decimal): boolean =>
    volume.gte(t.minThreshold) && (t.maxThreshold === undefined || volume.lte(t.maxThreshold)),
})

export const VolumeCurve = z.object({
  scope: PricingScope.default(PricingScope.global),
  basis: VolumeBasis,
  tiers: nonEmptyList(VolumeTier),
})
export type VolumeCurve = z.infer<typeof VolumeCurve>

export const QueueThreshold = z.object({ minUtilisation: DecimalSchema, additionalMultiplier: DecimalSchema })
export type QueueThreshold = z.infer<typeof QueueThreshold>

export const BusyPeriodMultiplier = z.object({ name: z.string(), additionalMultiplier: DecimalSchema })
export type BusyPeriodMultiplier = z.infer<typeof BusyPeriodMultiplier>

export const SpeedSurchargePolicy = z.object({
  speed: ManufacturingSpeed,
  baseMultiplier: DecimalSchema,
  queueThresholds: list(QueueThreshold),
  subjectToSurge: z.boolean().default(true),
})
export type SpeedSurchargePolicy = z.infer<typeof SpeedSurchargePolicy>

const taxPolicy = z.object({ defaultRate: TaxRate, categoryOverrides: dict(TaxRate) })
export type TaxPolicy = z.infer<typeof taxPolicy>
export const TaxPolicy = Object.assign(taxPolicy, {
  rateFor: (p: TaxPolicy, categoryId: CategoryId): TaxRate => p.categoryOverrides[categoryId] ?? p.defaultRate,
})

/** The active prices of one currency. Entries and curves are resolved by scope specificity, then list order. */
export const Pricelist = z.object({
  id: PricelistId,
  version: Version,
  currency: Currency,
  entries: list(PriceEntry),
  volumeCurves: list(VolumeCurve),
  speedPolicies: enumDict(ManufacturingSpeed, SpeedSurchargePolicy).default({}),
  minimumOrderNet: Money.optional(),
  taxPolicy: TaxPolicy,
})
export type Pricelist = z.infer<typeof Pricelist>

// ── Pricing subject (input owned by pricing; callers translate from the catalog) ─

export const PricingFinish = z.object({
  finishId: FinishId,
  finishTypeKey: z.string(),
  sideMultiplier: z.int().default(1),
  discreteParam: z.int().optional(),
  linearMeters: DecimalSchema.optional(),
})
export type PricingFinish = z.infer<typeof PricingFinish>

export const PricingComponent = z.object({
  key: ComponentKey,
  materialId: MaterialId,
  stockFormatId: StockFormatId.optional(),
  printingMethodId: PrintingMethodId.optional(),
  printingProcessKey: z.string().optional(),
  inkKey: InkBillingKey.optional(),
  unitsPerProduct: z.int(),
  totalFlatUnits: z.int(),
  sheetsUsed: z.int(),
  guillotineCutsPerSheet: z.int(),
  areaPerUnitSqM: SquareMeters,
  perimeterPerUnitM: DecimalSchema,
  finishes: list(PricingFinish),
})
export type PricingComponent = z.infer<typeof PricingComponent>

export const PricingSubject = z.object({
  categoryId: CategoryId,
  quantity: Quantity,
  versionCount: VersionCount.default(VersionCount.single),
  components: nonEmptyList(PricingComponent),
  foldKey: z.string().optional(),
  bindingKey: z.string().optional(),
  speed: ManufacturingSpeed.default('Standard'),
})
export type PricingSubject = z.infer<typeof PricingSubject>

const dynamicPricingContext = z.object({
  globalUtilisation: DecimalSchema.default(dec(0)),
  busyPeriods: list(BusyPeriodMultiplier),
  expressMultiplierCap: DecimalSchema.default(dec(2)),
})
export type DynamicPricingContext = z.infer<typeof dynamicPricingContext>
export const DynamicPricingContext = Object.assign(dynamicPricingContext, {
  /** An idle shop without busy periods (`DynamicPricingContext.default` in Scala; Zod owns that name). */
  idle: { globalUtilisation: dec(0), busyPeriods: [], expressMultiplierCap: dec(2) } as DynamicPricingContext,
})

// ── Customer price agreements (owned by pricing, not customers) ──────────────

const agreementTarget = tagged(
  variant('SpecificCustomer', { customerId: CustomerId }),
  variant('TierDefault', { tier: CustomerTier }),
)
export type AgreementTarget = z.infer<typeof agreementTarget>
export const AgreementTarget = Object.assign(agreementTarget, {
  customer: (customerId: CustomerId): AgreementTarget => ({ _tag: 'SpecificCustomer', customerId }),
  tier: (tier: CustomerTier): AgreementTarget => ({ _tag: 'TierDefault', tier }),
  /** The customer id or tier name the target points at. */
  ref: (t: AgreementTarget): string => (t._tag === 'SpecificCustomer' ? t.customerId : t.tier),
  equals: (a: AgreementTarget, b: AgreementTarget): boolean =>
    a._tag === b._tag && AgreementTarget.ref(a) === AgreementTarget.ref(b),
})

const customerPriceAgreement = z.object({
  target: AgreementTarget,
  currency: Currency,
  globalDiscount: Percentage.optional(),
  categoryDiscounts: dict(Percentage),
  materialDiscounts: dict(Percentage),
  fixedMaterialRates: dict(RateModel),
  finishDiscounts: dict(Percentage),
  customVolumeCurves: z.array(VolumeCurve).optional(),
  minimumOrderOverride: Money.optional(),
})
export type CustomerPriceAgreement = z.infer<typeof customerPriceAgreement>
export const CustomerPriceAgreement = Object.assign(customerPriceAgreement, {
  make: (
    target: AgreementTarget,
    currency: Currency,
    terms: Partial<CustomerPriceAgreement> = {},
  ): CustomerPriceAgreement => ({
    categoryDiscounts: {},
    materialDiscounts: {},
    fixedMaterialRates: {},
    finishDiscounts: {},
    ...terms,
    target,
    currency,
  }),
})

// ── Promo codes ──────────────────────────────────────────────────────────────

export const PromoBenefit = tagged(
  variant('PercentageOff', { percent: Percentage }),
  variant('FixedAmountOff', { amount: Price }),
  variant('FreeDelivery'),
)
export type PromoBenefit = z.infer<typeof PromoBenefit>

/** Empty eligibility lists mean "unrestricted". */
const promoConstraints = z.object({
  validFrom: Instant.optional(),
  validUntil: Instant.optional(),
  maxUses: z.int().optional(),
  currentUses: z.int().default(0),
  minimumOrderNet: Money.optional(),
  allowedCategories: list(CategoryId),
  allowedSegments: list(CustomerSegment),
  allowedCustomerIds: list(CustomerId),
})
export type PromoConstraints = z.infer<typeof promoConstraints>
export const PromoConstraints = Object.assign(promoConstraints, {
  make: (constraints: Partial<PromoConstraints> = {}): PromoConstraints => ({
    currentUses: 0,
    allowedCategories: [],
    allowedSegments: [],
    allowedCustomerIds: [],
    ...constraints,
  }),
})

export const PromoLifecycleStatus = z.enum(['Active', 'Expired', 'Exhausted', 'Inactive'])
export type PromoLifecycleStatus = z.infer<typeof PromoLifecycleStatus>

const NotCreatedYet = Instant.fromMillis(0)

const promoCode = z.object({
  id: DiscountCodeId,
  code: NonEmptyString,
  benefit: PromoBenefit,
  constraints: PromoConstraints,
  isActive: z.boolean(),
  createdAt: Instant.default(NotCreatedYet),
})
export type PromoCode = z.infer<typeof promoCode>
export const PromoCode = Object.assign(promoCode, {
  /** `createdAt` of a draft (the epoch); `savePromoCode` replaces it by the real creation time. */
  NotCreatedYet,
  /** Codes are matched ignoring case and surrounding blanks. */
  normalize: (code: string): string => code.trim().toUpperCase(),
  lifecycleStatus: ({ isActive, constraints: c }: PromoCode, now: Instant): PromoLifecycleStatus => {
    if (!isActive) return 'Inactive'
    if (c.validUntil !== undefined && Instant.isBefore(c.validUntil, now)) return 'Expired'
    if (c.maxUses !== undefined && c.currentUses >= c.maxUses) return 'Exhausted'
    return 'Active'
  },
})

export type PromoContext = {
  now: Instant
  customerId?: CustomerId | undefined
  customerSegment?: CustomerSegment | undefined
}

/** The effect of a promo code on an order/cart net subtotal. */
export const PromoEvaluation = z.object({
  codeId: DiscountCodeId,
  code: NonEmptyString,
  benefit: PromoBenefit,
  discountNet: Money,
  freeDelivery: z.boolean(),
})
export type PromoEvaluation = z.infer<typeof PromoEvaluation>

/** Effective multiplier of a speed tier, live capacity surge included, for display. */
export const SpeedMultiplierSummary = z.object({
  speed: ManufacturingSpeed,
  baseMultiplier: DecimalSchema,
  effectiveMultiplier: DecimalSchema,
  surchargePercent: DecimalSchema,
})
export type SpeedMultiplierSummary = z.infer<typeof SpeedMultiplierSummary>

// ── Quote (language-independent: charges are typed, never labelled) ──────────

export const ChargeKind = tagged(
  variant('MaterialCharge', { materialId: MaterialId, stockFormatId: StockFormatId.optional() }),
  variant('CuttingCharge', { cutsPerSheet: z.int() }),
  variant('InkCharge', { printingMethodId: PrintingMethodId, inkKey: InkBillingKey }),
  variant('FinishCharge', { finishId: FinishId, finishTypeKey: z.string() }),
  variant('PrintingMethodCharge', { printingMethodId: PrintingMethodId }),
  variant('PrintingProcessCharge', { processKey: z.string() }),
  variant('CategoryCharge', { categoryId: CategoryId }),
  variant('FoldCharge', { foldKey: z.string() }),
  variant('BindingCharge', { bindingKey: z.string() }),
  variant('VersionChangeCharge', { extraVersions: z.int() }),
  variant('SpeedAdjustment', { speed: ManufacturingSpeed, effectiveMultiplier: DecimalSchema }),
  variant('SetupFee', { target: PricingTarget }),
  variant('MinimumOrderAdjustment', { floorNet: Money, calculatedNet: Money }),
  variant('PromoDiscount', { codeId: DiscountCodeId, code: z.string() }),
)
export type ChargeKind = z.infer<typeof ChargeKind>

export const ChargeLine = z.object({
  kind: ChargeKind,
  componentKey: ComponentKey.optional(),
  unitPrice: Money,
  quantity: DecimalSchema,
  total: Money,
})
export type ChargeLine = z.infer<typeof ChargeLine>

const componentQuote = z.object({
  key: ComponentKey,
  materialLine: ChargeLine,
  cuttingLine: ChargeLine.optional(),
  inkLine: ChargeLine.optional(),
  finishLines: list(ChargeLine),
  sheetsUsed: z.int(),
})
export type ComponentQuote = z.infer<typeof componentQuote>
export const ComponentQuote = Object.assign(componentQuote, {
  totalNet: (q: ComponentQuote): Money => {
    let total = q.materialLine.total
    if (q.cuttingLine) total = Money.add(total, q.cuttingLine.total)
    if (q.inkLine) total = Money.add(total, q.inkLine.total)
    for (const line of q.finishLines) total = Money.add(total, line.total)
    return Money.rounded(total)
  },
})

export const TaxSummary = z.object({ rate: TaxRate, netAmount: Money, taxAmount: Money, grossAmount: Money })
export type TaxSummary = z.infer<typeof TaxSummary>

export const PriceQuote = z.object({
  quoteId: QuoteId,
  pricelistId: PricelistId,
  pricelistVersion: Version,
  currency: Currency,
  quantity: Quantity,
  versionCount: VersionCount,
  componentQuotes: nonEmptyList(ComponentQuote),
  orderCharges: list(ChargeLine),
  variableSubtotalNet: Money,
  volumeMultiplier: DecimalSchema,
  discountedSubtotalNet: Money,
  speedAdjustment: ChargeLine.optional(),
  setupFees: list(ChargeLine),
  minimumAdjustment: ChargeLine.optional(),
  promoDiscount: ChargeLine.optional(),
  tax: TaxSummary,
  netTotal: Money,
  grossTotal: Money,
  calculatedAt: Instant,
})
export type PriceQuote = z.infer<typeof PriceQuote>

// ── Production cost & margin ─────────────────────────────────────────────────

export const CostEntry = z.object({ target: PricingTarget, rate: RateModel })
export type CostEntry = z.infer<typeof CostEntry>

export const ProductionCostSheet = z.object({
  currency: Currency,
  entries: list(CostEntry),
  overheadFactor: DecimalSchema.default(dec(1)),
})
export type ProductionCostSheet = z.infer<typeof ProductionCostSheet>

export const MarginWarning = tagged(
  variant('BelowProductionCost', { shortfall: Money }),
  variant('LowMargin', { actualPercent: Percentage, thresholdPercent: Percentage }),
)
export type MarginWarning = z.infer<typeof MarginWarning>

/** `marginPercent` is a markup on production cost (margin ÷ cost), so it may exceed 100. */
export const MarginAnalysis = z.object({
  productionCostNet: Money,
  sellingPriceNet: Money,
  marginNet: Money,
  marginPercent: DecimalSchema,
  isBelowCost: z.boolean(),
  warnings: list(MarginWarning),
})
export type MarginAnalysis = z.infer<typeof MarginAnalysis>
