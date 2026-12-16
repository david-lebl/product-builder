package mpbuilder.httpclient

import mpbuilder.api.ApiTapir.bearerValue
import mpbuilder.api.BeginUploadRequest
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId, UploadProgress, UploadPurpose, UploadTicket}
import mpbuilder.catalog.*
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.storefront.http.api.*
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.storefront.http.api.StorefrontEndpoints as E
import zio.*

/** `StorefrontFacade` implemented over HTTP (`/api/v1/storefront`) by interpreting the shared Tapir
  * [[StorefrontEndpoints]]. Drop-in replacement for the in-memory facade.
  */
final class HttpStorefrontFacade(transport: HttpTransport, baseUrl: String) extends StorefrontFacade:

  private val http = new TapirCaller[StorefrontError](transport, baseUrl)

  private def orPanic[A](v: IO[StorefrontError, A]): UIO[A] =
    v.orDieWith(e => new RuntimeException(e.message))

  // ── Catalog & Product Builder ──────────────────────────────────────────────

  override def getCatalog: UIO[ProductCatalog] =
    orPanic(http.call(E.getCatalog, ()))

  override def listShowcaseListings: UIO[List[ShowcaseListing]] =
    orPanic(http.call(E.listShowcaseListings, ()))

  override def getExchangeRate(from: Currency, to: Currency): IO[StorefrontError, ExchangeRateQuote] =
    http.call(E.getExchangeRate, (from, to))

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId]
  ): IO[StorefrontError, List[Finish]] =
    http.call(
      E.compatibleFinishes,
      CompatibleFinishesRequest(categoryId, componentKey, materialId, printingMethodId, alreadySelectedFinishIds)
    )

  override def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): IO[StorefrontError, Map[FinishType, BigDecimal]] =
    http.call(
      E.finishParameterLimits,
      FinishLimitsRequest(categoryId, componentKey, materialId, printingMethodId)
    )

  override def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      sessionToken: Option[SessionToken],
      promoCode: Option[String],
      lang: Language
  ): IO[StorefrontError, ProductBuilderQuoteResult] =
    http.call(
      E.configureAndQuote,
      (bearerValue(sessionToken), ConfigureAndQuoteRequest(cmd, currency, speed, promoCode, lang))
    )

  override def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed,
      specsOverride: Option[ProductSpecs],
      sessionToken: Option[SessionToken],
      lang: Language
  ): IO[StorefrontError, ProductBuilderQuoteResult] =
    http.call(
      E.pricePreset,
      (bearerValue(sessionToken), PricePresetRequest(categoryId, presetId, currency, speed, specsOverride, lang))
    )

  override def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken],
      promoCode: Option[String]
  ): IO[StorefrontError, PriceMatrix] =
    http.call(
      E.quotePriceMatrix,
      (bearerValue(sessionToken), PriceMatrixRequest(cmd, quantities, currency, promoCode))
    )

  // ── Session & Authentication ───────────────────────────────────────────────

  override def startSession: UIO[ShopperSession] =
    orPanic(http.call(E.startSession, ()))

  override def currentSession(sessionToken: SessionToken): IO[StorefrontError, ShopperSession] =
    http.call(E.currentSession, bearerValue(sessionToken))

  override def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): IO[StorefrontError, SignedIn] =
    http.call(E.loginWithPassword, (bearerValue(sessionToken), PasswordLoginRequest(email, rawPassword)))

  override def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): IO[StorefrontError, OtpChallengeView] =
    http.call(E.requestCustomerOtp, OtpRequest(identifier, language))

  override def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): IO[StorefrontError, SignedIn] =
    http.call(E.verifyOtp, (bearerValue(sessionToken), OtpVerifyRequest(challengeId, code)))

  override def lookupCompany(
      sessionToken: SessionToken,
      query: String
  ): IO[StorefrontError, RegisteredCompany] =
    http.call(E.lookupCompany, (query, bearerValue(sessionToken)))

  /** Never fails: when the server cannot be reached the client still needs a fresh guest session afterwards. */
  override def logout(sessionToken: SessionToken): UIO[ShopperSession] =
    http.call(E.logout, bearerValue(sessionToken)).either.flatMap {
      case Right(guest) => ZIO.succeed(guest)
      case _            => startSession
    }

  // ── Cart ───────────────────────────────────────────────────────────────────

  override def getCart(sessionToken: SessionToken): IO[StorefrontError, Option[CartView]] =
    http.call(E.getCart, bearerValue(sessionToken)).map(_.cart)

  override def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      copies: Quantity,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): IO[StorefrontError, CartView] =
    http.call(
      E.addCartLine,
      (bearerValue(sessionToken), AddToCartRequest(cmd, currency, speed, copies, artworkIds, productionNote))
    )

  override def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): IO[StorefrontError, CartLineConfiguration] =
    http.call(E.getCartLineConfiguration, (lineId, bearerValue(sessionToken)))

  override def updateCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): IO[StorefrontError, CartView] =
    http.call(
      E.updateCartLineConfiguration,
      (lineId, bearerValue(sessionToken), UpdateCartLineRequest(cmd, currency, speed, artworkIds, productionNote))
    )

  override def updateCartLineCopies(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      copies: Quantity
  ): IO[StorefrontError, CartView] =
    http.call(E.updateCartLineCopies, (lineId, bearerValue(sessionToken), UpdateCopiesRequest(copies)))

  override def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): IO[StorefrontError, Option[CartView]] =
    http.call(E.removeCartLine, (lineId, bearerValue(sessionToken))).map(_.cart)

  override def clearCart(sessionToken: SessionToken): IO[StorefrontError, Unit] =
    http.call(E.clearCart, bearerValue(sessionToken))

  override def applyCartPromo(
      sessionToken: SessionToken,
      promoCode: String
  ): IO[StorefrontError, CartView] =
    http.call(E.applyCartPromo, (bearerValue(sessionToken), ApplyPromoRequest(promoCode)))

  override def removeCartPromo(sessionToken: SessionToken): IO[StorefrontError, Option[CartView]] =
    http.call(E.removeCartPromo, bearerValue(sessionToken)).map(_.cart)

  // ── Checkout ───────────────────────────────────────────────────────────────

  override def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String]
  ): IO[StorefrontError, CheckoutOptionsView] =
    http.call(E.getCheckoutOptions, (bearerValue(sessionToken), CheckoutOptionsRequest(source, currency, promoCode)))

  override def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String]
  ): IO[StorefrontError, CheckoutPreview] =
    http.call(
      E.previewCheckout,
      (bearerValue(sessionToken), CheckoutPreviewRequest(source, currency, deliveryChoice, promoCode))
    )

  override def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): IO[StorefrontError, CheckoutConfirmation] =
    http.call(E.submitCheckout, (bearerValue(sessionToken), cmd))

  override def listMyOrders(sessionToken: SessionToken): IO[StorefrontError, List[OrderView]] =
    http.call(E.listMyOrders, bearerValue(sessionToken))

  // ── Self-service & Artwork ─────────────────────────────────────────────────

  override def getOrder(sessionToken: SessionToken, access: OrderAccess): IO[StorefrontError, OrderView] =
    access match
      case OrderAccess.Mine(orderId) => http.call(E.getMyOrder, (orderId, bearerValue(sessionToken)))
      case OrderAccess.Link(key)     => http.call(E.getLinkedOrder, (bearerValue(sessionToken), Some(key.value)))

  override def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): IO[StorefrontError, OrderView] =
    http.call(E.claimLinkedOrder, (bearerValue(sessionToken), Some(key.value)))

  override def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): IO[StorefrontError, CustomerView] =
    http.call(
      E.updateMyAddresses,
      (bearerValue(sessionToken), UpdateAddressesRequest(billingAddress, shippingAddresses, defaultShippingIndex))
    )

  override def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): IO[StorefrontError, PaymentInstructions] =
    access match
      case OrderAccess.Mine(orderId) =>
        http.call(E.getMyOrderPaymentInstructions, (orderId, bearerValue(sessionToken)))
      case OrderAccess.Link(key) =>
        http.call(E.getLinkedOrderPaymentInstructions, (bearerValue(sessionToken), Some(key.value)))

  override def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int],
      payload: ArtworkUploadPayload
  ): IO[StorefrontError, ArtworkSubmissionView] =
    http.call(
      E.uploadDraftArtwork,
      (bearerValue(sessionToken), DraftArtworkRequest(componentKey, expectedTrimSize, expectedPageCount, payload))
    )

  override def deleteDraftArtwork(
      sessionToken: SessionToken,
      artworkId: ArtworkId
  ): IO[StorefrontError, Unit] =
    http.call(E.deleteDraftArtwork, (artworkId, bearerValue(sessionToken)))

  override def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): IO[StorefrontError, List[ArtworkSubmissionView]] =
    access match
      case OrderAccess.Mine(orderId) => http.call(E.listMyOrderArtworks, (orderId, bearerValue(sessionToken)))
      case OrderAccess.Link(key) => http.call(E.listLinkedOrderArtworks, (bearerValue(sessionToken), Some(key.value)))

  override def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): IO[StorefrontError, ArtworkSubmissionView] =
    val req = OrderLineArtworkRequest(lineIndex, componentKey, payload)
    access match
      case OrderAccess.Mine(orderId) =>
        http.call(E.uploadMyOrderLineArtwork, (orderId, bearerValue(sessionToken), req))
      case OrderAccess.Link(key) =>
        http.call(E.uploadLinkedOrderLineArtwork, (bearerValue(sessionToken), Some(key.value), req))

  override def updateOrderLineProductionNote(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineId: OrderLineId,
      note: Option[String]
  ): IO[StorefrontError, OrderView] =
    val req = ProductionNoteRequest(note)
    access match
      case OrderAccess.Mine(orderId) =>
        http.call(E.updateMyOrderLineProductionNote, (orderId, lineId, bearerValue(sessionToken), req))
      case OrderAccess.Link(key) =>
        http.call(E.updateLinkedOrderLineProductionNote, (lineId, bearerValue(sessionToken), Some(key.value), req))

  override def reuploadOrderArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): IO[StorefrontError, ArtworkSubmissionView] =
    access match
      case OrderAccess.Mine(orderId) =>
        http.call(E.reuploadMyOrderArtwork, (orderId, artworkId, bearerValue(sessionToken), payload))
      case OrderAccess.Link(key) =>
        http.call(E.reuploadLinkedOrderArtwork, (artworkId, bearerValue(sessionToken), Some(key.value), payload))

  // ── Staged Uploads ─────────────────────────────────────────────────────────

  override def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): IO[StorefrontError, UploadTicket] =
    http
      .call(E.beginUpload, (bearerValue(sessionToken), BeginUploadRequest(purpose, fileName, size)))
      .map(StagedUploadCalls.ticketOf(_, size))

  /** Collects the part (one part's bytes at most) and `PUT`s it as a binary body. */
  override def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): IO[StorefrontError, UploadProgress] =
    StagedUploadCalls.collectPart(body).mapError(StorefrontError.ArtworkFailure(_)).flatMap { bytes =>
      http
        .call(E.receiveUpload, (uploadId, part, bearerValue(sessionToken), bytes.toArray))
        .map(_.progress)
    }

  // ── Design Studio ──────────────────────────────────────────────────────────

  override def listMyDesigns(sessionToken: SessionToken): IO[StorefrontError, List[DesignSummary]] =
    http.call(E.listMyDesigns, bearerValue(sessionToken))

  override def getDesign(sessionToken: SessionToken, id: DesignId): IO[StorefrontError, DesignProject] =
    http.call(E.getDesign, (id, bearerValue(sessionToken)))

  override def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): IO[StorefrontError, DesignProject] =
    http.call(E.createDesign, (bearerValue(sessionToken), CreateDesignRequest(id, name, document)))

  override def saveDesign(
      sessionToken: SessionToken,
      id: DesignId,
      expectedRevision: Long,
      name: String,
      document: DesignDocument
  ): IO[StorefrontError, DesignProject] =
    http.call(E.saveDesign, (id, bearerValue(sessionToken), SaveDesignRequest(expectedRevision, name, document)))

  override def renameDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): IO[StorefrontError, DesignProject] =
    http.call(E.renameDesign, (id, bearerValue(sessionToken), RenameDesignRequest(name)))

  override def duplicateDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): IO[StorefrontError, DesignProject] =
    http.call(E.duplicateDesign, (id, bearerValue(sessionToken), DuplicateDesignRequest(name)))

  override def deleteDesign(sessionToken: SessionToken, id: DesignId): IO[StorefrontError, Unit] =
    http.call(E.deleteDesign, (id, bearerValue(sessionToken)))

  override def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): IO[StorefrontError, Map[Sha256Digest, DesignAssetRecord]] =
    if sha256s.isEmpty then ZIO.succeed(Map.empty)
    else
      http
        .call(E.checkDesignAssets, (bearerValue(sessionToken), CheckDesignAssetsRequest(sha256s)))
        .map(_.assets.map(a => a.sha256 -> a).toMap)

  override def registerDesignAsset(
      sessionToken: SessionToken,
      uploadId: UploadId,
      pixelWidth: Int,
      pixelHeight: Int
  ): IO[StorefrontError, DesignAssetRecord] =
    http.call(
      E.registerDesignAsset,
      (bearerValue(sessionToken), RegisterDesignAssetRequest(uploadId, pixelWidth, pixelHeight))
    )

  override def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): IO[StorefrontError, (DesignAssetRecord, BlobContent)] =
    http.callBinary(E.downloadDesignAsset, (assetId, bearerValue(sessionToken))).map {
      case (bytes, contentType, contentDisposition, _, _, _) =>
        val ct   = contentType.flatMap(MediaType(_).toOption).getOrElse(MediaType.OctetStream)
        val fmt  = FileFormat.fromMediaType(ct).getOrElse(FileFormat.Png)
        val sha  = Sha256.digest(bytes)
        val key  = DesignAssetArea.assetKey(sha).getOrElse(BlobKey.unsafe(s"designs/assets/${assetId.value}"))
        val name =
          NonEmptyString.unsafe(HttpTransport.fileNameOf(contentDisposition).getOrElse(s"${assetId.value}.${fmt.id}"))
        val size   = ByteSize.fromBytes(bytes.length.toLong)
        val record = DesignAssetRecord(assetId, sha, key, name, fmt, 1, 1, size, java.time.Instant.EPOCH)
        val blob   = BlobContent(BlobInfo(key, ct, size), BlobStorage.streamOf(bytes))
        (record, blob)
    }
