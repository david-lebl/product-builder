package mpbuilder.json

import zio.NonEmptyChunk

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.pricing.*

/** JSON codecs for the public `pricing` model (pricelists, agreements, promos, cost sheets, quotes). */
object PricingCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given JsonValueCodec[AreaTierBasis]        = derived
  given JsonValueCodec[RateModel]            = derived
  given JsonValueCodec[ChargePhase]          = derived
  given JsonValueCodec[PricingTarget]        = derived
  given JsonValueCodec[VolumeBasis]          = derived
  given JsonValueCodec[PromoBenefit]         = derived
  given JsonValueCodec[PromoLifecycleStatus] = derived
  given JsonValueCodec[ChargeKind]           = derived
  given JsonValueCodec[MarginWarning]        = derived

  given JsonValueCodec[PriceEntryId] = stringOpaque("PriceEntryId")(PriceEntryId(_))(_.value)

  given JsonValueCodec[AreaTier]               = derived
  given JsonValueCodec[VolumeTier]             = derived
  given JsonValueCodec[ComponentQuote]         = derived
  given JsonValueCodec[PricingComponent]       = derived
  given JsonValueCodec[Pricelist]              = derived
  given JsonValueCodec[AgreementTarget]        = derived
  given JsonValueCodec[CustomerPriceAgreement] = derived
  given JsonValueCodec[PromoCode]              = derived
  given JsonValueCodec[ProductionCostSheet]    = derived
  given JsonValueCodec[DynamicPricingContext]  = derived
  given JsonValueCodec[PricingSubject]         = derived
  given JsonValueCodec[PriceQuote]             = derived
  given JsonValueCodec[MarginAnalysis]         = derived
  // Recursive through its `NonEmptyChunk[PricingError]` case.
  given pricingErrorCodec: JsonValueCodec[PricingError] = derived
