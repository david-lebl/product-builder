import type { CapacitySnapshot } from '@mpb/manufacturing-core'
import { type BusyPeriodMultiplier, DynamicPricingContext } from '@mpb/pricing-core'
import type { Decimal } from '@mpb/shared'

/** ACL bridge translating manufacturing's live `CapacitySnapshot` into pricing's `DynamicPricingContext`. */
export const ManufacturingCapacityBridge = {
  toDynamicPricingContext: (
    snapshot: CapacitySnapshot,
    busyPeriods: readonly BusyPeriodMultiplier[] = [],
    expressMultiplierCap: Decimal = DynamicPricingContext.idle.expressMultiplierCap,
  ): DynamicPricingContext => ({
    globalUtilisation: snapshot.globalUtilisation,
    busyPeriods: [...busyPeriods],
    expressMultiplierCap,
  }),
}
