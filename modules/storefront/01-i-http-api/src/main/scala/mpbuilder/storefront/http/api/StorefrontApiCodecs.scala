package mpbuilder.storefront
package http.api

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.json.JsonSupport.given

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** circe codecs for Storefront BFF models, request bodies and the error envelope. */
object StorefrontApiCodecs:
  export mpbuilder.api.ApiKernelCodecs.given

  given Codec[StorefrontError]            = ConfiguredCodec.derived
  given Codec[ExchangeRateQuote]          = ConfiguredCodec.derived
  given Codec[ArtworkUploadPayload]       = ConfiguredCodec.derived
  given Codec[DualPriceQuote]             = ConfiguredCodec.derived
  given Codec[SpeedTierOption]            = ConfiguredCodec.derived
  given Codec[LocalizedChargeLine]        = ConfiguredCodec.derived
  given Codec[ProductBuilderQuoteResult]  = ConfiguredCodec.derived
  given Codec[PriceMatrixCell]            = ConfiguredCodec.derived
  given Codec[PriceMatrixRow]             = ConfiguredCodec.derived
  given Codec[PriceMatrix]                = ConfiguredCodec.derived
  given Codec[PriceMatrixRequest]         = ConfiguredCodec.derived
  given Codec[ShopperSession]             = ConfiguredCodec.derived
  given Codec[SignedIn]                   = ConfiguredCodec.derived
  given Codec[QuickOrderItem]             = ConfiguredCodec.derived
  given Codec[CheckoutSource]             = ConfiguredCodec.derived
  given Codec[CheckoutPrefill]            = ConfiguredCodec.derived
  given Codec[CheckoutOptionsView]        = ConfiguredCodec.derived
  given Codec[CheckoutPreview]            = ConfiguredCodec.derived
  given Codec[SubmitCheckoutCmd]          = ConfiguredCodec.derived
  given Codec[CheckoutConfirmation]       = ConfiguredCodec.derived
  given Codec[CompatibleFinishesRequest]  = ConfiguredCodec.derived
  given Codec[FinishLimitsRequest]        = ConfiguredCodec.derived
  given Codec[ConfigureAndQuoteRequest]   = ConfiguredCodec.derived
  given Codec[PricePresetRequest]         = ConfiguredCodec.derived
  given Codec[PasswordLoginRequest]       = ConfiguredCodec.derived
  given Codec[OtpRequest]                 = ConfiguredCodec.derived
  given Codec[OtpVerifyRequest]           = ConfiguredCodec.derived
  given Codec[AddToCartRequest]           = ConfiguredCodec.derived
  given Codec[UpdateCartLineRequest]      = ConfiguredCodec.derived
  given Codec[CartLineConfiguration]      = ConfiguredCodec.derived
  given Codec[UpdateCopiesRequest]        = ConfiguredCodec.derived
  given Codec[ProductionNoteRequest]      = ConfiguredCodec.derived
  given Codec[ApplyPromoRequest]          = ConfiguredCodec.derived
  given Codec[CartResponse]               = ConfiguredCodec.derived
  given Codec[CheckoutOptionsRequest]     = ConfiguredCodec.derived
  given Codec[CheckoutPreviewRequest]     = ConfiguredCodec.derived
  given Codec[UpdateAddressesRequest]     = ConfiguredCodec.derived
  given Codec[DraftArtworkRequest]        = ConfiguredCodec.derived
  given Codec[OrderLineArtworkRequest]    = ConfiguredCodec.derived
  given Codec[CreateDesignRequest]        = ConfiguredCodec.derived
  given Codec[SaveDesignRequest]          = ConfiguredCodec.derived
  given Codec[RenameDesignRequest]        = ConfiguredCodec.derived
  given Codec[DuplicateDesignRequest]     = ConfiguredCodec.derived
  given Codec[CheckDesignAssetsRequest]   = ConfiguredCodec.derived
  given Codec[CheckDesignAssetsResponse]  = ConfiguredCodec.derived
  given Codec[RegisterDesignAssetRequest] = ConfiguredCodec.derived
