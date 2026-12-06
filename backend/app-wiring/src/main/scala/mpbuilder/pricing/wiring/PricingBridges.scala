package mpbuilder.pricing
package wiring

import mpbuilder.manufacturing.CapacitySnapshot

/** Cross-context ACL bridge translating `manufacturing`'s live capacity into `pricing`'s dynamic context. */
object PricingBridges:

  def toDynamicPricingContext(
      snapshot: CapacitySnapshot,
      busyPeriods: List[BusyPeriodMultiplier] = Nil,
      expressMultiplierCap: BigDecimal = BigDecimal(2),
  ): DynamicPricingContext =
    DynamicPricingContext(
      globalUtilisation = snapshot.globalUtilisation,
      busyPeriods = busyPeriods,
      expressMultiplierCap = expressMultiplierCap,
    )
