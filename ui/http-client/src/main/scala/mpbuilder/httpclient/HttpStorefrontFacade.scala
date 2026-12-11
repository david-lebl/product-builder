package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId, UploadProgress, UploadPurpose, UploadTicket}
import mpbuilder.catalog.*
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.storefront.http.api.*
import mpbuilder.storefront.http.api.StorefrontApi.{path, seg}
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given

/** `StorefrontFacade` implemented over HTTP (`/api/v1/storefront`). Drop-in replacement for the
  * in-memory facade.
  */
final class HttpStorefrontFacade(transport: HttpTransport, baseUrl: String) extends StorefrontFacade:

  private val http = new ApiCaller[StorefrontError](transport, baseUrl)
  import http.json

  private def orPanic[A](v: EitherT[IO, StorefrontError, A]): IO[A] =
    v.foldF(e => IO.raiseError(new RuntimeException(e.message)), IO.pure)

  override def getCatalog: IO[ProductCatalog] = orPanic(http.call[ProductCatalog]("GET", path("catalog")))
  override def listShowcaseListings: IO[List[ShowcaseListing]] = orPanic(
    http.call[List[ShowcaseListing]]("GET", path("showcases"))
  )
  override def getExchangeRate(from: Currency, to: Currency): EitherT[IO, StorefrontError, ExchangeRateQuote] =
    http.call[ExchangeRateQuote]("GET", path("currency", "rate", seg(from.toString), seg(to.toString)))

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId]
  ): EitherT[IO, StorefrontError, List[Finish]] =
    http.call[List[Finish]](
      "POST",
      path("builder", "compatible-finishes"),
      body = json(
        CompatibleFinishesRequest(categoryId, componentKey, materialId, printingMethodId, alreadySelectedFinishIds)
      )
    )

  override def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): EitherT[IO, StorefrontError, Map[FinishType, BigDecimal]] =
    http.call[Map[FinishType, BigDecimal]](
      "POST",
      path("builder", "finish-limits"),
      body = json(FinishLimitsRequest(categoryId, componentKey, materialId, printingMethodId))
    )

  override def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      sessionToken: Option[SessionToken],
      promoCode: Option[String],
      lang: Language
  ): EitherT[IO, StorefrontError, ProductBuilderQuoteResult] =
    http.call[ProductBuilderQuoteResult](
      "POST",
      path("builder", "quote"),
      sessionToken,
      json(ConfigureAndQuoteRequest(cmd, currency, speed, promoCode, lang))
    )

  override def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed,
      specsOverride: Option[ProductSpecs],
      sessionToken: Option[SessionToken],
      lang: Language
  ): EitherT[IO, StorefrontError, ProductBuilderQuoteResult] =
    http.call[ProductBuilderQuoteResult](
      "POST",
      path("builder", "preset-quote"),
      sessionToken,
      json(PricePresetRequest(categoryId, presetId, currency, speed, specsOverride, lang))
    )

  override def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken],
      promoCode: Option[String]
  ): EitherT[IO, StorefrontError, PriceMatrix] =
    http.call[PriceMatrix](
      "POST",
      path("builder", "price-matrix"),
      sessionToken,
      json(PriceMatrixRequest(cmd, quantities, currency, promoCode))
    )

  // ── Session & authentication ───────────────────────────────────────────────

  override def startSession: IO[ShopperSession] =
    orPanic(http.call[ShopperSession]("POST", path("session")))
  override def currentSession(sessionToken: SessionToken): EitherT[IO, StorefrontError, ShopperSession] =
    http.call[ShopperSession]("GET", path("session"), Some(sessionToken))
  override def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): EitherT[IO, StorefrontError, SignedIn] =
    http
      .call[SignedIn]("POST", path("auth", "login"), Some(sessionToken), json(PasswordLoginRequest(email, rawPassword)))
  override def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): EitherT[IO, StorefrontError, OtpChallengeView] =
    http.call[OtpChallengeView]("POST", path("auth", "otp", "request"), body = json(OtpRequest(identifier, language)))
  override def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): EitherT[IO, StorefrontError, SignedIn] =
    http.call[SignedIn](
      "POST",
      path("auth", "otp", "verify"),
      Some(sessionToken),
      json(OtpVerifyRequest(challengeId, code))
    )

  /** Never fails: when the server cannot be reached the client still needs a fresh guest session afterwards. */
  override def lookupCompany(
      sessionToken: SessionToken,
      query: String
  ): EitherT[IO, StorefrontError, RegisteredCompany] =
    http.call[RegisteredCompany]("GET", path("company-registry", seg(query)), Some(sessionToken))

  override def logout(sessionToken: SessionToken): IO[ShopperSession] =
    http.call[ShopperSession]("POST", path("auth", "logout"), Some(sessionToken)).value.attempt.flatMap {
      case Right(Right(guest)) => IO.pure(guest)
      case _                   => startSession
    }

  // ── Cart ───────────────────────────────────────────────────────────────────

  private def cart(rest: String*): String = path(("cart" +: rest)*)

  override def getCart(sessionToken: SessionToken): EitherT[IO, StorefrontError, Option[CartView]] =
    http.call[CartResponse]("GET", cart(), Some(sessionToken)).map(_.cart)

  override def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      copies: Quantity,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): EitherT[IO, StorefrontError, CartView] =
    http.call[CartView](
      "POST",
      cart("lines"),
      Some(sessionToken),
      json(AddToCartRequest(cmd, currency, speed, copies, artworkIds, productionNote))
    )

  override def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): EitherT[IO, StorefrontError, CartLineConfiguration] =
    http.call[CartLineConfiguration]("GET", cart("lines", seg(lineId.value), "configuration"), Some(sessionToken))

  override def updateCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): EitherT[IO, StorefrontError, CartView] =
    http.call[CartView](
      "PUT",
      cart("lines", seg(lineId.value), "configuration"),
      Some(sessionToken),
      json(UpdateCartLineRequest(cmd, currency, speed, artworkIds, productionNote))
    )

  override def updateCartLineCopies(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      copies: Quantity
  ): EitherT[IO, StorefrontError, CartView] =
    http
      .call[CartView]("PATCH", cart("lines", seg(lineId.value)), Some(sessionToken), json(UpdateCopiesRequest(copies)))
  override def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): EitherT[IO, StorefrontError, Option[CartView]] =
    http.call[CartResponse]("DELETE", cart("lines", seg(lineId.value)), Some(sessionToken)).map(_.cart)
  override def clearCart(sessionToken: SessionToken): EitherT[IO, StorefrontError, Unit] =
    http.callUnit("DELETE", cart("lines"), Some(sessionToken))
  override def applyCartPromo(
      sessionToken: SessionToken,
      promoCode: String
  ): EitherT[IO, StorefrontError, CartView] =
    http.call[CartView]("PUT", cart("promo"), Some(sessionToken), json(ApplyPromoRequest(promoCode)))
  override def removeCartPromo(sessionToken: SessionToken): EitherT[IO, StorefrontError, Option[CartView]] =
    http.call[CartResponse]("DELETE", cart("promo"), Some(sessionToken)).map(_.cart)

  // ── Checkout ───────────────────────────────────────────────────────────────

  override def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String]
  ): EitherT[IO, StorefrontError, CheckoutOptionsView] =
    http.call[CheckoutOptionsView](
      "POST",
      path("checkout", "options"),
      Some(sessionToken),
      json(CheckoutOptionsRequest(source, currency, promoCode))
    )

  override def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String]
  ): EitherT[IO, StorefrontError, CheckoutPreview] =
    http.call[CheckoutPreview](
      "POST",
      path("checkout", "preview"),
      Some(sessionToken),
      json(CheckoutPreviewRequest(source, currency, deliveryChoice, promoCode))
    )

  override def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): EitherT[IO, StorefrontError, CheckoutConfirmation] =
    http.call[CheckoutConfirmation]("POST", path("checkout"), Some(sessionToken), json(cmd))

  override def listMyOrders(sessionToken: SessionToken): EitherT[IO, StorefrontError, List[OrderView]] =
    http.call[List[OrderView]]("GET", path("me", "orders"), Some(sessionToken))

  // ── Self-service & artwork ─────────────────────────────────────────────────

  /** Calls `rest` under the order `access` names: `/me/orders/{id}/…`, or `/order-link/…` with the link's secret in
    * the `X-Order-Key` header (never in the URL).
    */
  private def onOrder[A: io.circe.Decoder](
      method: String,
      sessionToken: SessionToken,
      access: OrderAccess,
      rest: Seq[String],
      body: Option[RequestBody] = None
  ): EitherT[IO, StorefrontError, A] =
    access match
      case OrderAccess.Mine(orderId) =>
        http.call[A](method, path(("me" +: "orders" +: seg(orderId.value) +: rest)*), Some(sessionToken), body)
      case OrderAccess.Link(key) =>
        http.call[A](
          method,
          path(("order-link" +: rest)*),
          Some(sessionToken),
          body,
          Seq(StorefrontApi.OrderKeyHeader -> key.value)
        )

  override def getOrder(sessionToken: SessionToken, access: OrderAccess): EitherT[IO, StorefrontError, OrderView] =
    onOrder[OrderView]("GET", sessionToken, access, Nil)

  override def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): EitherT[IO, StorefrontError, OrderView] =
    onOrder[OrderView]("POST", sessionToken, OrderAccess.Link(key), Seq("claim"))

  override def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): EitherT[IO, StorefrontError, CustomerView] =
    http.call[CustomerView](
      "PUT",
      path("me", "addresses"),
      Some(sessionToken),
      json(UpdateAddressesRequest(billingAddress, shippingAddresses, defaultShippingIndex))
    )

  override def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): EitherT[IO, StorefrontError, PaymentInstructions] =
    onOrder[PaymentInstructions]("GET", sessionToken, access, Seq("payment-instructions"))

  override def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int],
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView] =
    http.call[ArtworkSubmissionView](
      "POST",
      path("artwork", "drafts"),
      Some(sessionToken),
      json(DraftArtworkRequest(componentKey, expectedTrimSize, expectedPageCount, payload))
    )

  override def deleteDraftArtwork(
      sessionToken: SessionToken,
      artworkId: ArtworkId
  ): EitherT[IO, StorefrontError, Unit] =
    http.callUnit("DELETE", path("artwork", "drafts", seg(artworkId.value)), Some(sessionToken))

  override def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): EitherT[IO, StorefrontError, List[ArtworkSubmissionView]] =
    onOrder[List[ArtworkSubmissionView]]("GET", sessionToken, access, Seq("artwork"))

  override def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView] =
    onOrder[ArtworkSubmissionView](
      "POST",
      sessionToken,
      access,
      Seq("artwork"),
      json(OrderLineArtworkRequest(lineIndex, componentKey, payload))
    )

  override def updateOrderLineProductionNote(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineId: OrderLineId,
      note: Option[String]
  ): EitherT[IO, StorefrontError, OrderView] =
    onOrder[OrderView](
      "PUT",
      sessionToken,
      access,
      Seq("lines", seg(lineId.value), "production-note"),
      json(ProductionNoteRequest(note))
    )

  override def reuploadOrderArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): EitherT[IO, StorefrontError, ArtworkSubmissionView] =
    onOrder[ArtworkSubmissionView](
      "POST",
      sessionToken,
      access,
      Seq("artwork", seg(artworkId.value), "revisions"),
      json(payload)
    )

  // ── Staged uploads ─────────────────────────────────────────────────────────

  override def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): EitherT[IO, StorefrontError, UploadTicket] =
    http
      .call[UploadInstruction](
        "POST",
        path("uploads"),
        Some(sessionToken),
        json(BeginUploadRequest(purpose, fileName, size))
      )
      .map(StagedUploadCalls.ticketOf(_, size))

  /** Collects the part (one part's bytes at most) and `PUT`s it as a binary body. */
  override def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): EitherT[IO, StorefrontError, UploadProgress] =
    StagedUploadCalls.collectPart(body).leftMap(StorefrontError.ArtworkFailure(_)).flatMap { bytes =>
      http
        .call[UploadReceipt](
          "PUT",
          StorefrontApi.uploadPart(uploadId, part),
          Some(sessionToken),
          Some(RequestBody.Bytes(bytes))
        )
        .map(_.progress)
    }

  // ── Design Studio ──────────────────────────────────────────────────────────

  override def listMyDesigns(sessionToken: SessionToken): EitherT[IO, StorefrontError, List[DesignSummary]] =
    http.call[List[DesignSummary]]("GET", path("designs"), Some(sessionToken))

  override def getDesign(sessionToken: SessionToken, id: DesignId): EitherT[IO, StorefrontError, DesignProject] =
    http.call[DesignProject]("GET", path("designs", seg(id.value)), Some(sessionToken))

  override def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): EitherT[IO, StorefrontError, DesignProject] =
    http.call[DesignProject](
      "POST",
      path("designs"),
      Some(sessionToken),
      json(CreateDesignRequest(id, name, document))
    )

  override def saveDesign(
      sessionToken: SessionToken,
      id: DesignId,
      expectedRevision: Long,
      name: String,
      document: DesignDocument
  ): EitherT[IO, StorefrontError, DesignProject] =
    http.call[DesignProject](
      "PUT",
      path("designs", seg(id.value)),
      Some(sessionToken),
      json(SaveDesignRequest(expectedRevision, name, document))
    )

  override def renameDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): EitherT[IO, StorefrontError, DesignProject] =
    http.call[DesignProject](
      "PATCH",
      path("designs", seg(id.value), "name"),
      Some(sessionToken),
      json(RenameDesignRequest(name))
    )

  override def duplicateDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): EitherT[IO, StorefrontError, DesignProject] =
    http.call[DesignProject](
      "POST",
      path("designs", seg(id.value), "duplicate"),
      Some(sessionToken),
      json(DuplicateDesignRequest(name))
    )

  override def deleteDesign(sessionToken: SessionToken, id: DesignId): EitherT[IO, StorefrontError, Unit] =
    http.callUnit("DELETE", path("designs", seg(id.value)), Some(sessionToken))

  override def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): EitherT[IO, StorefrontError, Map[Sha256Digest, DesignAssetRecord]] =
    if sha256s.isEmpty then EitherT.rightT(Map.empty)
    else
      http
        .call[CheckDesignAssetsResponse](
          "POST",
          path("designs", "assets", "check"),
          Some(sessionToken),
          json(CheckDesignAssetsRequest(sha256s))
        )
        .map(_.assets.map(a => a.sha256 -> a).toMap)

  override def registerDesignAsset(
      sessionToken: SessionToken,
      uploadId: UploadId,
      pixelWidth: Int,
      pixelHeight: Int
  ): EitherT[IO, StorefrontError, DesignAssetRecord] =
    http.call[DesignAssetRecord](
      "POST",
      path("designs", "assets"),
      Some(sessionToken),
      json(RegisterDesignAssetRequest(uploadId, pixelWidth, pixelHeight))
    )

  override def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): EitherT[IO, StorefrontError, (DesignAssetRecord, BlobContent)] =
    http.callBytes(StorefrontApi.designAssetDownload(assetId), Some(sessionToken)).map { resp =>
      val ct     = resp.contentType.flatMap(MediaType(_).toOption).getOrElse(MediaType.OctetStream)
      val fmt    = FileFormat.fromMediaType(ct).getOrElse(FileFormat.Png)
      val sha    = Sha256.digest(resp.bytes)
      val key    = DesignAssetArea.assetKey(sha).getOrElse(BlobKey.unsafe(s"designs/assets/${assetId.value}"))
      val name   = NonEmptyString.unsafe(resp.fileNameOpt.getOrElse(s"${assetId.value}.${fmt.id}"))
      val size   = ByteSize.fromBytes(resp.bytes.length.toLong)
      val record = DesignAssetRecord(assetId, sha, key, name, fmt, 1, 1, size, java.time.Instant.EPOCH)
      val blob   = BlobContent(BlobInfo(key, ct, size), BlobStorage.streamOf(resp.bytes))
      (record, blob)
    }
