package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given
import mpbuilder.pricing.*

/** OpenAPI schemas for the public `pricing` model (pricelists, agreements, promos, cost sheets, quotes). */
object PricingSchemas:

  given Schema[PriceEntryId] = stringOpaque("PriceEntryId")

  given Schema[AreaTier]                         = Schema.derived
  given Schema[VolumeTier]                       = Schema.derived
  given Schema[AreaTierBasis]                    = Schema.derived
  given Schema[RateModel]                        = Schema.derived
  given Schema[ChargePhase]                      = Schema.derived
  given Schema[PricingTarget]                    = Schema.derived
  given Schema[VolumeBasis]                      = Schema.derived
  given Schema[PriceEntry]                       = Schema.derived
  given Schema[ComponentQuote]                   = Schema.derived
  given Schema[PricingComponent]                 = Schema.derived
  given Schema[Pricelist]                        = Schema.derived
  given Schema[AgreementTarget]                  = Schema.derived
  given Schema[CustomerPriceAgreement]           = Schema.derived
  given Schema[PromoCode]                        = Schema.derived
  given Schema[ProductionCostSheet]              = Schema.derived
  given Schema[DynamicPricingContext]            = Schema.derived
  given Schema[PricingSubject]                   = Schema.derived
  given Schema[PriceQuote]                       = Schema.derived
  given Schema[MarginAnalysis]                   = Schema.derived
  given pricingErrorSchema: Schema[PricingError] =
    given Schema[PricingError] = ref("mpbuilder.pricing.PricingError")
    Schema.derived[PricingError]
