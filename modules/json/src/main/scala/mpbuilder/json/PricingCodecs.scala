package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.json.JsonSupport.given
import mpbuilder.pricing.*

/** Codecs for the public `pricing` model (pricelists, agreements, promos, cost sheets, quotes). */
object PricingCodecs:

  given Codec[PriceEntryId] = stringOpaque("PriceEntryId")(PriceEntryId(_))(_.value)

  given Codec[InkBillingKey]          = ConfiguredCodec.derived
  given Codec[PricingTarget]          = ConfiguredCodec.derived
  given Codec[PricingScope]           = ConfiguredCodec.derived
  given Codec[ChargePhase]            = ConfiguredCodec.derived
  given Codec[PriceEntry]             = ConfiguredCodec.derived
  given Codec[VolumeBasis]            = ConfiguredCodec.derived
  given Codec[VolumeCurve]            = ConfiguredCodec.derived
  given Codec[VolumeTier]             = ConfiguredCodec.derived
  given Codec[QueueThreshold]         = ConfiguredCodec.derived
  given Codec[SpeedSurchargePolicy]   = ConfiguredCodec.derived
  given Codec[TaxPolicy]              = ConfiguredCodec.derived
  given Codec[Pricelist]              = ConfiguredCodec.derived
  given Codec[AgreementTarget]        = ConfiguredCodec.derived
  given Codec[CustomerPriceAgreement] = ConfiguredCodec.derived
  given Codec[PromoBenefit]           = ConfiguredCodec.derived
  given Codec[PromoConstraints]       = ConfiguredCodec.derived
  given Codec[PromoCode]              = ConfiguredCodec.derived
  given Codec[AreaTier]               = ConfiguredCodec.derived
  given Codec[ChargeKind]             = ConfiguredCodec.derived
  given Codec[ChargeLine]             = ConfiguredCodec.derived
  given Codec[ComponentQuote]         = ConfiguredCodec.derived
  given Codec[PricingFinish]          = ConfiguredCodec.derived
  given Codec[PricingComponent]       = ConfiguredCodec.derived
  given Codec[AreaTierBasis]          = ConfiguredCodec.derived
  given Codec[RateModel]              = ConfiguredCodec.derived
  given Codec[CostEntry]              = ConfiguredCodec.derived
  given Codec[ProductionCostSheet]    = ConfiguredCodec.derived
  given Codec[BusyPeriodMultiplier]   = ConfiguredCodec.derived
  given Codec[DynamicPricingContext]  = ConfiguredCodec.derived
  given Codec[PricingSubject]         = ConfiguredCodec.derived
  given Codec[TaxSummary]             = ConfiguredCodec.derived
  given Codec[PriceQuote]             = ConfiguredCodec.derived
  given Codec[MarginWarning]          = ConfiguredCodec.derived
  given Codec[MarginAnalysis]         = ConfiguredCodec.derived
  given Codec[PricingError]           = ConfiguredCodec.derived
