package mpbuilder.manufacturing.sample

import mpbuilder.catalog.sample.SampleCatalog.*
import mpbuilder.manufacturing.*
import mpbuilder.shared.*

/** Bootstrap `SpeedAvailabilityPolicy` rules for the bootstrap catalog categories (every runtime, production included). */
object SampleSpeedPolicies:

  val all: List[SpeedAvailabilityPolicy] = List(
    SpeedAvailabilityPolicy(
      businessCardsId,
      ManufacturingSpeed.Express,
      maxQuantity = Some(2000),
      blockedFinishOps = Set(FinishingOperation.EmbossingOrFoil)
    ),
    SpeedAvailabilityPolicy(flyersId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(brochuresId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(bookletsId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(postcardsId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(stickersId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(calendarsId, ManufacturingSpeed.Express, maxQuantity = Some(2000)),
    SpeedAvailabilityPolicy(bannersId, ManufacturingSpeed.Express, maxQuantity = Some(500)),
    SpeedAvailabilityPolicy(rollUpsId, ManufacturingSpeed.Express, maxQuantity = Some(500)),
    SpeedAvailabilityPolicy(packagingId, ManufacturingSpeed.Express, maxQuantity = Some(500))
  )
