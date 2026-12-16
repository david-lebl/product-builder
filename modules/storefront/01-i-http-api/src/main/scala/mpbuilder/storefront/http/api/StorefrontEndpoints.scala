package mpbuilder.storefront
package http.api

import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiTapir.*
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId}
import mpbuilder.catalog.*
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.http.api.StorefrontApi.Tags
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.storefront.http.api.StorefrontApiSchemas.given
import sttp.model.StatusCode
import sttp.tapir.*

/** Shared Tapir endpoint definitions for the customer-facing Storefront BFF (`/api/v1/storefront`).
  *
  * Reused by the JVM server routes (`02-i-http`), the HTTP clients (`ui/http-client`, JVM + Scala.js),
  * and OpenAPI documentation generation.
  */
object StorefrontEndpoints:

  private val base: PublicEndpoint[Unit, ApiFailure[StorefrontError], Unit, Any] =
    api.in("storefront").errorOut(apiErrorOut[StorefrontError])

  private val orderKeyHeader: EndpointInput[Option[String]] =
    header[Option[String]](StorefrontApi.OrderKeyHeader)

  // ── Path segment codecs ────────────────────────────────────────────────────
  given Codec.PlainCodec[OrderId]     = opaqueCodec(OrderId(_), _.value)
  given Codec.PlainCodec[OrderLineId] = opaqueCodec(OrderLineId(_), _.value)
  given Codec.PlainCodec[ArtworkId]   = opaqueCodec(ArtworkId(_), _.value)
  given Codec.PlainCodec[DesignId]    = opaqueCodec(DesignId(_), _.value)
  given Codec.PlainCodec[AssetId]     = opaqueCodec(AssetId(_), _.value)
  given Codec.PlainCodec[UploadId]    = opaqueCodec(UploadId(_), _.value)
  given Codec.PlainCodec[PartNumber]  = opaqueCodec(PartNumber.parse, _.value.toString)
  given Codec.PlainCodec[Currency]    = enumCodec(Currency.values)

  // ── Catalog & Product Builder ──────────────────────────────────────────────

  val getCatalog: PublicEndpoint[Unit, ApiFailure[StorefrontError], ProductCatalog, Any] =
    base.get
      .in("catalog")
      .out(jsonBody[ProductCatalog])
      .tag(Tags.Catalog)
      .summary("Active product catalog")

  val listShowcaseListings: PublicEndpoint[Unit, ApiFailure[StorefrontError], List[ShowcaseListing], Any] =
    base.get
      .in("showcases")
      .out(jsonBody[List[ShowcaseListing]])
      .tag(Tags.Catalog)
      .summary("Showcase listings (sorted)")

  val getExchangeRate: PublicEndpoint[(Currency, Currency), ApiFailure[StorefrontError], ExchangeRateQuote, Any] =
    base.get
      .in("currency" / "rate" / path[Currency]("from") / path[Currency]("to"))
      .out(jsonBody[ExchangeRateQuote])
      .tag(Tags.Catalog)
      .summary("Exchange rate between two currencies")

  val compatibleFinishes: PublicEndpoint[CompatibleFinishesRequest, ApiFailure[StorefrontError], List[Finish], Any] =
    base.post
      .in("builder" / "compatible-finishes")
      .in(jsonBody[CompatibleFinishesRequest])
      .out(jsonBody[List[Finish]])
      .tag(Tags.Catalog)
      .summary("Finishes compatible with the selected component material/method")

  val finishParameterLimits
      : PublicEndpoint[FinishLimitsRequest, ApiFailure[StorefrontError], Map[FinishType, BigDecimal], Any] =
    base.post
      .in("builder" / "finish-limits")
      .in(jsonBody[FinishLimitsRequest])
      .out(jsonBody[Map[FinishType, BigDecimal]])
      .tag(Tags.Catalog)
      .summary("Rule-derived maxima for finish parameters")

  val configureAndQuote: PublicEndpoint[
    (Option[String], ConfigureAndQuoteRequest),
    ApiFailure[StorefrontError],
    ProductBuilderQuoteResult,
    Any
  ] =
    base.post
      .in("builder" / "quote")
      .in(authorizationHeader)
      .in(jsonBody[ConfigureAndQuoteRequest])
      .out(jsonBody[ProductBuilderQuoteResult])
      .tag(Tags.Catalog)
      .summary("Configure a product and price it (B2B dual pricing when signed in)")

  val pricePreset: PublicEndpoint[
    (Option[String], PricePresetRequest),
    ApiFailure[StorefrontError],
    ProductBuilderQuoteResult,
    Any
  ] =
    base.post
      .in("builder" / "preset-quote")
      .in(authorizationHeader)
      .in(jsonBody[PricePresetRequest])
      .out(jsonBody[ProductBuilderQuoteResult])
      .tag(Tags.Catalog)
      .summary("Price a category preset")

  val quotePriceMatrix
      : PublicEndpoint[(Option[String], PriceMatrixRequest), ApiFailure[StorefrontError], PriceMatrix, Any] =
    base.post
      .in("builder" / "price-matrix")
      .in(authorizationHeader)
      .in(jsonBody[PriceMatrixRequest])
      .out(jsonBody[PriceMatrix])
      .tag(Tags.Catalog)
      .summary("Quantity × speed price tier matrix for a configuration")

  // ── Session & Authentication ───────────────────────────────────────────────

  val startSession: PublicEndpoint[Unit, ApiFailure[StorefrontError], ShopperSession, Any] =
    base.post
      .in("session")
      .out(jsonBody[ShopperSession])
      .tag(Tags.Auth)
      .summary("Start a guest session (send its token as `Authorization: Bearer` on every shopper call)")

  val currentSession: PublicEndpoint[Option[String], ApiFailure[StorefrontError], ShopperSession, Any] =
    base.get
      .in("session")
      .in(authorizationHeader)
      .out(jsonBody[ShopperSession])
      .tag(Tags.Auth)
      .summary("The caller's session and, when signed in, customer account (401 once expired)")

  val loginWithPassword
      : PublicEndpoint[(Option[String], PasswordLoginRequest), ApiFailure[StorefrontError], SignedIn, Any] =
    base.post
      .in("auth" / "login")
      .in(authorizationHeader)
      .in(jsonBody[PasswordLoginRequest])
      .out(jsonBody[SignedIn])
      .tag(Tags.Auth)
      .summary("Password sign-in; replaces the caller's session (guest drafts and cart move to the customer)")

  val requestCustomerOtp: PublicEndpoint[OtpRequest, ApiFailure[StorefrontError], OtpChallengeView, Any] =
    base.post
      .in("auth" / "otp" / "request")
      .in(jsonBody[OtpRequest])
      .out(jsonBody[OtpChallengeView])
      .tag(Tags.Auth)
      .summary("Request a passwordless one-time code (e-mail, IČO or DIČ)")

  val verifyOtp: PublicEndpoint[(Option[String], OtpVerifyRequest), ApiFailure[StorefrontError], SignedIn, Any] =
    base.post
      .in("auth" / "otp" / "verify")
      .in(authorizationHeader)
      .in(jsonBody[OtpVerifyRequest])
      .out(jsonBody[SignedIn])
      .tag(Tags.Auth)
      .summary("Verify a one-time code; replaces the caller's session like password sign-in")

  val logout: PublicEndpoint[Option[String], ApiFailure[StorefrontError], ShopperSession, Any] =
    base.post
      .in("auth" / "logout")
      .in(authorizationHeader)
      .out(jsonBody[ShopperSession])
      .tag(Tags.Auth)
      .summary("Revoke the session; returns a fresh guest session")

  // ── Company Registry (ARES autofill) ───────────────────────────────────────

  val lookupCompany: PublicEndpoint[(String, Option[String]), ApiFailure[StorefrontError], RegisteredCompany, Any] =
    base.get
      .in("company-registry" / path[String]("query"))
      .in(authorizationHeader)
      .out(jsonBody[RegisteredCompany])
      .tag(Tags.Registry)
      .summary("Look a company up in ARES by IČO or legal-entity DIČ, to pre-fill company details")

  // ── Cart ───────────────────────────────────────────────────────────────────

  val getCart: PublicEndpoint[Option[String], ApiFailure[StorefrontError], CartResponse, Any] =
    base.get
      .in("cart")
      .in(authorizationHeader)
      .out(jsonBody[CartResponse])
      .tag(Tags.Cart)
      .summary("The session's cart (absent until something is added)")

  val addCartLine: PublicEndpoint[(Option[String], AddToCartRequest), ApiFailure[StorefrontError], CartView, Any] =
    base.post
      .in("cart" / "lines")
      .in(authorizationHeader)
      .in(jsonBody[AddToCartRequest])
      .out(jsonBody[CartView])
      .tag(Tags.Cart)
      .summary("Add a configured product to the cart")

  val getCartLineConfiguration
      : PublicEndpoint[(OrderLineId, Option[String]), ApiFailure[StorefrontError], CartLineConfiguration, Any] =
    base.get
      .in("cart" / "lines" / path[OrderLineId]("lineId") / "configuration")
      .in(authorizationHeader)
      .out(jsonBody[CartLineConfiguration])
      .tag(Tags.Cart)
      .summary("A cart line's configuration, to re-open it in the configurator (edit / copy as alternative)")

  val updateCartLineConfiguration: PublicEndpoint[
    (OrderLineId, Option[String], UpdateCartLineRequest),
    ApiFailure[StorefrontError],
    CartView,
    Any
  ] =
    base.put
      .in("cart" / "lines" / path[OrderLineId]("lineId") / "configuration")
      .in(authorizationHeader)
      .in(jsonBody[UpdateCartLineRequest])
      .out(jsonBody[CartView])
      .tag(Tags.Cart)
      .summary("Re-configure and re-price a cart line in place (artworks it no longer uses are deleted)")

  val updateCartLineCopies: PublicEndpoint[
    (OrderLineId, Option[String], UpdateCopiesRequest),
    ApiFailure[StorefrontError],
    CartView,
    Any
  ] =
    base.patch
      .in("cart" / "lines" / path[OrderLineId]("lineId"))
      .in(authorizationHeader)
      .in(jsonBody[UpdateCopiesRequest])
      .out(jsonBody[CartView])
      .tag(Tags.Cart)
      .summary("Change the number of copies of a cart line")

  val removeCartLine: PublicEndpoint[(OrderLineId, Option[String]), ApiFailure[StorefrontError], CartResponse, Any] =
    base.delete
      .in("cart" / "lines" / path[OrderLineId]("lineId"))
      .in(authorizationHeader)
      .out(jsonBody[CartResponse])
      .tag(Tags.Cart)
      .summary("Remove a cart line (the cart is gone once its last line is removed)")

  val clearCart: PublicEndpoint[Option[String], ApiFailure[StorefrontError], Unit, Any] =
    base.delete
      .in("cart" / "lines")
      .in(authorizationHeader)
      .out(statusCode(StatusCode.NoContent))
      .tag(Tags.Cart)
      .summary("Empty the cart")

  val applyCartPromo: PublicEndpoint[(Option[String], ApplyPromoRequest), ApiFailure[StorefrontError], CartView, Any] =
    base.put
      .in("cart" / "promo")
      .in(authorizationHeader)
      .in(jsonBody[ApplyPromoRequest])
      .out(jsonBody[CartView])
      .tag(Tags.Cart)
      .summary("Apply a promo code")

  val removeCartPromo: PublicEndpoint[Option[String], ApiFailure[StorefrontError], CartResponse, Any] =
    base.delete
      .in("cart" / "promo")
      .in(authorizationHeader)
      .out(jsonBody[CartResponse])
      .tag(Tags.Cart)
      .summary("Remove the applied promo code")

  // ── Checkout ───────────────────────────────────────────────────────────────

  val getCheckoutOptions: PublicEndpoint[
    (Option[String], CheckoutOptionsRequest),
    ApiFailure[StorefrontError],
    CheckoutOptionsView,
    Any
  ] =
    base.post
      .in("checkout" / "options")
      .in(authorizationHeader)
      .in(jsonBody[CheckoutOptionsRequest])
      .out(jsonBody[CheckoutOptionsView])
      .tag(Tags.Checkout)
      .summary("Delivery & payment options with prefill")

  val previewCheckout
      : PublicEndpoint[(Option[String], CheckoutPreviewRequest), ApiFailure[StorefrontError], CheckoutPreview, Any] =
    base.post
      .in("checkout" / "preview")
      .in(authorizationHeader)
      .in(jsonBody[CheckoutPreviewRequest])
      .out(jsonBody[CheckoutPreview])
      .tag(Tags.Checkout)
      .summary("Totals preview for the selected delivery option")

  val submitCheckout
      : PublicEndpoint[(Option[String], SubmitCheckoutCmd), ApiFailure[StorefrontError], CheckoutConfirmation, Any] =
    base.post
      .in("checkout")
      .in(authorizationHeader)
      .in(jsonBody[SubmitCheckoutCmd])
      .out(jsonBody[CheckoutConfirmation])
      .tag(Tags.Checkout)
      .summary("Place the order")

  // ── My Account ─────────────────────────────────────────────────────────────

  val listMyOrders: PublicEndpoint[Option[String], ApiFailure[StorefrontError], List[OrderView], Any] =
    base.get
      .in("me" / "orders")
      .in(authorizationHeader)
      .out(jsonBody[List[OrderView]])
      .tag(Tags.Me)
      .summary("Order history of the signed-in customer")

  val updateMyAddresses
      : PublicEndpoint[(Option[String], UpdateAddressesRequest), ApiFailure[StorefrontError], CustomerView, Any] =
    base.put
      .in("me" / "addresses")
      .in(authorizationHeader)
      .in(jsonBody[UpdateAddressesRequest])
      .out(jsonBody[CustomerView])
      .tag(Tags.Me)
      .summary("Update billing & shipping addresses")

  val getMyOrder: PublicEndpoint[(OrderId, Option[String]), ApiFailure[StorefrontError], OrderView, Any] =
    base.get
      .in("me" / "orders" / path[OrderId]("orderId"))
      .in(authorizationHeader)
      .out(jsonBody[OrderView])
      .tag(Tags.Me)
      .summary("One of my orders")

  val getMyOrderPaymentInstructions
      : PublicEndpoint[(OrderId, Option[String]), ApiFailure[StorefrontError], PaymentInstructions, Any] =
    base.get
      .in("me" / "orders" / path[OrderId]("orderId") / "payment-instructions")
      .in(authorizationHeader)
      .out(jsonBody[PaymentInstructions])
      .tag(Tags.Me)
      .summary("Bank transfer / QR payment instructions")

  val listMyOrderArtworks
      : PublicEndpoint[(OrderId, Option[String]), ApiFailure[StorefrontError], List[ArtworkSubmissionView], Any] =
    base.get
      .in("me" / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorizationHeader)
      .out(jsonBody[List[ArtworkSubmissionView]])
      .tag(Tags.Me)
      .summary("Artwork attached to my order")

  val uploadMyOrderLineArtwork: PublicEndpoint[
    (OrderId, Option[String], OrderLineArtworkRequest),
    ApiFailure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("me" / "orders" / path[OrderId]("orderId") / "artwork")
      .in(authorizationHeader)
      .in(jsonBody[OrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Me)
      .summary("Claim staged uploads as an order line's artwork (or its new revision)")

  val updateMyOrderLineProductionNote: PublicEndpoint[
    (OrderId, OrderLineId, Option[String], ProductionNoteRequest),
    ApiFailure[StorefrontError],
    OrderView,
    Any
  ] =
    base.put
      .in("me" / "orders" / path[OrderId]("orderId") / "lines" / path[OrderLineId]("lineId") / "production-note")
      .in(authorizationHeader)
      .in(jsonBody[ProductionNoteRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Me)
      .summary("Set or clear an order line's production instructions (until the order is accepted)")

  val reuploadMyOrderArtwork: PublicEndpoint[
    (OrderId, ArtworkId, Option[String], ArtworkUploadPayload),
    ApiFailure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("me" / "orders" / path[OrderId]("orderId") / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorizationHeader)
      .in(jsonBody[ArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Me)
      .summary("Claim staged uploads as a new revision of an order artwork")

  // ── Guest Order Link ───────────────────────────────────────────────────────

  val getLinkedOrder: PublicEndpoint[(Option[String], Option[String]), ApiFailure[StorefrontError], OrderView, Any] =
    base.get
      .in("order-link")
      .in(authorizationHeader)
      .in(orderKeyHeader)
      .out(jsonBody[OrderView])
      .tag(Tags.Link)
      .summary("The guest order the link opens")

  val getLinkedOrderPaymentInstructions
      : PublicEndpoint[(Option[String], Option[String]), ApiFailure[StorefrontError], PaymentInstructions, Any] =
    base.get
      .in("order-link" / "payment-instructions")
      .in(authorizationHeader)
      .in(orderKeyHeader)
      .out(jsonBody[PaymentInstructions])
      .tag(Tags.Link)
      .summary("Bank transfer / QR payment instructions of the linked order")

  val listLinkedOrderArtworks: PublicEndpoint[(Option[String], Option[String]), ApiFailure[StorefrontError], List[
    ArtworkSubmissionView
  ], Any] =
    base.get
      .in("order-link" / "artwork")
      .in(authorizationHeader)
      .in(orderKeyHeader)
      .out(jsonBody[List[ArtworkSubmissionView]])
      .tag(Tags.Link)
      .summary("Artwork attached to the linked order")

  val uploadLinkedOrderLineArtwork: PublicEndpoint[
    (Option[String], Option[String], OrderLineArtworkRequest),
    ApiFailure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("order-link" / "artwork")
      .in(authorizationHeader)
      .in(orderKeyHeader)
      .in(jsonBody[OrderLineArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Link)
      .summary("Claim staged uploads as a linked order line's artwork (or its new revision)")

  val updateLinkedOrderLineProductionNote: PublicEndpoint[
    (OrderLineId, Option[String], Option[String], ProductionNoteRequest),
    ApiFailure[StorefrontError],
    OrderView,
    Any
  ] =
    base.put
      .in("order-link" / "lines" / path[OrderLineId]("lineId") / "production-note")
      .in(authorizationHeader)
      .in(orderKeyHeader)
      .in(jsonBody[ProductionNoteRequest])
      .out(jsonBody[OrderView])
      .tag(Tags.Link)
      .summary("Set or clear a linked order line's production instructions (until the order is accepted)")

  val reuploadLinkedOrderArtwork: PublicEndpoint[
    (ArtworkId, Option[String], Option[String], ArtworkUploadPayload),
    ApiFailure[StorefrontError],
    ArtworkSubmissionView,
    Any
  ] =
    base.post
      .in("order-link" / "artwork" / path[ArtworkId]("artworkId") / "revisions")
      .in(authorizationHeader)
      .in(orderKeyHeader)
      .in(jsonBody[ArtworkUploadPayload])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Link)
      .summary("Claim staged uploads as a new revision of a linked order's artwork")

  val claimLinkedOrder: PublicEndpoint[(Option[String], Option[String]), ApiFailure[StorefrontError], OrderView, Any] =
    base.post
      .in("order-link" / "claim")
      .in(authorizationHeader)
      .in(orderKeyHeader)
      .out(jsonBody[OrderView])
      .tag(Tags.Link)
      .summary("Link the guest order to the signed-in customer's account and revoke its private link")

  // ── Staged Uploads ─────────────────────────────────────────────────────────

  val beginUpload
      : PublicEndpoint[(Option[String], BeginUploadRequest), ApiFailure[StorefrontError], UploadInstruction, Any] =
    base.post
      .in("uploads")
      .in(authorizationHeader)
      .in(jsonBody[BeginUploadRequest])
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[UploadInstruction])
      .tag(Tags.Artwork)
      .summary("Announce a file (exact size, checked against the caller's limit) and get where to send its bytes")

  val receiveUpload: PublicEndpoint[
    (UploadId, PartNumber, Option[String], Array[Byte]),
    ApiFailure[StorefrontError],
    UploadReceipt,
    Any
  ] =
    base.put
      .in("uploads" / path[UploadId]("uploadId") / "parts" / path[PartNumber]("part"))
      .in(authorizationHeader)
      .in(byteArrayBody)
      .out(jsonBody[UploadReceipt])
      .tag(Tags.Artwork)
      .summary(
        "Send one part (raw application/octet-stream bytes) of a staged upload; the last part completes and verifies it"
      )

  // ── Draft Artwork ──────────────────────────────────────────────────────────

  val uploadDraftArtwork
      : PublicEndpoint[(Option[String], DraftArtworkRequest), ApiFailure[StorefrontError], ArtworkSubmissionView, Any] =
    base.post
      .in("artwork" / "drafts")
      .in(authorizationHeader)
      .in(jsonBody[DraftArtworkRequest])
      .out(jsonBody[ArtworkSubmissionView])
      .tag(Tags.Artwork)
      .summary("Claim staged uploads as a draft artwork, with automated preflight")

  val deleteDraftArtwork: PublicEndpoint[(ArtworkId, Option[String]), ApiFailure[StorefrontError], Unit, Any] =
    base.delete
      .in("artwork" / "drafts" / path[ArtworkId]("artworkId"))
      .in(authorizationHeader)
      .out(statusCode(StatusCode.NoContent))
      .tag(Tags.Artwork)
      .summary("Discard one of the session's draft artworks")

  // ── Design Studio ──────────────────────────────────────────────────────────

  val listMyDesigns: PublicEndpoint[Option[String], ApiFailure[StorefrontError], List[DesignSummary], Any] =
    base.get
      .in("designs")
      .in(authorizationHeader)
      .out(jsonBody[List[DesignSummary]])
      .tag(Tags.Designs)
      .summary("List the session shopper's saved designs")

  val createDesign
      : PublicEndpoint[(Option[String], CreateDesignRequest), ApiFailure[StorefrontError], DesignProject, Any] =
    base.post
      .in("designs")
      .in(authorizationHeader)
      .in(jsonBody[CreateDesignRequest])
      .out(jsonBody[DesignProject])
      .tag(Tags.Designs)
      .summary("Create a new Design Studio project")

  val checkDesignAssets: PublicEndpoint[
    (Option[String], CheckDesignAssetsRequest),
    ApiFailure[StorefrontError],
    CheckDesignAssetsResponse,
    Any
  ] =
    base.post
      .in("designs" / "assets" / "check")
      .in(authorizationHeader)
      .in(jsonBody[CheckDesignAssetsRequest])
      .out(jsonBody[CheckDesignAssetsResponse])
      .tag(Tags.Designs)
      .summary("Check which SHA-256 photo digests are already uploaded for this shopper")

  val registerDesignAsset: PublicEndpoint[
    (Option[String], RegisterDesignAssetRequest),
    ApiFailure[StorefrontError],
    DesignAssetRecord,
    Any
  ] =
    base.post
      .in("designs" / "assets")
      .in(authorizationHeader)
      .in(jsonBody[RegisterDesignAssetRequest])
      .out(jsonBody[DesignAssetRecord])
      .tag(Tags.Designs)
      .summary("Claim a staged DesignAsset upload into private content-addressed storage")

  val downloadDesignAsset: PublicEndpoint[
    (AssetId, Option[String]),
    ApiFailure[StorefrontError],
    (Array[Byte], Option[String], Option[String], Option[String], Option[String], Option[String]),
    Any
  ] =
    base.get
      .in("designs" / "assets" / path[AssetId]("assetId"))
      .in(authorizationHeader)
      .out(byteArrayBody)
      .out(header[Option[String]]("Content-Type"))
      .out(header[Option[String]]("Content-Disposition"))
      .out(header[Option[String]]("X-Content-Type-Options"))
      .out(header[Option[String]]("Content-Security-Policy"))
      .out(header[Option[String]]("Cache-Control"))
      .tag(Tags.Designs)
      .summary("Download an owned Design Studio photo asset")

  val getDesign: PublicEndpoint[(DesignId, Option[String]), ApiFailure[StorefrontError], DesignProject, Any] =
    base.get
      .in("designs" / path[DesignId]("designId"))
      .in(authorizationHeader)
      .out(jsonBody[DesignProject])
      .tag(Tags.Designs)
      .summary("Get one owned design project")

  val saveDesign
      : PublicEndpoint[(DesignId, Option[String], SaveDesignRequest), ApiFailure[StorefrontError], DesignProject, Any] =
    base.put
      .in("designs" / path[DesignId]("designId"))
      .in(authorizationHeader)
      .in(jsonBody[SaveDesignRequest])
      .out(jsonBody[DesignProject])
      .tag(Tags.Designs)
      .summary("Save a design project with optimistic concurrency (409 on revision conflict)")

  val renameDesign: PublicEndpoint[
    (DesignId, Option[String], RenameDesignRequest),
    ApiFailure[StorefrontError],
    DesignProject,
    Any
  ] =
    base.patch
      .in("designs" / path[DesignId]("designId") / "name")
      .in(authorizationHeader)
      .in(jsonBody[RenameDesignRequest])
      .out(jsonBody[DesignProject])
      .tag(Tags.Designs)
      .summary("Rename an owned design project")

  val duplicateDesign: PublicEndpoint[
    (DesignId, Option[String], DuplicateDesignRequest),
    ApiFailure[StorefrontError],
    DesignProject,
    Any
  ] =
    base.post
      .in("designs" / path[DesignId]("designId") / "duplicate")
      .in(authorizationHeader)
      .in(jsonBody[DuplicateDesignRequest])
      .out(jsonBody[DesignProject])
      .tag(Tags.Designs)
      .summary("Duplicate an owned design project into a fresh draft")

  val deleteDesign: PublicEndpoint[(DesignId, Option[String]), ApiFailure[StorefrontError], Unit, Any] =
    base.delete
      .in("designs" / path[DesignId]("designId"))
      .in(authorizationHeader)
      .out(statusCode(StatusCode.NoContent))
      .tag(Tags.Designs)
      .summary("Delete (or archive if submitted) an owned design project")

  /** Every Storefront endpoint (used for OpenAPI generation). */
  val all: List[AnyEndpoint] = List(
    getCatalog,
    listShowcaseListings,
    getExchangeRate,
    compatibleFinishes,
    finishParameterLimits,
    configureAndQuote,
    pricePreset,
    quotePriceMatrix,
    startSession,
    currentSession,
    loginWithPassword,
    requestCustomerOtp,
    verifyOtp,
    logout,
    lookupCompany,
    getCart,
    addCartLine,
    getCartLineConfiguration,
    updateCartLineConfiguration,
    updateCartLineCopies,
    removeCartLine,
    clearCart,
    applyCartPromo,
    removeCartPromo,
    getCheckoutOptions,
    previewCheckout,
    submitCheckout,
    listMyOrders,
    updateMyAddresses,
    getMyOrder,
    getMyOrderPaymentInstructions,
    listMyOrderArtworks,
    uploadMyOrderLineArtwork,
    updateMyOrderLineProductionNote,
    reuploadMyOrderArtwork,
    getLinkedOrder,
    getLinkedOrderPaymentInstructions,
    listLinkedOrderArtworks,
    uploadLinkedOrderLineArtwork,
    updateLinkedOrderLineProductionNote,
    reuploadLinkedOrderArtwork,
    claimLinkedOrder,
    beginUpload,
    receiveUpload,
    uploadDraftArtwork,
    deleteDraftArtwork,
    listMyDesigns,
    createDesign,
    checkDesignAssets,
    registerDesignAsset,
    downloadDesignAsset,
    getDesign,
    saveDesign,
    renameDesign,
    duplicateDesign,
    deleteDesign
  )
