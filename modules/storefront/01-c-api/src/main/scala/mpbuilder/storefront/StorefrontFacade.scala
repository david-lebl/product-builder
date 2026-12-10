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
import kyo.*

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

  def getCatalog: ProductCatalog < Async
  def listShowcaseListings: List[ShowcaseListing] < Async
  def getExchangeRate(from: Currency, to: Currency): ExchangeRateQuote < (Async & Abort[StorefrontError])

  def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId] = Set.empty
  ): List[Finish] < (Async & Abort[StorefrontError])

  def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): Map[FinishType, BigDecimal] < (Async & Abort[StorefrontError])

  def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None,
      lang: Language = Language.En
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError])

  def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      specsOverride: Option[ProductSpecs] = None,
      sessionToken: Option[SessionToken] = None,
      lang: Language = Language.En
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError])

  def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None
  ): PriceMatrix < (Async & Abort[StorefrontError])

  // ── Authentication & Session ───────────────────────────────────────────────

  /** Starts a guest session. Every storefront client holds exactly one session; signing in upgrades it. */
  def startSession: ShopperSession < Async

  /** The caller's session and account. Fails when the session expired or was revoked (the client starts a new one). */
  def currentSession(sessionToken: SessionToken): ShopperSession < (Async & Abort[StorefrontError])

  /** Signs the session in: issues a customer session, moves the guest's cart and drafts to the customer and
    * revokes the previous session (so a token captured before sign-in stops working).
    */
  def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): SignedIn < (Async & Abort[StorefrontError])

  def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): OtpChallengeView < (Async & Abort[StorefrontError])

  /** OTP variant of [[loginWithPassword]]. */
  def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): SignedIn < (Async & Abort[StorefrontError])

  /** Ends the session and returns a fresh guest session. */
  def logout(sessionToken: SessionToken): ShopperSession < Async

  // ── Company Registry (ARES) ────────────────────────────────────────────────

  /** Looks a company up in the public business registry by IČO or legal-entity DIČ, to pre-fill company details.
    * Needs a valid storefront session (guest or customer) so the registry proxy is not an open relay.
    */
  def lookupCompany(sessionToken: SessionToken, query: String): RegisteredCompany < (Async & Abort[StorefrontError])

  // ── Shopping Cart (one per shopper, created by the first add) ──────────────

  /** The session shopper's cart; `None` while they have none (a cart exists only while it has lines). */
  def getCart(sessionToken: SessionToken): Option[CartView] < (Async & Abort[StorefrontError])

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
  ): CartView < (Async & Abort[StorefrontError])

  /** The configuration of a cart line, to re-open it in the configurator ("Edit" / "Copy as alternative"). */
  def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): CartLineConfiguration < (Async & Abort[StorefrontError])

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
  ): CartView < (Async & Abort[StorefrontError])

  def updateCartLineCopies(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      copies: Quantity
  ): CartView < (Async & Abort[StorefrontError])

  /** `None` when the removed line was the last one. */
  def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): Option[CartView] < (Async & Abort[StorefrontError])
  def clearCart(sessionToken: SessionToken): Unit < (Async & Abort[StorefrontError])
  def applyCartPromo(sessionToken: SessionToken, promoCode: String): CartView < (Async & Abort[StorefrontError])
  def removeCartPromo(sessionToken: SessionToken): Option[CartView] < (Async & Abort[StorefrontError])

  // ── Checkout & Order History ───────────────────────────────────────────────

  def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String] = None
  ): CheckoutOptionsView < (Async & Abort[StorefrontError])

  def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String] = None
  ): CheckoutPreview < (Async & Abort[StorefrontError])

  def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): CheckoutConfirmation < (Async & Abort[StorefrontError])

  def listMyOrders(sessionToken: SessionToken): List[OrderView] < (Async & Abort[StorefrontError])

  // ── Customer Self-Service (Addresses) ──────────────────────────────────────

  def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): CustomerView < (Async & Abort[StorefrontError])

  // ── Order Self-Service (own orders when signed in; guest orders by their e-mailed link) ──

  /** One order the caller can open (see [[OrderAccess]]); an unknown link fails with `OrderLinkNotFound`. */
  def getOrder(sessionToken: SessionToken, access: OrderAccess): OrderView < (Async & Abort[StorefrontError])

  /** Links the guest order opened by `key` to the signed-in customer's account, revoking its bearer link.
    * Fails with `NotACustomerSession` for a guest session, or `OrderLinkNotFound` for an unknown / already-linked key.
    */
  def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): OrderView < (Async & Abort[StorefrontError])

  def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): PaymentInstructions < (Async & Abort[StorefrontError])

  /** Stages an upload of exactly `size` bytes owned by the session's shopper and says where to send them; the size
    * is checked against the shopper's limit (B2B limits for signed-in active B2B customers) before any byte is sent.
    */
  def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): UploadTicket < (Async & Abort[StorefrontError])

  /** Receives `part` of one of the session shopper's staged uploads (see `ArtworkService.receiveUpload`: parts in
    * order, each of its exact size; the last one assembles and verifies the whole file).
    */
  def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): UploadProgress < (Async & Abort[StorefrontError])

  /** Claims `payload.file`'s staged uploads as a draft artwork of the session's shopper. */
  def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int] = None,
      payload: ArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

  /** Discards one of the session shopper's drafts. A draft still attached to a cart line is kept (the configurator
    * re-opening that line only lets go of it); editing the line deletes it once it is replaced.
    */
  def deleteDraftArtwork(sessionToken: SessionToken, artworkId: ArtworkId): Unit < (Async & Abort[StorefrontError])

  def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): List[ArtworkSubmissionView] < (Async & Abort[StorefrontError])

  /** Claims `payload.file`'s staged uploads (the session's own) as an order line's artwork — a new revision when the
    * component already has one. Until the order is accepted, or later when prepress asked for a corrected file.
    */
  def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

  /** Sets or clears the production instructions of one of the order's lines (until the order is accepted). */
  def updateOrderLineProductionNote(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineId: OrderLineId,
      note: Option[String]
  ): OrderView < (Async & Abort[StorefrontError])

  /** Claims `payload.file`'s staged uploads (the session's own) as a new revision of one of the order's artworks. */
  def reuploadOrderArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

  // ── Design Studio (session-owned persistence & private asset sync; no manufacturing PDF access) ──

  def listMyDesigns(sessionToken: SessionToken): List[DesignSummary] < (Async & Abort[StorefrontError])

  def getDesign(sessionToken: SessionToken, id: DesignId): DesignProject < (Async & Abort[StorefrontError])

  def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): DesignProject < (Async & Abort[StorefrontError])

  def saveDesign(
      sessionToken: SessionToken,
      id: DesignId,
      expectedRevision: Long,
      name: String,
      document: DesignDocument
  ): DesignProject < (Async & Abort[StorefrontError])

  def renameDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): DesignProject < (Async & Abort[StorefrontError])

  def duplicateDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): DesignProject < (Async & Abort[StorefrontError])

  def deleteDesign(sessionToken: SessionToken, id: DesignId): Unit < (Async & Abort[StorefrontError])

  /** Returns which SHA-256 digests are already uploaded for this shopper (content-addressed dedup). */
  def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): Map[Sha256Digest, DesignAssetRecord] < (Async & Abort[StorefrontError])

  /** Claims a staged [[UploadPurpose.DesignAsset]] upload into `designs/assets/<sha256>` and records its metadata. */
  def registerDesignAsset(
      sessionToken: SessionToken,
      uploadId: UploadId,
      pixelWidth: Int,
      pixelHeight: Int
  ): DesignAssetRecord < (Async & Abort[StorefrontError])

  /** Opens an owned Design Studio photo original for cross-device editing (never exposed via public `/api/v1/blobs/`). */
  def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): (DesignAssetRecord, BlobContent) < (Async & Abort[StorefrontError])
