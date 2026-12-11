package mpbuilder.storefront
package http

import api.*
import mpbuilder.api.server.ApiSchemas.given
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import sttp.tapir.Schema

/** Tapir schemas (OpenAPI descriptions) of this BFF's models and request bodies, one per circe codec. */
object StorefrontApiSchemas:
  given Schema[StorefrontError]            = Schema.derived
  given Schema[ExchangeRateQuote]          = Schema.derived
  given Schema[ArtworkUploadPayload]       = Schema.derived
  given Schema[DualPriceQuote]             = Schema.derived
  given Schema[SpeedTierOption]            = Schema.derived
  given Schema[LocalizedChargeLine]        = Schema.derived
  given Schema[ProductBuilderQuoteResult]  = Schema.derived
  given Schema[PriceMatrixCell]            = Schema.derived
  given Schema[PriceMatrixRow]             = Schema.derived
  given Schema[PriceMatrix]                = Schema.derived
  given Schema[PriceMatrixRequest]         = Schema.derived
  given Schema[ShopperSession]             = Schema.derived
  given Schema[SignedIn]                   = Schema.derived
  given Schema[QuickOrderItem]             = Schema.derived
  given Schema[CheckoutSource]             = Schema.derived
  given Schema[CheckoutPrefill]            = Schema.derived
  given Schema[CheckoutOptionsView]        = Schema.derived
  given Schema[CheckoutPreview]            = Schema.derived
  given Schema[SubmitCheckoutCmd]          = Schema.derived
  given Schema[CheckoutConfirmation]       = Schema.derived
  given Schema[CompatibleFinishesRequest]  = Schema.derived
  given Schema[FinishLimitsRequest]        = Schema.derived
  given Schema[ConfigureAndQuoteRequest]   = Schema.derived
  given Schema[PricePresetRequest]         = Schema.derived
  given Schema[PasswordLoginRequest]       = Schema.derived
  given Schema[OtpRequest]                 = Schema.derived
  given Schema[OtpVerifyRequest]           = Schema.derived
  given Schema[AddToCartRequest]           = Schema.derived
  given Schema[UpdateCartLineRequest]      = Schema.derived
  given Schema[CartLineConfiguration]      = Schema.derived
  given Schema[UpdateCopiesRequest]        = Schema.derived
  given Schema[ProductionNoteRequest]      = Schema.derived
  given Schema[ApplyPromoRequest]          = Schema.derived
  given Schema[CartResponse]               = Schema.derived
  given Schema[CheckoutOptionsRequest]     = Schema.derived
  given Schema[CheckoutPreviewRequest]     = Schema.derived
  given Schema[UpdateAddressesRequest]     = Schema.derived
  given Schema[DraftArtworkRequest]        = Schema.derived
  given Schema[OrderLineArtworkRequest]    = Schema.derived
  given Schema[CreateDesignRequest]        = Schema.derived
  given Schema[SaveDesignRequest]          = Schema.derived
  given Schema[RenameDesignRequest]        = Schema.derived
  given Schema[DuplicateDesignRequest]     = Schema.derived
  given Schema[CheckDesignAssetsRequest]   = Schema.derived
  given Schema[CheckDesignAssetsResponse]  = Schema.derived
  given Schema[RegisterDesignAssetRequest] = Schema.derived
