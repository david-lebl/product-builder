import {
  type CategoryId,
  type Currency,
  type Decimal,
  Decimals,
  dec,
  err,
  type Instant,
  isNonEmpty,
  type ManufacturingSpeed,
  Money,
  type NonEmpty,
  ok,
  Percentage,
  type PrintingMethodId,
  type QuoteId,
  type Result,
  TaxRate,
  VersionCount,
} from '@mpb/shared'
import { agreedRate, applicableAgreement } from './agreement-resolver.ts'
import type { SinglePricingError } from './errors.ts'
import {
  type ChargeKind,
  type ChargeLine,
  type ChargePhase,
  ComponentQuote,
  type CustomerPriceAgreement,
  DynamicPricingContext,
  type MarginAnalysis,
  type MarginWarning,
  type PriceEntry,
  type Pricelist,
  type PriceQuote,
  type PricingComponent,
  type PricingFinish,
  PricingScope,
  type PricingSubject,
  type PricingTarget,
  type ProductionCostSheet,
  type PromoCode,
  type PromoContext,
  type PromoEvaluation,
  type SpeedMultiplierSummary,
  TaxPolicy,
  type VolumeBasis,
  type VolumeCurve,
  VolumeTier,
} from './models.ts'
import { findEntry, indexOf } from './pricelist-index.ts'
import { evaluateRate, plainAmount, type RateInput } from './rate-evaluation.ts'

/** Pure pricing, promo-code and margin calculations.
 *
 * Pipeline of [[calculate]] (every line and subtotal rounded `HALF_UP`):
 *   1. component charges: material, cutting, ink, finishes
 *   2. order-level variable charges: process, category, fold, binding, version change
 *   3. volume curve of the most specific scope
 *   4. manufacturing speed multiplier with capped queue / busy-period surge
 *   5. deduplicated one-time setup fees, neither volume-discounted nor speed-multiplied
 *   6. minimum order floor
 *   7. promo code
 *   8. VAT
 */

export type CalculationInput = {
  quoteId: QuoteId
  subject: PricingSubject
  pricelist: Pricelist
  now: Instant
  context?: DynamicPricingContext
  agreement?: CustomerPriceAgreement | undefined
  promo?: PromoCode | undefined
  /** Who redeems `promo`. */
  promoCustomer?: Omit<PromoContext, 'now'>
}

