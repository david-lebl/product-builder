package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** Codecs for the public `pricing` model (pricelists, agreements, promos, cost sheets, quotes). */
object PricingCodecs:

  given JsonValueCodec[PriceEntryId] = stringOpaque("PriceEntryId")(PriceEntryId(_))(_.value)

  given JsonValueCodec[InkBillingKey]          = derived
  given JsonValueCodec[PricingTarget]          = derived
  given JsonValueCodec[PricingScope]           = derived
  given JsonValueCodec[ChargePhase]            = derived
  given JsonValueCodec[PriceEntry]             = derived
  given JsonValueCodec[VolumeBasis]            = derived
  given JsonValueCodec[VolumeCurve]            = derived
  given JsonValueCodec[VolumeTier]             = derived
  given JsonValueCodec[QueueThreshold]         = derived
  given JsonValueCodec[SpeedSurchargePolicy]   = derived
  given JsonValueCodec[TaxPolicy]              = derived
  given JsonValueCodec[Pricelist]              = derived
  given JsonValueCodec[AgreementTarget]        = derived
  given JsonValueCodec[CustomerPriceAgreement] = derived
  given JsonValueCodec[PromoBenefit]           = derived
  given JsonValueCodec[PromoConstraints]       = derived
  given JsonValueCodec[PromoCode]              = derived
  given JsonValueCodec[AreaTier]               = derived
  given JsonValueCodec[ChargeKind]             = derived
  given JsonValueCodec[ChargeLine]             = derived
  given JsonValueCodec[ComponentQuote]         = derived
  given JsonValueCodec[PricingFinish]          = derived
  given JsonValueCodec[PricingComponent]       = derived
  given JsonValueCodec[AreaTierBasis]          = derived
  given JsonValueCodec[RateModel]              = derived
  given JsonValueCodec[CostEntry]              = derived
  given JsonValueCodec[ProductionCostSheet]    = derived
  given JsonValueCodec[BusyPeriodMultiplier]   = derived
  given JsonValueCodec[DynamicPricingContext]  = derived
  given JsonValueCodec[PricingSubject]         = derived
  given JsonValueCodec[TaxSummary]             = derived
  given JsonValueCodec[PriceQuote]             = derived
  given JsonValueCodec[MarginWarning]          = derived
  given JsonValueCodec[MarginAnalysis]         = derived
  given JsonValueCodec[PricingError]           = derived
