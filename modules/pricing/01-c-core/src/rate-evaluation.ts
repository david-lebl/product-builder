import {
  absurd,
  type Case,
  type Decimal,
  Decimals,
  dec,
  err,
  Money,
  ok,
  type Quantity,
  type Result,
  SquareMeters,
} from '@mpb/shared'
import type { PricingError } from './errors.ts'
import type { AreaTier, ChargeKind, ChargeLine, PricingComponent, PricingTarget, RateModel } from './models.ts'

export type RateFailure = Case<
  PricingError,
  'NoMatchingAreaTier' | 'MissingLinearLength' | 'MissingDiscreteParam' | 'MissingDiscreteRate'
>

export type RateInput = {
  rate: RateModel
  target: PricingTarget
  kind: ChargeKind
  component: PricingComponent
  orderQuantity: Quantity
  sideMultiplier?: number
  discreteParam?: number | undefined
  linearMeters?: Decimal | undefined
}

/** `rate × quantity` as a line: the unit price is rounded before it is multiplied. */
const line = (kind: ChargeKind, component: PricingComponent, unitPrice: Money, quantity: Decimal): ChargeLine => ({
  kind,
  componentKey: component.key,
  unitPrice,
  quantity,
  total: Money.rounded(unitPrice.times(quantity)),
})

/** Charges a component by any rate model: the billing unit follows from the rate, not from the material. */
export function evaluateRate({
  rate,
  target,
  kind,
  component: c,
  orderQuantity,
  sideMultiplier = 1,
  discreteParam,
  linearMeters,
}: RateInput): Result<ChargeLine, RateFailure> {
  const unit = (amount: Money): Money => Money.rounded(sideMultiplier === 1 ? amount : amount.times(sideMultiplier))
  const totalArea = (): Decimal => c.areaPerUnitSqM.times(c.totalFlatUnits)

  switch (rate._tag) {
    case 'PerUnit':
      return ok(line(kind, c, unit(rate.rate), dec(c.totalFlatUnits)))
    case 'PerSheet':
      return ok(line(kind, c, unit(rate.rate), dec(c.sheetsUsed > 0 ? c.sheetsUsed : c.totalFlatUnits)))
    case 'PerSqMeter': {
      const area = totalArea()
      return ok(line(kind, c, unit(rate.rate), rate.minBillableArea ? Decimals.max(area, rate.minBillableArea) : area))
    }
    case 'TieredArea': {
      const area = totalArea()
      const lookupArea = SquareMeters.unsafe(rate.basis === 'PerItemArea' ? c.areaPerUnitSqM : area)
      const tier = highestTier(rate.tiers, lookupArea)
      return tier
        ? ok(line(kind, c, unit(tier.ratePerSqM), area))
        : err({ _tag: 'NoMatchingAreaTier', materialId: c.materialId, areaSqM: lookupArea })
    }
    case 'PerLinearMeter':
      return linearMeters === undefined
        ? err({ _tag: 'MissingLinearLength', target, componentKey: c.key })
        : ok(line(kind, c, unit(rate.rate), linearMeters.times(orderQuantity)))
    case 'PerPerimeterMeter':
      return ok(line(kind, c, unit(rate.rate), c.perimeterPerUnitM.times(c.totalFlatUnits)))
    case 'ByDiscreteParam': {
      if (discreteParam === undefined) return err({ _tag: 'MissingDiscreteParam', target, componentKey: c.key })
      const base = rate.rates[discreteParam]
      if (base === undefined) return err({ _tag: 'MissingDiscreteRate', target, paramValue: discreteParam })
      return ok(
        line(kind, c, unit(base), rate.scaleByArea ? c.areaPerUnitSqM.times(orderQuantity) : dec(orderQuantity)),
      )
    }
    case 'FlatFee':
      return ok(line(kind, c, unit(rate.amount), Decimals.one))
    default:
      return absurd(rate)
  }
}

/** The tier with the greatest threshold reached by `area` (the first one among equal thresholds). */
function highestTier(tiers: readonly AreaTier[], area: Decimal): AreaTier | undefined {
  let best: AreaTier | undefined
  for (const t of tiers) if (t.minArea.lte(area) && (!best || t.minArea.gt(best.minArea))) best = t
  return best
}

/** The amount of rates usable as a plain price per piece; area, length and table rates count as zero. */
export const plainAmount = (rate: RateModel): Money => {
  switch (rate._tag) {
    case 'PerUnit':
    case 'PerSheet':
      return rate.rate
    case 'FlatFee':
      return rate.amount
    default:
      return Money.zero
  }
}