export function calculate(input: CalculationInput): Result<PriceQuote, NonEmpty<SinglePricingError>> {
  const { subject, pricelist, now, context = DynamicPricingContext.idle } = input
  const { categoryId } = subject
  const agreement = applicableAgreement(input.agreement, pricelist.currency)
  const rates = createRateLookup(pricelist, agreement, categoryId)
  const primaryMethodId = subject.components.find(c => c.printingMethodId !== undefined)?.printingMethodId

  const errors: SinglePricingError[] = []
  const componentQuotes: ComponentQuote[] = []
  for (const component of subject.components) {
    const quoted = quoteComponent(component, subject, rates, errors)
    if (quoted) componentQuotes.push(quoted)
  }
  if (isNonEmpty(errors)) return err(errors)

  const orderCharges = orderVariableCharges(subject, primaryMethodId, rates)
  let subtotal = Money.zero
  for (const q of componentQuotes) subtotal = Money.add(subtotal, ComponentQuote.totalNet(q))
  for (const l of orderCharges) subtotal = Money.add(subtotal, l.total)
  const variableSubtotalNet = Money.rounded(subtotal)

  const volumeMultiplier = resolveVolumeMultiplier(
    subject,
    primaryMethodId,
    agreement?.customVolumeCurves ?? pricelist.volumeCurves,
  )
  const discountedSubtotalNet = Money.rounded(variableSubtotalNet.times(volumeMultiplier))

  const speedAdjustment = adjustForSpeed(subject.speed, pricelist, context, discountedSubtotalNet)
  const setupFees = collectSetupFees(subject, primaryMethodId, rates)
  let billable = speedAdjustment ? Money.add(discountedSubtotalNet, speedAdjustment.total) : discountedSubtotalNet
  for (const l of setupFees) billable = Money.add(billable, l.total)
  billable = Money.rounded(billable)

  const floor = agreement?.minimumOrderOverride ?? pricelist.minimumOrderNet
  const minimumAdjustment =
    floor && billable.lt(floor)
      ? singleLine(
          { _tag: 'MinimumOrderAdjustment', floorNet: floor, calculatedNet: billable },
          Money.rounded(floor.minus(billable)),
        )
      : undefined
  const flooredNet = floor && minimumAdjustment ? Money.rounded(floor) : billable

  let promoDiscount: ChargeLine | undefined
  if (input.promo) {
    const evaluated = evaluatePromo(input.promo, [categoryId], flooredNet, pricelist.currency, {
      ...input.promoCustomer,
      now,
    })
    if (!evaluated.ok) return evaluated
    const { codeId, code, discountNet } = evaluated.value
    if (Money.isPositive(discountNet))
      promoDiscount = singleLine({ _tag: 'PromoDiscount', codeId, code }, Money.neg(discountNet))
  }
  const netTotal = promoDiscount ? Money.rounded(flooredNet.plus(promoDiscount.total)) : flooredNet

  const taxRate = TaxPolicy.rateFor(pricelist.taxPolicy, categoryId)
  const taxAmount = TaxRate.taxOnNet(taxRate, netTotal)
  const grossTotal = Money.rounded(netTotal.plus(taxAmount))
  return ok({
    quoteId: input.quoteId,
    pricelistId: pricelist.id,
    pricelistVersion: pricelist.version,
    currency: pricelist.currency,
    quantity: subject.quantity,
    versionCount: subject.versionCount,
    componentQuotes,
    orderCharges,
    variableSubtotalNet,
    volumeMultiplier,
    discountedSubtotalNet,
    speedAdjustment,
    setupFees,
    minimumAdjustment,
    promoDiscount,
    tax: { rate: taxRate, netAmount: netTotal, taxAmount, grossAmount: grossTotal },
    netTotal,
    grossTotal,
    calculatedAt: now,
  })
}

/** An order-level line of quantity 1. */
const singleLine = (kind: ChargeKind, amount: Money): ChargeLine => ({
  kind,
  unitPrice: amount,
  quantity: Decimals.one,
  total: amount,
})

/** Finds entries of one pricelist for one order category, with the customer's agreement applied to their rates. */
type RateLookup = {
  variable(target: PricingTarget, methodId: PrintingMethodId | undefined): AgreedEntry | undefined
  setup(target: PricingTarget, methodId: PrintingMethodId | undefined): AgreedEntry | undefined
}
type AgreedEntry = Pick<PriceEntry, 'target' | 'rate'>

function createRateLookup(
  pricelist: Pricelist,
  agreement: CustomerPriceAgreement | undefined,
  categoryId: CategoryId,
): RateLookup {
  const index = indexOf(pricelist)
  const find = (phase: ChargePhase, target: PricingTarget, methodId: PrintingMethodId | undefined) => {
    const entry = findEntry(index, phase, target, categoryId, methodId)
    return entry && agreement ? { target: entry.target, rate: agreedRate(entry, agreement, categoryId) } : entry
  }
  return {
    variable: (target, methodId) => find('VariableDiscountable', target, methodId),
    setup: (target, methodId) => find('OneTimeSetup', target, methodId),
  }
}

