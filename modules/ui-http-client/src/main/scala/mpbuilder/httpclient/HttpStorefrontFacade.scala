package mpbuilder.httpclient

import kyo.*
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

  private def orPanic[A](v: A < (Async & Abort[StorefrontError])): A < Async =
    Abort.run[StorefrontError](v).map {
      case Result.Success(a) => a
      case Result.Failure(e) => Abort.panic(new RuntimeException(e.message))
      case p: Result.Panic   => Abort.get(p)
    }

  override def getCatalog: ProductCatalog < Async = orPanic(http.call[ProductCatalog]("GET", path("catalog")))
  override def listShowcaseListings: List[ShowcaseListing] < Async = orPanic(
    http.call[List[ShowcaseListing]]("GET", path("showcases"))
  )
  override def getExchangeRate(from: Currency, to: Currency): ExchangeRateQuote < (Async & Abort[StorefrontError]) =
    http.call[ExchangeRateQuote]("GET", path("currency", "rate", seg(from.toString), seg(to.toString)))

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId]
  ): List[Finish] < (Async & Abort[StorefrontError]) =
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
  ): Map[FinishType, BigDecimal] < (Async & Abort[StorefrontError]) =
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
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError]) =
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
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError]) =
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
  ): PriceMatrix < (Async & Abort[StorefrontError]) =
    http.call[PriceMatrix](
      "POST",
      path("builder", "price-matrix"),
      sessionToken,
      json(PriceMatrixRequest(cmd, quantities, currency, promoCode))
    )

  // ── Session & authentication ───────────────────────────────────────────────

  override def startSession: ShopperSession < Async =
    orPanic(http.call[ShopperSession]("POST", path("session")))
  override def currentSession(sessionToken: SessionToken): ShopperSession < (Async & Abort[StorefrontError]) =
    http.call[ShopperSession]("GET", path("session"), Some(sessionToken))
  override def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): SignedIn < (Async & Abort[StorefrontError]) =
    http
      .call[SignedIn]("POST", path("auth", "login"), Some(sessionToken), json(PasswordLoginRequest(email, rawPassword)))
  override def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): OtpChallengeView < (Async & Abort[StorefrontError]) =
    http.call[OtpChallengeView]("POST", path("auth", "otp", "request"), body = json(OtpRequest(identifier, language)))
  override def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): SignedIn < (Async & Abort[StorefrontError]) =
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
  ): RegisteredCompany < (Async & Abort[StorefrontError]) =
    http.call[RegisteredCompany]("GET", path("company-registry", seg(query)), Some(sessionToken))

  override def logout(sessionToken: SessionToken): ShopperSession < Async =
    Abort.run[StorefrontError](http.call[ShopperSession]("POST", path("auth", "logout"), Some(sessionToken))).map {
      case Result.Success(guest) => Kyo.lift(guest)
      case _                     => startSession
    }

  // ── Cart ───────────────────────────────────────────────────────────────────

  private def cart(rest: String*): String = path(("cart" +: rest)*)

  override def getCart(sessionToken: SessionToken): Option[CartView] < (Async & Abort[StorefrontError]) =
    http.call[CartResponse]("GET", cart(), Some(sessionToken)).map(_.cart)

  override def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      copies: Quantity,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): CartView < (Async & Abort[StorefrontError]) =
    http.call[CartView](
      "POST",
      cart("lines"),
      Some(sessionToken),
      json(AddToCartRequest(cmd, currency, speed, copies, artworkIds, productionNote))
    )

  override def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): CartLineConfiguration < (Async & Abort[StorefrontError]) =
    http.call[CartLineConfiguration]("GET", cart("lines", seg(lineId.value), "configuration"), Some(sessionToken))

  override def updateCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): CartView < (Async & Abort[StorefrontError]) =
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
  ): CartView < (Async & Abort[StorefrontError]) =
    http
      .call[CartView]("PATCH", cart("lines", seg(lineId.value)), Some(sessionToken), json(UpdateCopiesRequest(copies)))
  override def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): Option[CartView] < (Async & Abort[StorefrontError]) =
    http.call[CartResponse]("DELETE", cart("lines", seg(lineId.value)), Some(sessionToken)).map(_.cart)
  override def clearCart(sessionToken: SessionToken): Unit < (Async & Abort[StorefrontError]) =
    http.callUnit("DELETE", cart("lines"), Some(sessionToken))
  override def applyCartPromo(
      sessionToken: SessionToken,
      promoCode: String
  ): CartView < (Async & Abort[StorefrontError]) =
    http.call[CartView]("PUT", cart("promo"), Some(sessionToken), json(ApplyPromoRequest(promoCode)))
  override def removeCartPromo(sessionToken: SessionToken): Option[CartView] < (Async & Abort[StorefrontError]) =
    http.call[CartResponse]("DELETE", cart("promo"), Some(sessionToken)).map(_.cart)

  // ── Checkout ───────────────────────────────────────────────────────────────

  override def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String]
  ): CheckoutOptionsView < (Async & Abort[StorefrontError]) =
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
  ): CheckoutPreview < (Async & Abort[StorefrontError]) =
    http.call[CheckoutPreview](
      "POST",
      path("checkout", "preview"),
      Some(sessionToken),
      json(CheckoutPreviewRequest(source, currency, deliveryChoice, promoCode))
    )

  override def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): CheckoutConfirmation < (Async & Abort[StorefrontError]) =
    http.call[CheckoutConfirmation]("POST", path("checkout"), Some(sessionToken), json(cmd))

  override def listMyOrders(sessionToken: SessionToken): List[OrderView] < (Async & Abort[StorefrontError]) =
    http.call[List[OrderView]]("GET", path("me", "orders"), Some(sessionToken))

  // ── Self-service & artwork ─────────────────────────────────────────────────

  /** Calls `rest` under the order `access` names: `/me/orders/{id}/…`, or `/order-link/…` with the link's secret in
    * the `X-Order-Key` header (never in the URL).
    */
  private def onOrder[A: Schema](
      method: String,
      sessionToken: SessionToken,
      access: OrderAccess,
      rest: Seq[String],
      body: Option[RequestBody] = None
  )(using Frame): A < (Async & Abort[StorefrontError]) =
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

  override def getOrder(sessionToken: SessionToken, access: OrderAccess): OrderView < (Async & Abort[StorefrontError]) =
    onOrder[OrderView]("GET", sessionToken, access, Nil)

  override def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): OrderView < (Async & Abort[StorefrontError]) =
    onOrder[OrderView]("POST", sessionToken, OrderAccess.Link(key), Seq("claim"))

  override def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): CustomerView < (Async & Abort[StorefrontError]) =
    http.call[CustomerView](
      "PUT",
      path("me", "addresses"),
      Some(sessionToken),
      json(UpdateAddressesRequest(billingAddress, shippingAddresses, defaultShippingIndex))
    )

  override def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): PaymentInstructions < (Async & Abort[StorefrontError]) =
    onOrder[PaymentInstructions]("GET", sessionToken, access, Seq("payment-instructions"))

  override def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int],
      payload: ArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError]) =
    http.call[ArtworkSubmissionView](
      "POST",
      path("artwork", "drafts"),
      Some(sessionToken),
      json(DraftArtworkRequest(componentKey, expectedTrimSize, expectedPageCount, payload))
    )

  override def deleteDraftArtwork(
      sessionToken: SessionToken,
      artworkId: ArtworkId
  ): Unit < (Async & Abort[StorefrontError]) =
    http.callUnit("DELETE", path("artwork", "drafts", seg(artworkId.value)), Some(sessionToken))

  override def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): List[ArtworkSubmissionView] < (Async & Abort[StorefrontError]) =
    onOrder[List[ArtworkSubmissionView]]("GET", sessionToken, access, Seq("artwork"))

  override def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError]) =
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
  ): OrderView < (Async & Abort[StorefrontError]) =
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
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError]) =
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
  ): UploadTicket < (Async & Abort[StorefrontError]) =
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
  ): UploadProgress < (Async & Abort[StorefrontError]) =
    StagedUploadCalls.collectPart(body).mapAbort(StorefrontError.ArtworkFailure(_)).map { bytes =>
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

  override def listMyDesigns(sessionToken: SessionToken): List[DesignSummary] < (Async & Abort[StorefrontError]) =
    http.call[List[DesignSummary]]("GET", path("designs"), Some(sessionToken))

  override def getDesign(sessionToken: SessionToken, id: DesignId): DesignProject < (Async & Abort[StorefrontError]) =
    http.call[DesignProject]("GET", path("designs", seg(id.value)), Some(sessionToken))

  override def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): DesignProject < (Async & Abort[StorefrontError]) =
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
  ): DesignProject < (Async & Abort[StorefrontError]) =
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
  ): DesignProject < (Async & Abort[StorefrontError]) =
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
  ): DesignProject < (Async & Abort[StorefrontError]) =
    http.call[DesignProject](
      "POST",
      path("designs", seg(id.value), "duplicate"),
      Some(sessionToken),
      json(DuplicateDesignRequest(name))
    )

  override def deleteDesign(sessionToken: SessionToken, id: DesignId): Unit < (Async & Abort[StorefrontError]) =
    http.callUnit("DELETE", path("designs", seg(id.value)), Some(sessionToken))

  override def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): Map[Sha256Digest, DesignAssetRecord] < (Async & Abort[StorefrontError]) =
    if sha256s.isEmpty then Map.empty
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
  ): DesignAssetRecord < (Async & Abort[StorefrontError]) =
    http.call[DesignAssetRecord](
      "POST",
      path("designs", "assets"),
      Some(sessionToken),
      json(RegisterDesignAssetRequest(uploadId, pixelWidth, pixelHeight))
    )

  override def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): (DesignAssetRecord, BlobContent) < (Async & Abort[StorefrontError]) =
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
