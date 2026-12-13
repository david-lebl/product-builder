package mpbuilder.storefront
package http.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.json.JsonSupport.derived

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** JSON codecs for Storefront BFF models, request bodies and the error envelope. */
object StorefrontApiCodecs:
  export mpbuilder.api.ApiKernelCodecs.given
  import mpbuilder.api.ApiKernelCodecs.given

  given JsonValueCodec[StorefrontError]            = derived
  given JsonValueCodec[ExchangeRateQuote]          = derived
  given JsonValueCodec[ArtworkUploadPayload]       = derived
  given JsonValueCodec[ProductBuilderQuoteResult]  = derived
  given JsonValueCodec[PriceMatrix]                = derived
  given JsonValueCodec[PriceMatrixRequest]         = derived
  given JsonValueCodec[ShopperSession]             = derived
  given JsonValueCodec[SignedIn]                   = derived
  given JsonValueCodec[CheckoutSource]             = derived
  given JsonValueCodec[CheckoutOptionsView]        = derived
  given JsonValueCodec[CheckoutPreview]            = derived
  given JsonValueCodec[SubmitCheckoutCmd]          = derived
  given JsonValueCodec[CheckoutConfirmation]       = derived
  given JsonValueCodec[CompatibleFinishesRequest]  = derived
  given JsonValueCodec[FinishLimitsRequest]        = derived
  given JsonValueCodec[ConfigureAndQuoteRequest]   = derived
  given JsonValueCodec[PricePresetRequest]         = derived
  given JsonValueCodec[PasswordLoginRequest]       = derived
  given JsonValueCodec[OtpRequest]                 = derived
  given JsonValueCodec[OtpVerifyRequest]           = derived
  given JsonValueCodec[AddToCartRequest]           = derived
  given JsonValueCodec[UpdateCartLineRequest]      = derived
  given JsonValueCodec[CartLineConfiguration]      = derived
  given JsonValueCodec[UpdateCopiesRequest]        = derived
  given JsonValueCodec[ProductionNoteRequest]      = derived
  given JsonValueCodec[ApplyPromoRequest]          = derived
  given JsonValueCodec[CartResponse]               = derived
  given JsonValueCodec[CheckoutOptionsRequest]     = derived
  given JsonValueCodec[CheckoutPreviewRequest]     = derived
  given JsonValueCodec[UpdateAddressesRequest]     = derived
  given JsonValueCodec[DraftArtworkRequest]        = derived
  given JsonValueCodec[OrderLineArtworkRequest]    = derived
  given JsonValueCodec[CreateDesignRequest]        = derived
  given JsonValueCodec[SaveDesignRequest]          = derived
  given JsonValueCodec[RenameDesignRequest]        = derived
  given JsonValueCodec[DuplicateDesignRequest]     = derived
  given JsonValueCodec[CheckDesignAssetsRequest]   = derived
  given JsonValueCodec[CheckDesignAssetsResponse]  = derived
  given JsonValueCodec[RegisterDesignAssetRequest] = derived

  // Collection bodies (zio-schema derives these from the element Schemas; jsoniter needs one codec each).
  given artworkSubmissionViewList: JsonValueCodec[List[ArtworkSubmissionView]] = derived
  given designSummaryList: JsonValueCodec[List[DesignSummary]]                 = derived
  given finishList: JsonValueCodec[List[Finish]]                               = derived
  given orderViewList: JsonValueCodec[List[OrderView]]                         = derived
  given showcaseListingList: JsonValueCodec[List[ShowcaseListing]]             = derived
  given finishTypeToBigDecimalMap: JsonValueCodec[Map[FinishType, BigDecimal]] = derived
