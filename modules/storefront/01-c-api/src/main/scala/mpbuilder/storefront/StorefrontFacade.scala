package mpbuilder.storefront

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.manufacturing.ManufacturingService
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** Storefront BFF / Application Orchestration Facade for the Product Builder frontend.
  *
  * Coordinates ONLY the public inbound ports of the bounded contexts:
  *   - `CatalogService`
  *   - `PricingService`
  *   - `CustomerService`
  *   - `IdentityService`
  *   - `ArtworkService`
  *   - `CartService`, `CheckoutOptionsService`, `OrderService`
  *   - `ManufacturingService` (speed availability policy only)
  */
trait StorefrontFacade:

  // ── Catalog & Product Builder ──────────────────────────────────────────────

  def getCatalog: IO[ProductCatalog]
  def listShowcaseListings: IO[List[ShowcaseListing]]
  def getExchangeRate(from: Currency, to: Currency): EitherT[IO, StorefrontError, ExchangeRateQuote]

  def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId] = Set.empty
  ): EitherT[IO, StorefrontError, List[Finish]]

  def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): EitherT[IO, StorefrontError, Map[FinishType, BigDecimal]]

  def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None,
      lang: Language = Language.En
  ): EitherT[IO, StorefrontError, ProductBuilderQuoteResult]

  def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      specsOverride: Option[ProductSpecs] = None,
      sessionToken: Option[SessionToken] = None,
      lang: Language = Language.En
  ): EitherT[IO, StorefrontError, ProductBuilderQuoteResult]

  def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None
  ): EitherT[IO, StorefrontError, PriceMatrix]

  // ── Authentication & Session ───────────────────────────────────────────────

  /** Starts a guest session. Every storefront client holds exactly one session; signing in upgrades it. */
  def startSession: IO[ShopperSession]

  /** The caller's session and account. Fails when the session expired or was revoked (the client starts a new one). */
  def currentSession(sessionToken: SessionToken): EitherT[IO, StorefrontError, ShopperSession]

  /** Signs the session in: issues a customer session, moves the guest's cart and drafts to the customer and
    * revokes the previous session (so a token captured before sign-in stops working).
    */
  def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): EitherT[IO, StorefrontError, SignedIn]

  def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): EitherT[IO, StorefrontError, OtpChallengeView]

  /** OTP variant of [[loginWithPassword]]. */
  def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): EitherT[IO, StorefrontError, SignedIn]

  /** Ends the session and returns a fresh guest session. */
  def logout(sessionToken: SessionToken): IO[ShopperSession]

  // ── Company Registry (ARES) ────────────────────────────────────────────────

  /** Looks a company up in the public business registry by IČO or legal-entity DIČ, to pre-fill company details.
    * Needs a valid storefront session (guest or customer) so the registry proxy is not an open relay.
    */
  def lookupCompany(sessionToken: SessionToken, query: String): EitherT[IO, StorefrontError, RegisteredCompany]

  // ── Shopping Cart (one per shopper, created by the first add) ──────────────

  /** The session shopper's cart; `None` while they have none (a cart exists only while it has lines). */
  def getCart(sessionToken: SessionToken): EitherT[IO, StorefrontError, Option[CartView]]

  /** `artworkIds` must be drafts of the session's shopper, uploaded for the component they are attached to. An
    * artwork that already backs another line of the cart (a line copied as an alternative) is copied for the new line.
    */
  def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      copies: Quantity = Quantity.one,
      artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
      productionNote: Option[String] = None
  ): EitherT[IO, StorefrontError, CartView]

  /** The configuration of a cart line, to re-open it in the configurator ("Edit" / "Copy as alternative"). */
  def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): EitherT[IO, StorefrontError, CartLineConfiguration]

  /** Re-configures and re-prices a cart line in place (same line id, position and copies). Artworks follow the rules
    * of [[addConfiguredProductToCart]]; the line's previous artworks it no longer uses are deleted.
    */
  def updateCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
      productionNote: Option[String] = None
  ): EitherT[IO, StorefrontError, CartView]

  def updateCartLineCopies(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      copies: Quantity
  ): EitherT[IO, StorefrontError, CartView]

  /** `None` when the removed line was the last one. */
  def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): EitherT[IO, StorefrontError, Option[CartView]]
  def clearCart(sessionToken: SessionToken): EitherT[IO, StorefrontError, Unit]
  def applyCartPromo(sessionToken: SessionToken, promoCode: String): EitherT[IO, StorefrontError, CartView]
  def removeCartPromo(sessionToken: SessionToken): EitherT[IO, StorefrontError, Option[CartView]]

  // ── Checkout & Order History ───────────────────────────────────────────────

  def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String] = None
  ): EitherT[IO, StorefrontError, CheckoutOptionsView]

  def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String] = None
  ): EitherT[IO, StorefrontError, CheckoutPreview]

  def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): EitherT[IO, StorefrontError, CheckoutConfirmation]

  def listMyOrders(sessionToken: SessionToken): EitherT[IO, StorefrontError, List[OrderView]]

  // ── Customer Self-Service (Addresses) ──────────────────────────────────────

  def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): EitherT[IO, StorefrontError, CustomerView]

  // ── Order Self-Service (own orders when signed in; guest orders by their e-mailed link) ──

  /** One order the caller can open (see [[OrderAccess]]); an unknown link fails with `OrderLinkNotFound`. */
  def getOrder(sessionToken: SessionToken, access: OrderAccess): EitherT[IO, StorefrontError, OrderView]

  /** Links the guest order opened by `key` to the signed-in customer's account, revoking its bearer link.
    * Fails with `NotACustomerSession` for a guest session, or `OrderLinkNotFound` for an unknown / already-linked key.
    */
  def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): EitherT[IO, StorefrontError, OrderView]

  def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): EitherT[IO, StorefrontError, PaymentInstructions]

  /** Stages an upload of exactly `size` bytes owned by the session's shopper and says where to send them; the size
    * is checked against the shopper's limit (B2B limits for signed-in active B2B customers) before any byte is sent.
    */
  def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): EitherT[IO, StorefrontError, UploadTicket]

  /** Receives `part` of one of the session shopper's staged uploads (see `ArtworkService.receiveUpload`: parts in
    * order, each of its exact size; the last one assembles and verifies the whole file).
    */
  def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): EitherT[IO, StorefrontError, UploadProgress]

  /** Claims `payload.file`'s staged uploads as a draft artwork of the session's shopper. */
  def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int] = None,
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView]

  /** Discards one of the session shopper's drafts. A draft still attached to a cart line is kept (the configurator
    * re-opening that line only lets go of it); editing the line deletes it once it is replaced.
    */
  def deleteDraftArtwork(sessionToken: SessionToken, artworkId: ArtworkId): EitherT[IO, StorefrontError, Unit]

  def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): EitherT[IO, StorefrontError, List[ArtworkSubmissionView]]

  /** Claims `payload.file`'s staged uploads (the session's own) as an order line's artwork — a new revision when the
    * component already has one. Until the order is accepted, or later when prepress asked for a corrected file.
    */
  def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView]

  /** Sets or clears the production instructions of one of the order's lines (until the order is accepted). */
  def updateOrderLineProductionNote(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineId: OrderLineId,
      note: Option[String]
  ): EitherT[IO, StorefrontError, OrderView]

  /** Claims `payload.file`'s staged uploads (the session's own) as a new revision of one of the order's artworks. */
  def reuploadOrderArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView]

  // ── Design Studio (session-owned persistence & private asset sync; no manufacturing PDF access) ──

  def listMyDesigns(sessionToken: SessionToken): EitherT[IO, StorefrontError, List[DesignSummary]]

  def getDesign(sessionToken: SessionToken, id: DesignId): EitherT[IO, StorefrontError, DesignProject]

  def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): EitherT[IO, StorefrontError, DesignProject]

  def saveDesign(
      sessionToken: SessionToken,
      id: DesignId,
      expectedRevision: Long,
      name: String,
      document: DesignDocument
  ): EitherT[IO, StorefrontError, DesignProject]

  def renameDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): EitherT[IO, StorefrontError, DesignProject]

  def duplicateDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): EitherT[IO, StorefrontError, DesignProject]

  def deleteDesign(sessionToken: SessionToken, id: DesignId): EitherT[IO, StorefrontError, Unit]

  /** Returns which SHA-256 digests are already uploaded for this shopper (content-addressed dedup). */
  def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): EitherT[IO, StorefrontError, Map[Sha256Digest, DesignAssetRecord]]

  /** Claims a staged [[UploadPurpose.DesignAsset]] upload into `designs/assets/<sha256>` and records its metadata. */
  def registerDesignAsset(
      sessionToken: SessionToken,
      uploadId: UploadId,
      pixelWidth: Int,
      pixelHeight: Int
  ): EitherT[IO, StorefrontError, DesignAssetRecord]

  /** Opens an owned Design Studio photo original for cross-device editing (never exposed via public `/api/v1/blobs/`). */
  def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): EitherT[IO, StorefrontError, (DesignAssetRecord, BlobContent)]