/** Charges of one component; every failure goes to `errors`. */
function quoteComponent(
  component: PricingComponent,
  subject: PricingSubject,
  rates: RateLookup,
  errors: SinglePricingError[],
): ComponentQuote | undefined {
  const { materialId, stockFormatId, printingMethodId: methodId, inkKey } = component
  const evaluate = (
    entry: AgreedEntry,
    kind: ChargeKind,
    options?: Pick<RateInput, 'sideMultiplier' | 'discreteParam' | 'linearMeters'>,
  ): ChargeLine | undefined => {
    const evaluated = evaluateRate({
      rate: entry.rate,
      target: entry.target,
      kind,
      component,
      orderQuantity: subject.quantity,
      ...options,
    })
    if (evaluated.ok) return evaluated.value
    errors.push(evaluated.error)
    return undefined
  }

  // A rate for the exact stock format wins over the material-wide one.
  const materialEntry =
    (stockFormatId && rates.variable({ _tag: 'MaterialRate', materialId, stockFormatId }, methodId)) ||
    rates.variable({ _tag: 'MaterialRate', materialId }, methodId)
  if (!materialEntry) errors.push({ _tag: 'MissingMaterialRate', materialId, componentKey: component.key })
  const materialLine = materialEntry && evaluate(materialEntry, { _tag: 'MaterialCharge', materialId, stockFormatId })

  const inkEntry =
    methodId && inkKey && rates.variable({ _tag: 'InkRate', printingMethodId: methodId, inkKey }, methodId)
  const inkLine = inkEntry && evaluate(inkEntry, { _tag: 'InkCharge', printingMethodId: methodId, inkKey })

  const finishLines: ChargeLine[] = []
  for (const finish of component.finishes) {
    const { finishId, finishTypeKey, sideMultiplier, discreteParam, linearMeters } = finish
    const entry = finishEntry(finish, target => rates.variable(target, methodId))
    if (!entry) continue
    const line = evaluate(
      entry,
      { _tag: 'FinishCharge', finishId, finishTypeKey },
      { sideMultiplier: isPerSide(entry.target) ? sideMultiplier : 1, discreteParam, linearMeters },
    )
    if (line) finishLines.push(line)
  }

  return (
    materialLine && {
      key: component.key,
      materialLine,
      cuttingLine: cuttingLine(component, rates),
      inkLine,
      finishLines,
      sheetsUsed: component.sheetsUsed,
    }
  )
}

/** A finish's own rate wins over its type's, per-side over plain ones. */
const finishEntry = (
  { finishId, finishTypeKey }: PricingFinish,
  find: (target: PricingTarget) => AgreedEntry | undefined,
): AgreedEntry | undefined =>
  find({ _tag: 'FinishRate', finishId, multiplyBySides: true }) ??
  find({ _tag: 'FinishRate', finishId, multiplyBySides: false }) ??
  find({ _tag: 'FinishTypeRate', finishTypeKey, multiplyBySides: true }) ??
  find({ _tag: 'FinishTypeRate', finishTypeKey, multiplyBySides: false })

const isPerSide = (t: PricingTarget): boolean =>
  (t._tag === 'FinishRate' || t._tag === 'FinishTypeRate') && t.multiplyBySides

function cuttingLine(component: PricingComponent, rates: RateLookup): ChargeLine | undefined {
  const { sheetsUsed, guillotineCutsPerSheet: cutsPerSheet } = component
  if (sheetsUsed <= 0 || cutsPerSheet <= 0) return undefined
  const entry = rates.variable({ _tag: 'GuillotineCutting' }, component.printingMethodId)
  if (!entry) return undefined
  const costPerSheet = Money.rounded(plainAmount(entry.rate).times(cutsPerSheet))
  return {
    kind: { _tag: 'CuttingCharge', cutsPerSheet },
    componentKey: component.key,
    unitPrice: costPerSheet,
    quantity: dec(sheetsUsed),
    total: Money.rounded(costPerSheet.times(sheetsUsed)),
  }
}

function orderVariableCharges(
  subject: PricingSubject,
  methodId: PrintingMethodId | undefined,
  rates: RateLookup,
): ChargeLine[] {
  const { categoryId, foldKey, bindingKey } = subject
  const lines: ChargeLine[] = []
  const charge = (target: PricingTarget, kind: ChargeKind, quantity: number) => {
    const entry = rates.variable(target, methodId)
    if (entry) lines.push(orderLine(entry.rate, kind, dec(quantity)))
  }

  for (const processKey of new Set(subject.components.map(c => c.printingProcessKey)))
    if (processKey !== undefined)
      charge(
        { _tag: 'PrintingProcessRate', processKey },
        { _tag: 'PrintingProcessCharge', processKey },
        subject.quantity,
      )
  charge({ _tag: 'CategoryRate', categoryId }, { _tag: 'CategoryCharge', categoryId }, subject.quantity)
  if (foldKey !== undefined) charge({ _tag: 'FoldRate', foldKey }, { _tag: 'FoldCharge', foldKey }, subject.quantity)
  if (bindingKey !== undefined)
    charge({ _tag: 'BindingRate', bindingKey }, { _tag: 'BindingCharge', bindingKey }, subject.quantity)
  const extraVersions = VersionCount.extraVersions(subject.versionCount)
  if (extraVersions > 0)
    charge({ _tag: 'VersionChange' }, { _tag: 'VersionChangeCharge', extraVersions }, extraVersions)
  return lines
}

