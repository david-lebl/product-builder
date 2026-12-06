package mpbuilder.pricing
package adapters

import mpbuilder.manufacturing.CapacitySnapshot

/** ACL bridge translating `manufacturing`'s live `CapacitySnapshot` into `pricing`'s `DynamicPricingContext`. */
object ManufacturingCapacityBridge:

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
