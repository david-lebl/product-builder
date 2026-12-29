package mpbuilder.storefront
package http.api

import mpbuilder.api.{ApiEndpoints, BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiEndpoints.*
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.ApiSchemas.given
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.catalog.*
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import StorefrontApi.Tags
import StorefrontApiCodecs.given
import StorefrontApiSchemas.given
import sttp.model.{Header, StatusCode}
import sttp.tapir.*
import sttp.tapir.json.jsoniter.*

/** Cross-compiled Tapir endpoint definitions for `/api/v1/storefront`, shared by the http4s server routes
  * (`modules/storefront/02-i-http`), OpenAPI generation, and the HTTP clients (`ui/http-client` JVM + JS).
  */
object StorefrontEndpoints:

  val base: EndpointInput[Unit] = api / "storefront"

  val failures: EndpointOutput[Failure[StorefrontError]] = errorOutput[StorefrontError]

  /** Private guest order link secret in `X-Order-Key`. Absent or malformed values decode to `None` so routes answer
    * with a typed `404 OrderLinkNotFound` error envelope.
    */
  val orderKey: EndpointInput[Option[OrderAccessKey]] =
    header[Option[String]](StorefrontApi.OrderKeyHeader)
      .description("Private guest order link secret")
      .map(_.flatMap(OrderAccessKey(_).toOption))(_.map(_.value))

  given Codec[String, OrderId, CodecFormat.TextPlain]     = opaqueCodec(OrderId(_), _.value)
  given Codec[String, OrderLineId, CodecFormat.TextPlain] = opaqueCodec(OrderLineId(_), _.value)
  given Codec[String, ArtworkId, CodecFormat.TextPlain]   = opaqueCodec(ArtworkId(_), _.value)
  given Codec[String, DesignId, CodecFormat.TextPlain]    = opaqueCodec(DesignId(_), _.value)
  given Codec[String, AssetId, CodecFormat.TextPlain]     = opaqueCodec(AssetId(_), _.value)
  given Codec[String, UploadId, CodecFormat.TextPlain]    = opaqueCodec(UploadId(_), _.value)
  given Codec[String, PartNumber, CodecFormat.TextPlain]  = opaqueCodec(PartNumber.parse, _.value.toString)
  given Codec[String, Currency, CodecFormat.TextPlain]    = enumCodec(Currency.values)

  // ── Catalog & Product Builder ──────────────────────────────────────────────

  val getCatalog: PublicEndpoint[Unit, Failure[StorefrontError], ProductCatalog, Any] =
    endpoint.get
      .in(base / "catalog")
      .out(jsonBody[ProductCatalog])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Active product catalog")

  val listShowcaseListings: PublicEndpoint[Unit, Failure[StorefrontError], List[ShowcaseListing], Any] =
    endpoint.get
      .in(base / "showcases")
      .out(jsonBody[List[ShowcaseListing]])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Showcase listings (sorted)")

  val getExchangeRate: PublicEndpoint[(Currency, Currency), Failure[StorefrontError], ExchangeRateQuote, Any] =
    endpoint.get
      .in(base / "currency" / "rate" / path[Currency]("from") / path[Currency]("to"))
      .out(jsonBody[ExchangeRateQuote])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Exchange rate between two currencies")

  val compatibleFinishes: PublicEndpoint[CompatibleFinishesRequest, Failure[StorefrontError], List[Finish], Any] =
    endpoint.post
      .in(base / "builder" / "compatible-finishes")
      .in(jsonBody[CompatibleFinishesRequest])
      .out(jsonBody[List[Finish]])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Finishes compatible with the selected component material/method")

  val finishParameterLimits
      : PublicEndpoint[FinishLimitsRequest, Failure[StorefrontError], Map[FinishType, BigDecimal], Any] =
    endpoint.post
      .in(base / "builder" / "finish-limits")
      .in(jsonBody[FinishLimitsRequest])
      .out(jsonBody[Map[FinishType, BigDecimal]])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Rule-derived maxima for finish parameters")

  val configureAndQuote: PublicEndpoint[
    (Option[SessionToken], ConfigureAndQuoteRequest),
    Failure[StorefrontError],
    ProductBuilderQuoteResult,
    Any
  ] =
    endpoint.post
      .in(base / "builder" / "quote")
      .in(authorization)
      .in(jsonBody[ConfigureAndQuoteRequest])
      .out(jsonBody[ProductBuilderQuoteResult])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Configure a product and price it (B2B dual pricing when signed in)")

  val pricePreset: PublicEndpoint[
    (Option[SessionToken], PricePresetRequest),
    Failure[StorefrontError],
    ProductBuilderQuoteResult,
    Any
  ] =
    endpoint.post
      .in(base / "builder" / "preset-quote")
      .in(authorization)
      .in(jsonBody[PricePresetRequest])
      .out(jsonBody[ProductBuilderQuoteResult])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Price a category preset")

  val quotePriceMatrix
      : PublicEndpoint[(Option[SessionToken], PriceMatrixRequest), Failure[StorefrontError], PriceMatrix, Any] =
    endpoint.post
      .in(base / "builder" / "price-matrix")
      .in(authorization)
      .in(jsonBody[PriceMatrixRequest])
      .out(jsonBody[PriceMatrix])
      .errorOut(failures)
      .tag(Tags.Catalog)
      .summary("Quantity × speed price tier matrix for a configuration")

  // ── Session & Authentication ───────────────────────────────────────────────

  val startSession: PublicEndpoint[Unit, Failure[StorefrontError], ShopperSession, Any] =
    endpoint.post
      .in(base / "session")
      .out(jsonBody[ShopperSession])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Start a guest session (send its token as `Authorization: Bearer` on every shopper call)")

  val currentSession: PublicEndpoint[Option[SessionToken], Failure[StorefrontError], ShopperSession, Any] =
    endpoint.get
      .in(base / "session")
      .in(authorization)
      .out(jsonBody[ShopperSession])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("The caller's session and, when signed in, customer account (401 once expired)")

  val loginWithPassword
      : PublicEndpoint[(Option[SessionToken], PasswordLoginRequest), Failure[StorefrontError], SignedIn, Any] =
    endpoint.post
      .in(base / "auth" / "login")
      .in(authorization)
      .in(jsonBody[PasswordLoginRequest])
      .out(jsonBody[SignedIn])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Password sign-in; replaces the caller's session (guest drafts and cart move to the customer)")

  val requestCustomerOtp: PublicEndpoint[OtpRequest, Failure[StorefrontError], OtpChallengeView, Any] =
    endpoint.post
      .in(base / "auth" / "otp" / "request")
      .in(jsonBody[OtpRequest])
      .out(jsonBody[OtpChallengeView])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Request a passwordless one-time code (e-mail, IČO or DIČ)")

  val verifyOtp: PublicEndpoint[(Option[SessionToken], OtpVerifyRequest), Failure[StorefrontError], SignedIn, Any] =
    endpoint.post
      .in(base / "auth" / "otp" / "verify")
      .in(authorization)
      .in(jsonBody[OtpVerifyRequest])
      .out(jsonBody[SignedIn])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Verify a one-time code; replaces the caller's session like password sign-in")

  val logout: PublicEndpoint[Option[SessionToken], Failure[StorefrontError], ShopperSession, Any] =
    endpoint.post
      .in(base / "auth" / "logout")
      .in(authorization)
      .out(jsonBody[ShopperSession])
      .errorOut(failures)
      .tag(Tags.Auth)
      .summary("Revoke the session; returns a fresh guest session")

  // ── Company Registry ───────────────────────────────────────────────────────

  val lookupCompany: PublicEndpoint[(String, Option[SessionToken]), Failure[StorefrontError], RegisteredCompany, Any] =
    endpoint.get
      .in(base / "company-registry" / path[String]("query"))
      .in(authorization)
      .out(jsonBody[RegisteredCompany])
      .errorOut(failures)
      .tag(Tags.Registry)
      .summary("Look a company up in ARES by IČO or legal-entity DIČ, to pre-fill company details")

  // ── Cart ───────────────────────────────────────────────────────────────────

  val getCart: PublicEndpoint[Option[SessionToken], Failure[StorefrontError], CartResponse, Any] =
    endpoint.get
      .in(base / "cart")
      .in(authorization)
      .out(jsonBody[CartResponse])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("The session's cart (absent until something is added)")

  val addToCart: PublicEndpoint[(Option[SessionToken], AddToCartRequest), Failure[StorefrontError], CartView, Any] =
    endpoint.post
      .in(base / "cart" / "lines")
      .in(authorization)
      .in(jsonBody[AddToCartRequest])
      .out(jsonBody[CartView])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Add a configured product to the cart")

  val getCartLineConfiguration
      : PublicEndpoint[(OrderLineId, Option[SessionToken]), Failure[StorefrontError], CartLineConfiguration, Any] =
    endpoint.get
      .in(base / "cart" / "lines" / path[OrderLineId]("lineId") / "configuration")
      .in(authorization)
      .out(jsonBody[CartLineConfiguration])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("A cart line's configuration, to re-open it in the configurator (edit / copy as alternative)")

  val updateCartLineConfiguration: PublicEndpoint[
    (OrderLineId, Option[SessionToken], UpdateCartLineRequest),
    Failure[StorefrontError],
    CartView,
    Any
  ] =
    endpoint.put
      .in(base / "cart" / "lines" / path[OrderLineId]("lineId") / "configuration")
      .in(authorization)
      .in(jsonBody[UpdateCartLineRequest])
      .out(jsonBody[CartView])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Re-configure and re-price a cart line in place (artworks it no longer uses are deleted)")

  val updateCartLineCopies: PublicEndpoint[
    (OrderLineId, Option[SessionToken], UpdateCopiesRequest),
    Failure[StorefrontError],
    CartView,
    Any
  ] =
    endpoint.patch
      .in(base / "cart" / "lines" / path[OrderLineId]("lineId"))
      .in(authorization)
      .in(jsonBody[UpdateCopiesRequest])
      .out(jsonBody[CartView])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Change the number of copies of a cart line")

  val removeCartLine: PublicEndpoint[(OrderLineId, Option[SessionToken]), Failure[StorefrontError], CartResponse, Any] =
    endpoint.delete
      .in(base / "cart" / "lines" / path[OrderLineId]("lineId"))
      .in(authorization)
      .out(jsonBody[CartResponse])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Remove a cart line (the cart is gone once its last line is removed)")

  val clearCart: PublicEndpoint[Option[SessionToken], Failure[StorefrontError], Unit, Any] =
    endpoint.delete
      .in(base / "cart" / "lines")
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Empty the cart")

  val applyCartPromo
      : PublicEndpoint[(Option[SessionToken], ApplyPromoRequest), Failure[StorefrontError], CartView, Any] =
    endpoint.put
      .in(base / "cart" / "promo")
      .in(authorization)
      .in(jsonBody[ApplyPromoRequest])
      .out(jsonBody[CartView])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Apply a promo code")

  val removeCartPromo: PublicEndpoint[Option[SessionToken], Failure[StorefrontError], CartResponse, Any] =
    endpoint.delete
      .in(base / "cart" / "promo")
      .in(authorization)
      .out(jsonBody[CartResponse])
      .errorOut(failures)
      .tag(Tags.Cart)
      .summary("Remove the applied promo code")

  // ── Checkout ───────────────────────────────────────────────────────────────

  val getCheckoutOptions: PublicEndpoint[
    (Option[SessionToken], CheckoutOptionsRequest),
    Failure[StorefrontError],
    CheckoutOptionsView,
    Any
  ] =
    endpoint.post
      .in(base / "checkout" / "options")
      .in(authorization)
      .in(jsonBody[CheckoutOptionsRequest])
      .out(jsonBody[CheckoutOptionsView])
      .errorOut(failures)
      .tag(Tags.Checkout)
      .summary("Delivery & payment options with prefill")

  val previewCheckout: PublicEndpoint[
    (Option[SessionToken], CheckoutPreviewRequest),
    Failure[StorefrontError],
    CheckoutPreview,
    Any
  ] =
    endpoint.post
      .in(base / "checkout" / "preview")
      .in(authorization)
      .in(jsonBody[CheckoutPreviewRequest])
      .out(jsonBody[CheckoutPreview])
      .errorOut(failures)
      .tag(Tags.Checkout)
      .summary("Totals preview for the selected delivery option")

  val submitCheckout
      : PublicEndpoint[(Option[SessionToken], SubmitCheckoutCmd), Failure[StorefrontError], CheckoutConfirmation, Any] =
    endpoint.post
      .in(base / "checkout")
      .in(authorization)
      .in(jsonBody[SubmitCheckoutCmd])
      .out(jsonBody[CheckoutConfirmation])
      .errorOut(failures)
      .tag(Tags.Checkout)
      .summary("Place the order")

  // ── My Account ─────────────────────────────────────────────────────────────

  val listMyOrders: PublicEndpoint[Option[SessionToken], Failure[StorefrontError], List[OrderView], Any] =
    endpoint.get
      .in(base / "me" / "orders")
      .in(authorization)
      .out(jsonBody[List[OrderView]])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Order history of the signed-in customer")

  val updateMyAddresses
      : PublicEndpoint[(Option[SessionToken], UpdateAddressesRequest), Failure[StorefrontError], CustomerView, Any] =
    endpoint.put
      .in(base / "me" / "addresses")
      .in(authorization)
      .in(jsonBody[UpdateAddressesRequest])
      .out(jsonBody[CustomerView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Update billing & shipping addresses")

  val getMyOrder: PublicEndpoint[(OrderId, Option[SessionToken]), Failure[StorefrontError], OrderView, Any] =
    endpoint.get
      .in(base / "me" / "orders" / path[OrderId]("orderId"))
      .in(authorization)
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("One of my orders")

  val getMyOrderPaymentInstructions
      : PublicEndpoint[(OrderId, Option[SessionToken]), Failure[StorefrontError], PaymentInstructions, Any] =
    endpoint.get
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "payment-instructions")
      .in(authorization)
      .out(jsonBody[PaymentInstructions])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Bank transfer / QR payment instructions")

  val listMyOrderArtworks
      : PublicEndpoint[(OrderId, Option[SessionToken]), Failure[StorefrontError], List[ArtworkSubmissionView], Any] =
    endpoint.get
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorization)
      .out(jsonBody[List[ArtworkSubmissionView]])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Artwork attached to my order")

  val uploadMyOrderLineArtwork: PublicEndpoint[
    (OrderId, Option[SessionToken], OrderLineArtworkRequest),
    Failure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorization)
      .in(jsonBody[OrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Claim staged uploads as an order line's artwork (or its new revision)")

  val updateMyOrderLineProductionNote: PublicEndpoint[
    (OrderId, OrderLineId, Option[SessionToken], ProductionNoteRequest),
    Failure[StorefrontError],
    OrderView,
    Any
  ] =
    endpoint.put
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "lines" / path[OrderLineId]("lineId") / "production-note")
      .in(authorization)
      .in(jsonBody[ProductionNoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Set or clear an order line's production instructions (until the order is accepted)")

  val reuploadMyOrderArtwork: PublicEndpoint[
    (OrderId, ArtworkId, Option[SessionToken], ArtworkUploadPayload),
    Failure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "me" / "orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorization)
      .in(jsonBody[ArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Me)
      .summary("Claim staged uploads as a new revision of an order artwork")

  // ── Guest Order Link ───────────────────────────────────────────────────────

  val getLinkedOrder
      : PublicEndpoint[(Option[SessionToken], Option[OrderAccessKey]), Failure[StorefrontError], OrderView, Any] =
    endpoint.get
      .in(base / "order-link")
      .in(authorization)
      .in(orderKey)
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("The guest order the link opens")

  val getLinkedOrderPaymentInstructions: PublicEndpoint[
    (Option[SessionToken], Option[OrderAccessKey]),
    Failure[StorefrontError],
    PaymentInstructions,
    Any
  ] =
    endpoint.get
      .in(base / "order-link" / "payment-instructions")
      .in(authorization)
      .in(orderKey)
      .out(jsonBody[PaymentInstructions])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Bank transfer / QR payment instructions of the linked order")

  val listLinkedOrderArtworks: PublicEndpoint[
    (Option[SessionToken], Option[OrderAccessKey]),
    Failure[StorefrontError],
    List[ArtworkSubmissionView],
    Any
  ] =
    endpoint.get
      .in(base / "order-link" / "artwork")
      .in(authorization)
      .in(orderKey)
      .out(jsonBody[List[ArtworkSubmissionView]])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Artwork attached to the linked order")

  val uploadLinkedOrderLineArtwork: PublicEndpoint[
    (Option[SessionToken], Option[OrderAccessKey], OrderLineArtworkRequest),
    Failure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "order-link" / "artwork")
      .in(authorization)
      .in(orderKey)
      .in(jsonBody[OrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Claim staged uploads as a linked order line's artwork (or its new revision)")

  val updateLinkedOrderLineProductionNote: PublicEndpoint[
    (OrderLineId, Option[SessionToken], Option[OrderAccessKey], ProductionNoteRequest),
    Failure[StorefrontError],
    OrderView,
    Any
  ] =
    endpoint.put
      .in(base / "order-link" / "lines" / path[OrderLineId]("lineId") / "production-note")
      .in(authorization)
      .in(orderKey)
      .in(jsonBody[ProductionNoteRequest])
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Set or clear a linked order line's production instructions (until the order is accepted)")

  val reuploadLinkedOrderArtwork: PublicEndpoint[
    (ArtworkId, Option[SessionToken], Option[OrderAccessKey], ArtworkUploadPayload),
    Failure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "order-link" / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorization)
      .in(orderKey)
      .in(jsonBody[ArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Claim staged uploads as a new revision of a linked order's artwork")

  val claimLinkedOrder
      : PublicEndpoint[(Option[SessionToken], Option[OrderAccessKey]), Failure[StorefrontError], OrderView, Any] =
    endpoint.post
      .in(base / "order-link" / "claim")
      .in(authorization)
      .in(orderKey)
      .out(jsonBody[OrderView])
      .errorOut(failures)
      .tag(Tags.Link)
      .summary("Link the guest order to the signed-in customer's account and revoke its private link")

  // ── Staged Uploads & Artwork ───────────────────────────────────────────────

  val beginUpload
      : PublicEndpoint[(Option[SessionToken], BeginUploadRequest), Failure[StorefrontError], UploadInstruction, Any] =
    endpoint.post
      .in(base / "uploads")
      .in(authorization)
      .in(jsonBody[BeginUploadRequest])
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[UploadInstruction])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Announce a file (exact size, checked against the caller's limit) and get where to send its bytes")

  /** Shared upload-part endpoint without the binary body: the server adds `contentLength` + streamed `octets`, while
    * the HTTP client adds `byteArrayBody` so parts go out with an exact `Content-Length`.
    */
  val receiveUploadBase
      : PublicEndpoint[(UploadId, PartNumber, Option[SessionToken]), Failure[StorefrontError], UploadReceipt, Any] =
    endpoint.put
      .in(base / "uploads" / path[UploadId]("uploadId") / "parts" / path[PartNumber]("part"))
      .in(authorization)
      .out(jsonBody[UploadReceipt])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary(
        "Send one part (raw application/octet-stream bytes) of a staged upload; the last part completes and verifies it"
      )

  val uploadDraftArtwork: PublicEndpoint[
    (Option[SessionToken], DraftArtworkRequest),
    Failure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    endpoint.post
      .in(base / "artwork" / "drafts")
      .in(authorization)
      .in(jsonBody[DraftArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as a draft artwork, with automated preflight")

  val deleteDraftArtwork: PublicEndpoint[(ArtworkId, Option[SessionToken]), Failure[StorefrontError], Unit, Any] =
    endpoint.delete
      .in(base / "artwork" / "drafts" / path[ArtworkId]("artworkId"))
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Artwork)
      .summary("Discard one of the session's draft artworks")

  // ── Design Studio ──────────────────────────────────────────────────────────

  val listMyDesigns: PublicEndpoint[Option[SessionToken], Failure[StorefrontError], List[DesignSummary], Any] =
    endpoint.get
      .in(base / "designs")
      .in(authorization)
      .out(jsonBody[List[DesignSummary]])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("List the session shopper's saved designs")

  val createDesign
      : PublicEndpoint[(Option[SessionToken], CreateDesignRequest), Failure[StorefrontError], DesignProject, Any] =
    endpoint.post
      .in(base / "designs")
      .in(authorization)
      .in(jsonBody[CreateDesignRequest])
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Create a new Design Studio project")

  val checkDesignAssets: PublicEndpoint[
    (Option[SessionToken], CheckDesignAssetsRequest),
    Failure[StorefrontError],
    CheckDesignAssetsResponse,
    Any
  ] =
    endpoint.post
      .in(base / "designs" / "assets" / "check")
      .in(authorization)
      .in(jsonBody[CheckDesignAssetsRequest])
      .out(jsonBody[CheckDesignAssetsResponse])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Check which SHA-256 photo digests are already uploaded for this shopper")

  val registerDesignAsset: PublicEndpoint[
    (Option[SessionToken], RegisterDesignAssetRequest),
    Failure[StorefrontError],
    DesignAssetRecord,
    Any
  ] =
    endpoint.post
      .in(base / "designs" / "assets")
      .in(authorization)
      .in(jsonBody[RegisterDesignAssetRequest])
      .out(jsonBody[DesignAssetRecord])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Claim a staged DesignAsset upload into private content-addressed storage")

  /** Shared asset-download endpoint without the binary body: the server adds streamed `octets`, while the HTTP client
    * adds `byteArrayBody`.
    */
  val openDesignAssetBase
      : PublicEndpoint[(AssetId, Option[SessionToken]), Failure[StorefrontError], List[Header], Any] =
    endpoint.get
      .in(base / "designs" / "assets" / path[AssetId]("assetId"))
      .in(authorization)
      .out(headers)
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Download an owned Design Studio photo original (authenticated)")

  val getDesign: PublicEndpoint[(DesignId, Option[SessionToken]), Failure[StorefrontError], DesignProject, Any] =
    endpoint.get
      .in(base / "designs" / path[DesignId]("designId"))
      .in(authorization)
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Get one owned design project")

  val saveDesign: PublicEndpoint[
    (DesignId, Option[SessionToken], SaveDesignRequest),
    Failure[StorefrontError],
    DesignProject,
    Any
  ] =
    endpoint.put
      .in(base / "designs" / path[DesignId]("designId"))
      .in(authorization)
      .in(jsonBody[SaveDesignRequest])
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Save a design project with optimistic concurrency (409 on revision conflict)")

  val renameDesign: PublicEndpoint[
    (DesignId, Option[SessionToken], RenameDesignRequest),
    Failure[StorefrontError],
    DesignProject,
    Any
  ] =
    endpoint.patch
      .in(base / "designs" / path[DesignId]("designId") / "name")
      .in(authorization)
      .in(jsonBody[RenameDesignRequest])
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Rename an owned design project")

  val duplicateDesign: PublicEndpoint[
    (DesignId, Option[SessionToken], DuplicateDesignRequest),
    Failure[StorefrontError],
    DesignProject,
    Any
  ] =
    endpoint.post
      .in(base / "designs" / path[DesignId]("designId") / "duplicate")
      .in(authorization)
      .in(jsonBody[DuplicateDesignRequest])
      .out(jsonBody[DesignProject])
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Duplicate an owned design project into a fresh draft")

  val deleteDesign: PublicEndpoint[(DesignId, Option[SessionToken]), Failure[StorefrontError], Unit, Any] =
    endpoint.delete
      .in(base / "designs" / path[DesignId]("designId"))
      .in(authorization)
      .out(statusCode(StatusCode.NoContent))
      .errorOut(failures)
      .tag(Tags.Designs)
      .summary("Delete (or archive if submitted) an owned design project")