/** Order-level lines round only the total, not the unit price it is computed from. */
function orderLine(rate: PriceEntry['rate'], kind: ChargeKind, quantity: Decimal): ChargeLine {
  const amount = plainAmount(rate)
  return rate._tag === 'FlatFee'
    ? singleLine(kind, Money.rounded(amount))
    : { kind, unitPrice: Money.rounded(amount), quantity, total: Money.rounded(amount.times(quantity)) }
}

const basisPriority: Record<VolumeBasis, number> = { TotalPressSheets: 2, TotalAreaSqM: 1, FinishedUnits: 0 }

/** Multiplier of the tier the order reaches on the most specific matching curve; among equally specific curves press
 * sheets win over area over units. Curves whose metric is zero for this order don't apply.
 */
function resolveVolumeMultiplier(
  subject: PricingSubject,
  methodId: PrintingMethodId | undefined,
  curves: readonly VolumeCurve[],
): Decimal {
  const volumeOf = (basis: VolumeBasis): Decimal => {
    switch (basis) {
      case 'FinishedUnits':
        return dec(subject.quantity)
      case 'TotalPressSheets':
        return dec(subject.components.reduce((sum, c) => sum + c.sheetsUsed, 0))
      case 'TotalAreaSqM':
        return Decimals.sum(subject.components.map(c => c.areaPerUnitSqM.times(c.totalFlatUnits)))
    }
  }

  let best: { curve: VolumeCurve; volume: Decimal; rank: number } | undefined
  for (const curve of curves) {
    if (!PricingScope.matches(curve.scope, subject.categoryId, methodId)) continue
    const rank = PricingScope.specificity(curve.scope) * 10 + basisPriority[curve.basis]
    if (best && rank <= best.rank) continue
    const volume = volumeOf(curve.basis)
    if (volume.gt(0)) best = { curve, volume, rank }
  }
  if (!best) return Decimals.one

  let reached: VolumeTier | undefined
  for (const tier of best.curve.tiers)
    if (VolumeTier.matches(tier, best.volume) && (!reached || tier.minThreshold.gt(reached.minThreshold)))
      reached = tier
  return reached?.multiplier ?? Decimals.one
}

export function speedMultiplierSummary(
  speed: ManufacturingSpeed,
  pricelist: Pricelist,
  context: DynamicPricingContext,
): SpeedMultiplierSummary {
  const policy = pricelist.speedPolicies[speed]
  const baseMultiplier = policy?.baseMultiplier ?? Decimals.one
  let effectiveMultiplier = baseMultiplier
  if (policy?.subjectToSurge) {
    for (const q of policy.queueThresholds)
      if (q.minUtilisation.lte(context.globalUtilisation))
        effectiveMultiplier = effectiveMultiplier.plus(q.additionalMultiplier)
    for (const b of context.busyPeriods) effectiveMultiplier = effectiveMultiplier.plus(b.additionalMultiplier)
    effectiveMultiplier = Decimals.min(effectiveMultiplier, context.expressMultiplierCap)
  }
  return {
    speed,
    baseMultiplier,
    effectiveMultiplier,
    surchargePercent: Decimals.round(effectiveMultiplier.minus(1).times(100), 0),
  }
}

function adjustForSpeed(
  speed: ManufacturingSpeed,
  pricelist: Pricelist,
  context: DynamicPricingContext,
  subtotal: Money,
): ChargeLine | undefined {
  const { effectiveMultiplier } = speedMultiplierSummary(speed, pricelist, context)
  if (effectiveMultiplier.eq(1)) return undefined
  const adjusted = Money.rounded(subtotal.times(effectiveMultiplier))
  return singleLine({ _tag: 'SpeedAdjustment', speed, effectiveMultiplier }, Money.sub(adjusted, subtotal))
}

