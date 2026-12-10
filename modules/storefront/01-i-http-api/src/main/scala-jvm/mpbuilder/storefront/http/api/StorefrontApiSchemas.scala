package mpbuilder.storefront
package http.api

import zio.schema.*

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** OpenAPI schemas of the Storefront BFF models and request bodies (the JSON itself: [[StorefrontApiCodecs]]). */
object StorefrontApiSchemas:
  export mpbuilder.api.ApiKernelSchemas.given
  import mpbuilder.api.ApiKernelSchemas.given

  given Schema[StorefrontError]            = DeriveSchema.gen
  given Schema[ExchangeRateQuote]          = DeriveSchema.gen
  given Schema[ArtworkUploadPayload]       = DeriveSchema.gen
  given Schema[ProductBuilderQuoteResult]  = DeriveSchema.gen
  given Schema[PriceMatrix]                = DeriveSchema.gen
  given Schema[PriceMatrixRequest]         = DeriveSchema.gen
  given Schema[ShopperSession]             = DeriveSchema.gen
  given Schema[SignedIn]                   = DeriveSchema.gen
  given Schema[CheckoutSource]             = DeriveSchema.gen
  given Schema[CheckoutOptionsView]        = DeriveSchema.gen
  given Schema[CheckoutPreview]            = DeriveSchema.gen
  given Schema[SubmitCheckoutCmd]          = DeriveSchema.gen
  given Schema[CheckoutConfirmation]       = DeriveSchema.gen
  given Schema[CompatibleFinishesRequest]  = DeriveSchema.gen
  given Schema[FinishLimitsRequest]        = DeriveSchema.gen
  given Schema[ConfigureAndQuoteRequest]   = DeriveSchema.gen
  given Schema[PricePresetRequest]         = DeriveSchema.gen
  given Schema[PasswordLoginRequest]       = DeriveSchema.gen
  given Schema[OtpRequest]                 = DeriveSchema.gen
  given Schema[OtpVerifyRequest]           = DeriveSchema.gen
  given Schema[AddToCartRequest]           = DeriveSchema.gen
  given Schema[UpdateCartLineRequest]      = DeriveSchema.gen
  given Schema[CartLineConfiguration]      = DeriveSchema.gen
  given Schema[UpdateCopiesRequest]        = DeriveSchema.gen
  given Schema[ProductionNoteRequest]      = DeriveSchema.gen
  given Schema[ApplyPromoRequest]          = DeriveSchema.gen
  given Schema[CartResponse]               = DeriveSchema.gen
  given Schema[CheckoutOptionsRequest]     = DeriveSchema.gen
  given Schema[CheckoutPreviewRequest]     = DeriveSchema.gen
  given Schema[UpdateAddressesRequest]     = DeriveSchema.gen
  given Schema[DraftArtworkRequest]        = DeriveSchema.gen
  given Schema[OrderLineArtworkRequest]    = DeriveSchema.gen
  given Schema[CreateDesignRequest]        = DeriveSchema.gen
  given Schema[SaveDesignRequest]          = DeriveSchema.gen
  given Schema[RenameDesignRequest]        = DeriveSchema.gen
  given Schema[DuplicateDesignRequest]     = DeriveSchema.gen
  given Schema[CheckDesignAssetsRequest]   = DeriveSchema.gen
  given Schema[CheckDesignAssetsResponse]  = DeriveSchema.gen
  given Schema[RegisterDesignAssetRequest] = DeriveSchema.gen
