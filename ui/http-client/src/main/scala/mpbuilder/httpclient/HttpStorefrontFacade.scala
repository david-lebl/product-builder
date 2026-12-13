package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO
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
import sttp.client4.Backend
import sttp.tapir.byteArrayBody

/** `StorefrontFacade` implemented over the shared Tapir [[StorefrontEndpoints]] (`/api/v1/storefront`). Drop-in
  * replacement for the in-memory facade.
  */
final class HttpStorefrontFacade(backend: Backend[IO], baseUrl: String) extends StorefrontFacade:

  private val tapir = new TapirCaller[StorefrontError](backend, baseUrl)

  private val receiveUploadEndpoint   = E.receiveUploadBase.in(byteArrayBody)
  private val openDesignAssetEndpoint = E.openDesignAssetBase.out(byteArrayBody)

  private def orPanic[A](v: EitherT[IO, StorefrontError, A]): IO[A] =
    v.foldF(e => IO.raiseError(new RuntimeException(e.message)), IO.pure)

  override def getCatalog: IO[ProductCatalog] = orPanic(tapir.call(E.getCatalog, ()))

  override def listShowcaseListings: IO[List[ShowcaseListing]] = orPanic(tapir.call(E.listShowcaseListings, ()))

  override def getExchangeRate(from: Currency, to: Currency): EitherT[IO, StorefrontError, ExchangeRateQuote] =
    tapir.call(E.getExchangeRate, (from, to))

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId]
  ): EitherT[IO, StorefrontError, List[Finish]] =
    tapir.call(
      E.compatibleFinishes,
      CompatibleFinishesRequest(categoryId, componentKey, materialId, printingMethodId, alreadySelectedFinishIds)
    )

  override def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): EitherT[IO, StorefrontError, Map[FinishType, BigDecimal]] =
    tapir.call(E.finishParameterLimits, FinishLimitsRequest(categoryId, componentKey, materialId, printingMethodId))

  override def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      sessionToken: Option[SessionToken],
      promoCode: Option[String],
      lang: Language
  ): EitherT[IO, StorefrontError, ProductBuilderQuoteResult] =
    tapir.call(E.configureAndQuote, (sessionToken, ConfigureAndQuoteRequest(cmd, currency, speed, promoCode, lang)))

  override def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed,
      specsOverride: Option[ProductSpecs],
      sessionToken: Option[SessionToken],
      lang: Language
  ): EitherT[IO, StorefrontError, ProductBuilderQuoteResult] =
    tapir.call(
      E.pricePreset,
      (sessionToken, PricePresetRequest(categoryId, presetId, currency, speed, specsOverride, lang))
    )

  override def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken],
      promoCode: Option[String]
  ): EitherT[IO, StorefrontError, PriceMatrix] =
    tapir.call(E.quotePriceMatrix, (sessionToken, PriceMatrixRequest(cmd, quantities, currency, promoCode)))

  // ── Session & authentication ───────────────────────────────────────────────

  override def startSession: IO[ShopperSession] = orPanic(tapir.call(E.startSession, ()))

  override def currentSession(sessionToken: SessionToken): EitherT[IO, StorefrontError, ShopperSession] =
    tapir.call(E.currentSession, Some(sessionToken))

  override def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): EitherT[IO, StorefrontError, SignedIn] =
    tapir.call(E.loginWithPassword, (Some(sessionToken), PasswordLoginRequest(email, rawPassword)))

  override def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): EitherT[IO, StorefrontError, OtpChallengeView] =
    tapir.call(E.requestCustomerOtp, OtpRequest(identifier, language))

  override def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): EitherT[IO, StorefrontError, SignedIn] =
    tapir.call(E.verifyOtp, (Some(sessionToken), OtpVerifyRequest(challengeId, code)))

  override def lookupCompany(
      sessionToken: SessionToken,
      query: String
  ): EitherT[IO, StorefrontError, RegisteredCompany] =
    tapir.call(E.lookupCompany, (query, Some(sessionToken)))

  /** Never fails: when the server cannot be reached the client still needs a fresh guest session afterwards. */
  override def logout(sessionToken: SessionToken): IO[ShopperSession] =
    tapir.call(E.logout, Some(sessionToken)).value.attempt.flatMap {
      case Right(Right(guest)) => IO.pure(guest)
      case _                   => startSession
    }

  // ── Cart ───────────────────────────────────────────────────────────────────

  override def getCart(sessionToken: SessionToken): EitherT[IO, StorefrontError, Option[CartView]] =
    tapir.call(E.getCart, Some(sessionToken)).map(_.cart)

  override def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      copies: Quantity,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): EitherT[IO, StorefrontError, CartView] =
    tapir.call(
      E.addToCart,
      (Some(sessionToken), AddToCartRequest(cmd, currency, speed, copies, artworkIds, productionNote))
    )

  override def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): EitherT[IO, StorefrontError, CartLineConfiguration] =
    tapir.call(E.getCartLineConfiguration, (lineId, Some(sessionToken)))

  override def updateCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): EitherT[IO, StorefrontError, CartView] =
    tapir.call(
      E.updateCartLineConfiguration,
      (lineId, Some(sessionToken), UpdateCartLineRequest(cmd, currency, speed, artworkIds, productionNote))
    )

  override def updateCartLineCopies(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      copies: Quantity
  ): EitherT[IO, StorefrontError, CartView] =
    tapir.call(E.updateCartLineCopies, (lineId, Some(sessionToken), UpdateCopiesRequest(copies)))

  override def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): EitherT[IO, StorefrontError, Option[CartView]] =
    tapir.call(E.removeCartLine, (lineId, Some(sessionToken))).map(_.cart)

  override def clearCart(sessionToken: SessionToken): EitherT[IO, StorefrontError, Unit] =
    tapir.call(E.clearCart, Some(sessionToken))

  override def applyCartPromo(
      sessionToken: SessionToken,
      promoCode: String
  ): EitherT[IO, StorefrontError, CartView] =
    tapir.call(E.applyCartPromo, (Some(sessionToken), ApplyPromoRequest(promoCode)))

  override def removeCartPromo(sessionToken: SessionToken): EitherT[IO, StorefrontError, Option[CartView]] =
    tapir.call(E.removeCartPromo, Some(sessionToken)).map(_.cart)

  // ── Checkout ───────────────────────────────────────────────────────────────

  override def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String]
  ): EitherT[IO, StorefrontError, CheckoutOptionsView] =
    tapir.call(E.getCheckoutOptions, (Some(sessionToken), CheckoutOptionsRequest(source, currency, promoCode)))

  override def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String]
  ): EitherT[IO, StorefrontError, CheckoutPreview] =
    tapir.call(
      E.previewCheckout,
      (Some(sessionToken), CheckoutPreviewRequest(source, currency, deliveryChoice, promoCode))
    )

  override def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): EitherT[IO, StorefrontError, CheckoutConfirmation] =
    tapir.call(E.submitCheckout, (Some(sessionToken), cmd))

  override def listMyOrders(sessionToken: SessionToken): EitherT[IO, StorefrontError, List[OrderView]] =
    tapir.call(E.listMyOrders, Some(sessionToken))

  // ── Self-service & artwork ─────────────────────────────────────────────────

  override def getOrder(sessionToken: SessionToken, access: OrderAccess): EitherT[IO, StorefrontError, OrderView] =
    access match
      case OrderAccess.Mine(orderId) => tapir.call(E.getMyOrder, (orderId, Some(sessionToken)))
      case OrderAccess.Link(key)     => tapir.call(E.getLinkedOrder, (Some(sessionToken), Some(key)))

  override def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): EitherT[IO, StorefrontError, OrderView] =
    tapir.call(E.claimLinkedOrder, (Some(sessionToken), Some(key)))

  override def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): EitherT[IO, StorefrontError, CustomerView] =
    tapir.call(
      E.updateMyAddresses,
      (Some(sessionToken), UpdateAddressesRequest(billingAddress, shippingAddresses, defaultShippingIndex))
    )

  override def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): EitherT[IO, StorefrontError, PaymentInstructions] =
    access match
      case OrderAccess.Mine(orderId) => tapir.call(E.getMyOrderPaymentInstructions, (orderId, Some(sessionToken)))
      case OrderAccess.Link(key)     => tapir.call(E.getLinkedOrderPaymentInstructions, (Some(sessionToken), Some(key)))

  override def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int],
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView] =
    tapir.call(
      E.uploadDraftArtwork,
      (Some(sessionToken), DraftArtworkRequest(componentKey, expectedTrimSize, expectedPageCount, payload))
    )

  override def deleteDraftArtwork(
      sessionToken: SessionToken,
      artworkId: ArtworkId
  ): EitherT[IO, StorefrontError, Unit] =
    tapir.call(E.deleteDraftArtwork, (artworkId, Some(sessionToken)))

  override def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): EitherT[IO, StorefrontError, List[ArtworkSubmissionView]] =
    access match
      case OrderAccess.Mine(orderId) => tapir.call(E.listMyOrderArtworks, (orderId, Some(sessionToken)))
      case OrderAccess.Link(key)     => tapir.call(E.listLinkedOrderArtworks, (Some(sessionToken), Some(key)))

  override def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView] =
    val req = OrderLineArtworkRequest(lineIndex, componentKey, payload)
    access match
      case OrderAccess.Mine(orderId) => tapir.call(E.uploadMyOrderLineArtwork, (orderId, Some(sessionToken), req))
      case OrderAccess.Link(key)     => tapir.call(E.uploadLinkedOrderLineArtwork, (Some(sessionToken), Some(key), req))

  override def updateOrderLineProductionNote(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineId: OrderLineId,
      note: Option[String]
  ): EitherT[IO, StorefrontError, OrderView] =
    val req = ProductionNoteRequest(note)
    access match
      case OrderAccess.Mine(orderId) =>
        tapir.call(E.updateMyOrderLineProductionNote, (orderId, lineId, Some(sessionToken), req))
      case OrderAccess.Link(key) =>
        tapir.call(E.updateLinkedOrderLineProductionNote, (lineId, Some(sessionToken), Some(key), req))

  override def reuploadOrderArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView] =
    access match
      case OrderAccess.Mine(orderId) =>
        tapir.call(E.reuploadMyOrderArtwork, (orderId, artworkId, Some(sessionToken), payload))
      case OrderAccess.Link(key) =>
        tapir.call(E.reuploadLinkedOrderArtwork, (artworkId, Some(sessionToken), Some(key), payload))

  // ── Staged uploads ─────────────────────────────────────────────────────────

  override def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): EitherT[IO, StorefrontError, UploadTicket] =
    tapir
      .call(E.beginUpload, (Some(sessionToken), BeginUploadRequest(purpose, fileName, size)))
      .map(StagedUploadCalls.ticketOf(_, size))

  /** Collects the part (one part's bytes at most) and `PUT`s it as a binary body. */
  override def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): EitherT[IO, StorefrontError, UploadProgress] =
    StagedUploadCalls.collectPart(body).leftMap(StorefrontError.ArtworkFailure(_)).flatMap { bytes =>
      tapir.call(receiveUploadEndpoint, (uploadId, part, Some(sessionToken), bytes)).map(_.progress)
    }

  // ── Design Studio ──────────────────────────────────────────────────────────

  override def listMyDesigns(sessionToken: SessionToken): EitherT[IO, StorefrontError, List[DesignSummary]] =
    tapir.call(E.listMyDesigns, Some(sessionToken))

  override def getDesign(sessionToken: SessionToken, id: DesignId): EitherT[IO, StorefrontError, DesignProject] =
    tapir.call(E.getDesign, (id, Some(sessionToken)))

  override def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): EitherT[IO, StorefrontError, DesignProject] =
    tapir.call(E.createDesign, (Some(sessionToken), CreateDesignRequest(id, name, document)))

  override def saveDesign(
      sessionToken: SessionToken,
      id: DesignId,
      expectedRevision: Long,
      name: String,
      document: DesignDocument
  ): EitherT[IO, StorefrontError, DesignProject] =
    tapir.call(E.saveDesign, (id, Some(sessionToken), SaveDesignRequest(expectedRevision, name, document)))

  override def renameDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): EitherT[IO, StorefrontError, DesignProject] =
    tapir.call(E.renameDesign, (id, Some(sessionToken), RenameDesignRequest(name)))

  override def duplicateDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): EitherT[IO, StorefrontError, DesignProject] =
    tapir.call(E.duplicateDesign, (id, Some(sessionToken), DuplicateDesignRequest(name)))

  override def deleteDesign(sessionToken: SessionToken, id: DesignId): EitherT[IO, StorefrontError, Unit] =
    tapir.call(E.deleteDesign, (id, Some(sessionToken)))

  override def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): EitherT[IO, StorefrontError, Map[Sha256Digest, DesignAssetRecord]] =
    if sha256s.isEmpty then EitherT.rightT(Map.empty)
    else
      tapir
        .call(E.checkDesignAssets, (Some(sessionToken), CheckDesignAssetsRequest(sha256s)))
        .map(_.assets.map(a => a.sha256 -> a).toMap)

  override def registerDesignAsset(
      sessionToken: SessionToken,
      uploadId: UploadId,
      pixelWidth: Int,
      pixelHeight: Int
  ): EitherT[IO, StorefrontError, DesignAssetRecord] =
    tapir.call(
      E.registerDesignAsset,
      (Some(sessionToken), RegisterDesignAssetRequest(uploadId, pixelWidth, pixelHeight))
    )

  override def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): EitherT[IO, StorefrontError, (DesignAssetRecord, BlobContent)] =
    tapir.call(openDesignAssetEndpoint, (assetId, Some(sessionToken))).map { case (respHeaders, bytes) =>
      val ct = TapirCaller
        .headerValue(respHeaders, "Content-Type")
        .flatMap(MediaType(_).toOption)
        .getOrElse(MediaType.OctetStream)
      val fmt    = FileFormat.fromMediaType(ct).getOrElse(FileFormat.Png)
      val sha    = Sha256.digest(bytes)
      val key    = DesignAssetArea.assetKey(sha).getOrElse(BlobKey.unsafe(s"designs/assets/${assetId.value}"))
      val name   = NonEmptyString.unsafe(TapirCaller.fileNameOf(respHeaders).getOrElse(s"${assetId.value}.${fmt.id}"))
      val size   = ByteSize.fromBytes(bytes.length.toLong)
      val record = DesignAssetRecord(assetId, sha, key, name, fmt, 1, 1, size, java.time.Instant.EPOCH)
      val blob   = BlobContent(BlobInfo(key, ct, size), BlobStorage.streamOf(bytes))
      (record, blob)
    }