/** One fee per distinct finish, printing method, fold and binding of the order, and one per extra artwork version.
 * A finish type's fee applies once, unless a finish of that type has a fee of its own.
 */
function collectSetupFees(
  subject: PricingSubject,
  methodId: PrintingMethodId | undefined,
  rates: RateLookup,
): ChargeLine[] {
  const lines: ChargeLine[] = []
  const charge = (entry: AgreedEntry | undefined): boolean => {
    if (entry)
      lines.push(singleLine({ _tag: 'SetupFee', target: entry.target }, Money.rounded(plainAmount(entry.rate))))
    return entry !== undefined
  }
  const setup = (target: PricingTarget, method = methodId) => rates.setup(target, method)

  const seenFinishes = new Set<string>()
  const chargedTypes = new Set<string>()
  const pendingTypes = new Set<string>()
  for (const component of subject.components)
    for (const { finishId, finishTypeKey } of component.finishes) {
      if (seenFinishes.has(finishId)) continue
      seenFinishes.add(finishId)
      const entry =
        setup({ _tag: 'FinishRate', finishId, multiplyBySides: false }) ??
        setup({ _tag: 'FinishRate', finishId, multiplyBySides: true })
      if (charge(entry)) chargedTypes.add(finishTypeKey)
      else pendingTypes.add(finishTypeKey)
    }
  for (const finishTypeKey of pendingTypes)
    if (!chargedTypes.has(finishTypeKey))
      charge(
        setup({ _tag: 'FinishTypeRate', finishTypeKey, multiplyBySides: false }) ??
          setup({ _tag: 'FinishTypeRate', finishTypeKey, multiplyBySides: true }),
      )

  for (const printingMethodId of new Set(subject.components.map(c => c.printingMethodId)))
    if (printingMethodId !== undefined)
      charge(setup({ _tag: 'PrintingMethodRate', printingMethodId }, printingMethodId))
  if (subject.foldKey !== undefined) charge(setup({ _tag: 'FoldRate', foldKey: subject.foldKey }))
  if (subject.bindingKey !== undefined) charge(setup({ _tag: 'BindingRate', bindingKey: subject.bindingKey }))

  const extraVersions = VersionCount.extraVersions(subject.versionCount)
  const versionEntry = extraVersions > 0 ? setup({ _tag: 'VersionChange' }) : undefined
  if (versionEntry) {
    const unitPrice = Money.rounded(plainAmount(versionEntry.rate))
    lines.push({
      kind: { _tag: 'VersionChangeCharge', extraVersions },
      unitPrice,
      quantity: dec(extraVersions),
      total: Money.rounded(unitPrice.times(extraVersions)),
    })
  }
  return lines
}

/** Checks every constraint of `promo` (reporting all violations) and computes its effect on an item or cart net total. */
export function evaluatePromo(
  promo: PromoCode,
  categoryIds: readonly CategoryId[],
  netBeforePromo: Money,
  currency: Currency,
  { now, customerId, customerSegment }: PromoContext,
): Result<PromoEvaluation, NonEmpty<SinglePricingError>> {
  const { code, benefit, constraints: c } = promo
  const errors: SinglePricingError[] = []
  const notEligible = (reason: string) => errors.push({ _tag: 'PromoCodeNotEligible', code, reason })

  if (!promo.isActive) errors.push({ _tag: 'PromoCodeInactive', code })
  if ((c.validFrom !== undefined && now < c.validFrom) || (c.validUntil !== undefined && now > c.validUntil))
    errors.push({ _tag: 'PromoCodeExpired', code })
  if (c.maxUses !== undefined && c.currentUses >= c.maxUses) errors.push({ _tag: 'PromoCodeUsageLimitReached', code })
  if (c.minimumOrderNet && netBeforePromo.lt(c.minimumOrderNet)) notEligible('Order net total below minimum')
  if (c.allowedCategories.length > 0 && !categoryIds.some(id => c.allowedCategories.includes(id)))
    notEligible(`Categories '${categoryIds.join(', ')}' not eligible`)
  if (c.allowedSegments.length > 0 && !(customerSegment && c.allowedSegments.includes(customerSegment)))
    notEligible('Customer segment not eligible')
  if (c.allowedCustomerIds.length > 0 && !(customerId && c.allowedCustomerIds.includes(customerId)))
    notEligible('Customer not eligible')
  if (isNonEmpty(errors)) return err(errors)

  const evaluation = (discountNet: Money, freeDelivery = false): Result<PromoEvaluation, never> =>
    ok({ codeId: promo.id, code, benefit, discountNet, freeDelivery })
  switch (benefit._tag) {
    case 'PercentageOff':
      return evaluation(Money.rounded(Money.atMost(Percentage.of100(benefit.percent, netBeforePromo), netBeforePromo)))
    case 'FixedAmountOff': {
      const { amount, currency: actual } = benefit.amount
      return actual === currency
        ? evaluation(Money.rounded(Money.atMost(amount, netBeforePromo)))
        : err([{ _tag: 'CurrencyMismatch', expected: currency, actual }])
    }
    case 'FreeDelivery':
      return evaluation(Money.zero, true)
  }
}

