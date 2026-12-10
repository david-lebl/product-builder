package mpbuilder.json.schema

import zio.NonEmptyChunk

import zio.schema.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.shared.*
import mpbuilder.json.schema.SharedSchemas.given
import mpbuilder.pricing.*

/** OpenAPI schemas for the public `pricing` model (pricelists, agreements, promos, cost sheets, quotes). */
object PricingSchemas:

  given Schema[PriceEntryId] = stringOpaque("PriceEntryId")(PriceEntryId(_))(_.value)

  given Schema[AreaTier]               = DeriveSchema.gen
  given Schema[VolumeTier]             = DeriveSchema.gen
  given Schema[ComponentQuote]         = DeriveSchema.gen
  given Schema[PricingComponent]       = DeriveSchema.gen
  given Schema[Pricelist]              = DeriveSchema.gen
  given Schema[AgreementTarget]        = DeriveSchema.gen
  given Schema[CustomerPriceAgreement] = DeriveSchema.gen
  given Schema[PromoCode]              = DeriveSchema.gen
  given Schema[ProductionCostSheet]    = DeriveSchema.gen
  given Schema[DynamicPricingContext]  = DeriveSchema.gen
  given Schema[PricingSubject]         = DeriveSchema.gen
  given Schema[PriceQuote]             = DeriveSchema.gen
  given Schema[MarginAnalysis]         = DeriveSchema.gen
  // Recursive through its `NonEmptyChunk[PricingError]` case.
  given pricingErrorsSchema: Schema[NonEmptyChunk[PricingError]] =
    Schema.nonEmptyChunk(using Schema.defer(pricingErrorSchema))
  given pricingErrorSchema: Schema[PricingError] = DeriveSchema.gen[PricingError]