export const DefaultLowMarginThreshold: Percentage = Percentage.unsafe(15)

/** Compares a quote's net price with the production cost. Materials and finishes without a usable cost entry count as
 * free of charge.
 */
export function analyzeMargin(
  subject: PricingSubject,
  quote: PriceQuote,
  costSheet: ProductionCostSheet,
  lowMarginThreshold: Percentage = DefaultLowMarginThreshold,
): Result<MarginAnalysis, SinglePricingError> {
  if (costSheet.currency !== quote.currency)
    return err({ _tag: 'CurrencyMismatch', expected: quote.currency, actual: costSheet.currency })

  const productionCostNet = Money.rounded(directCost(subject, costSheet).times(costSheet.overheadFactor))
  const sellingPriceNet = quote.netTotal
  const marginNet = Money.rounded(sellingPriceNet.minus(productionCostNet))
  const marginPercent = Money.isPositive(productionCostNet)
    ? Decimals.round(marginNet.dividedBy(productionCostNet).times(100), 2)
    : Decimals.hundred
  const isBelowCost = sellingPriceNet.lt(productionCostNet)

  const warnings: MarginWarning[] = []
  if (isBelowCost)
    warnings.push({ _tag: 'BelowProductionCost', shortfall: Money.rounded(productionCostNet.minus(sellingPriceNet)) })
  else if (marginPercent.lt(lowMarginThreshold))
    warnings.push({
      _tag: 'LowMargin',
      actualPercent: Percentage.unsafe(Decimals.min(Decimals.max(marginPercent, Decimals.zero), Decimals.hundred)),
      thresholdPercent: lowMarginThreshold,
    })
  return ok({ productionCostNet, sellingPriceNet, marginNet, marginPercent, isBelowCost, warnings })
}

function directCost(subject: PricingSubject, { entries }: ProductionCostSheet): Money {
  let total = Money.zero
  const add = (
    entry: ProductionCostSheet['entries'][number] | undefined,
    input: Omit<RateInput, 'rate' | 'target'>,
  ) => {
    const cost = entry && evaluateRate({ ...input, rate: entry.rate, target: entry.target })
    if (cost?.ok) total = Money.add(total, cost.value.total)
  }
  const orderQuantity = subject.quantity
  for (const component of subject.components) {
    const { materialId } = component
    add(
      entries.find(e => e.target._tag === 'MaterialRate' && e.target.materialId === materialId),
      { kind: { _tag: 'MaterialCharge', materialId }, component, orderQuantity },
    )
    for (const { finishId, finishTypeKey, sideMultiplier, discreteParam, linearMeters } of component.finishes)
      add(
        entries.find(e => e.target._tag === 'FinishRate' && e.target.finishId === finishId),
        {
          kind: { _tag: 'FinishCharge', finishId, finishTypeKey },
          component,
          orderQuantity,
          sideMultiplier,
          discreteParam,
          linearMeters,
        },
      )
  }
  return total
}
