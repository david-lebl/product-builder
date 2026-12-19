package mpbuilder.ui.files

import mpbuilder.artwork.{ArtworkSubmissionView, PartNumber, UploadId, UploadProgress, UploadPurpose, UploadTicket}
import mpbuilder.catalog.*
import mpbuilder.customers.{CustomerView, RegisteredCompany}
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*

import scala.concurrent.Future
import scala.util.Try

/** Asynchronous (Scala.js) mirror of [[StorefrontFacade]].
  *
  * Every method preserves the exact name, parameter names, types, and default arguments of [[StorefrontFacade]],
  * returning `Future[A]` (for infallible operations) or `Future[Either[StorefrontError, A]]`.
  */
trait StorefrontClient:

  // ── Catalog & Product Builder ──────────────────────────────────────────────

  def getCatalog: Future[ProductCatalog]
  def listShowcaseListings: Future[List[ShowcaseListing]]
  def getExchangeRate(from: Currency, to: Currency): Future[Either[StorefrontError, ExchangeRateQuote]]

  def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId] = Set.empty
  ): Future[Either[StorefrontError, List[Finish]]]

  def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): Future[Either[StorefrontError, Map[FinishType, BigDecimal]]]

  def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None,
      lang: Language = Language.En
  ): Future[Either[StorefrontError, ProductBuilderQuoteResult]]

  def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      specsOverride: Option[ProductSpecs] = None,
      sessionToken: Option[SessionToken] = None,
      lang: Language = Language.En
  ): Future[Either[StorefrontError, ProductBuilderQuoteResult]]

  def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None
  ): Future[Either[StorefrontError, PriceMatrix]]

  // ── Authentication & Session ───────────────────────────────────────────────

  def startSession: Future[ShopperSession]

  def currentSession(sessionToken: SessionToken): Future[Either[StorefrontError, ShopperSession]]

  def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): Future[Either[StorefrontError, SignedIn]]

  def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): Future[Either[StorefrontError, OtpChallengeView]]

  def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): Future[Either[StorefrontError, SignedIn]]

  def logout(sessionToken: SessionToken): Future[ShopperSession]

  // ── Company Registry (ARES) ────────────────────────────────────────────────

  def lookupCompany(sessionToken: SessionToken, query: String): Future[Either[StorefrontError, RegisteredCompany]]

  // ── Shopping Cart ──────────────────────────────────────────────────────────

  def getCart(sessionToken: SessionToken): Future[Either[StorefrontError, Option[CartView]]]

  def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      copies: Quantity = Quantity.one,
      artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
      productionNote: Option[String] = None
  ): Future[Either[StorefrontError, CartView]]

  def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): Future[Either[StorefrontError, CartLineConfiguration]]

  def updateCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
      productionNote: Option[String] = None
  ): Future[Either[StorefrontError, CartView]]

  def updateCartLineCopies(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      copies: Quantity
  ): Future[Either[StorefrontError, CartView]]

  def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): Future[Either[StorefrontError, Option[CartView]]]

  def clearCart(sessionToken: SessionToken): Future[Either[StorefrontError, Unit]]
  def applyCartPromo(sessionToken: SessionToken, promoCode: String): Future[Either[StorefrontError, CartView]]
  def removeCartPromo(sessionToken: SessionToken): Future[Either[StorefrontError, Option[CartView]]]

  // ── Checkout & Order History ───────────────────────────────────────────────

  def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String] = None
  ): Future[Either[StorefrontError, CheckoutOptionsView]]

  def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String] = None
  ): Future[Either[StorefrontError, CheckoutPreview]]

  def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): Future[Either[StorefrontError, CheckoutConfirmation]]

  def listMyOrders(sessionToken: SessionToken): Future[Either[StorefrontError, List[OrderView]]]

  // ── Customer Self-Service (Addresses) ──────────────────────────────────────

  def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): Future[Either[StorefrontError, CustomerView]]

  // ── Order Self-Service ─────────────────────────────────────────────────────

  def getOrder(sessionToken: SessionToken, access: OrderAccess): Future[Either[StorefrontError, OrderView]]

  def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): Future[Either[StorefrontError, OrderView]]

  def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): Future[Either[StorefrontError, PaymentInstructions]]

  def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): Future[Either[StorefrontError, UploadTicket]]

  def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): Future[Either[StorefrontError, UploadProgress]]

  def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int] = None,
      payload: ArtworkUploadPayload
  ): Future[Either[StorefrontError, ArtworkSubmissionView]]

  def deleteDraftArtwork(sessionToken: SessionToken, artworkId: ArtworkId): Future[Either[StorefrontError, Unit]]

  def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): Future[Either[StorefrontError, List[ArtworkSubmissionView]]]

  def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): Future[Either[StorefrontError, ArtworkSubmissionView]]

  def updateOrderLineProductionNote(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineId: OrderLineId,
      note: Option[String]
  ): Future[Either[StorefrontError, OrderView]]

  def reuploadOrderArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): Future[Either[StorefrontError, ArtworkSubmissionView]]

  // ── Design Studio ──────────────────────────────────────────────────────────

  def listMyDesigns(sessionToken: SessionToken): Future[Either[StorefrontError, List[DesignSummary]]]

  def getDesign(sessionToken: SessionToken, id: DesignId): Future[Either[StorefrontError, DesignProject]]

  def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): Future[Either[StorefrontError, DesignProject]]

  def saveDesign(
      sessionToken: SessionToken,
      id: DesignId,
      expectedRevision: Long,
      name: String,
      document: DesignDocument
  ): Future[Either[StorefrontError, DesignProject]]

  def renameDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): Future[Either[StorefrontError, DesignProject]]

  def duplicateDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): Future[Either[StorefrontError, DesignProject]]

  def deleteDesign(sessionToken: SessionToken, id: DesignId): Future[Either[StorefrontError, Unit]]

  def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): Future[Either[StorefrontError, Map[Sha256Digest, DesignAssetRecord]]]

  def registerDesignAsset(
      sessionToken: SessionToken,
      uploadId: UploadId,
      pixelWidth: Int,
      pixelHeight: Int
  ): Future[Either[StorefrontError, DesignAssetRecord]]

  def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): Future[Either[StorefrontError, (DesignAssetRecord, BlobContent)]]

object StorefrontClient:

  /** Wraps a synchronous [[StorefrontFacade]] (e.g. the in-memory showcase) in [[StorefrontClient]], optionally
    * delegating `lookupCompany` to an asynchronous browser implementation such as `PlatformAresHttp.lookupAsync`.
    */
  def fromSync(
      facade: StorefrontFacade,
      lookupCompanyOverride: Option[String => Future[Either[StorefrontError, RegisteredCompany]]] = None
  ): StorefrontClient =
    new StorefrontClient:
      private inline def sync[A](inline body: A): Future[A] = Future.fromTry(Try(body))

      override def getCatalog: Future[ProductCatalog]              = sync(facade.getCatalog)
      override def listShowcaseListings: Future[List[ShowcaseListing]] = sync(facade.listShowcaseListings)
      override def getExchangeRate(from: Currency, to: Currency): Future[Either[StorefrontError, ExchangeRateQuote]] =
        sync(facade.getExchangeRate(from, to))

      override def compatibleFinishes(
          categoryId: CategoryId,
          componentKey: ComponentKey,
          materialId: MaterialId,
          printingMethodId: Option[PrintingMethodId],
          alreadySelectedFinishIds: Set[FinishId]
      ): Future[Either[StorefrontError, List[Finish]]] =
        sync(facade.compatibleFinishes(categoryId, componentKey, materialId, printingMethodId, alreadySelectedFinishIds))

      override def finishParameterLimits(
          categoryId: CategoryId,
          componentKey: ComponentKey,
          materialId: MaterialId,
          printingMethodId: Option[PrintingMethodId]
      ): Future[Either[StorefrontError, Map[FinishType, BigDecimal]]] =
        sync(facade.finishParameterLimits(categoryId, componentKey, materialId, printingMethodId))

      override def configureAndQuote(
          cmd: ConfigureProductCmd,
          currency: Currency,
          speed: ManufacturingSpeed,
          sessionToken: Option[SessionToken],
          promoCode: Option[String],
          lang: Language
      ): Future[Either[StorefrontError, ProductBuilderQuoteResult]] =
        sync(facade.configureAndQuote(cmd, currency, speed, sessionToken, promoCode, lang))

      override def pricePreset(
          categoryId: CategoryId,
          presetId: PresetId,
          currency: Currency,
          speed: ManufacturingSpeed,
          specsOverride: Option[ProductSpecs],
          sessionToken: Option[SessionToken],
          lang: Language
      ): Future[Either[StorefrontError, ProductBuilderQuoteResult]] =
        sync(facade.pricePreset(categoryId, presetId, currency, speed, specsOverride, sessionToken, lang))

      override def quotePriceMatrix(
          cmd: ConfigureProductCmd,
          quantities: List[Quantity],
          currency: Currency,
          sessionToken: Option[SessionToken],
          promoCode: Option[String]
      ): Future[Either[StorefrontError, PriceMatrix]] =
        sync(facade.quotePriceMatrix(cmd, quantities, currency, sessionToken, promoCode))

      override def startSession: Future[ShopperSession] = sync(facade.startSession)

      override def currentSession(sessionToken: SessionToken): Future[Either[StorefrontError, ShopperSession]] =
        sync(facade.currentSession(sessionToken))

      override def loginWithPassword(
          sessionToken: SessionToken,
          email: EmailAddress,
          rawPassword: NonEmptyString
      ): Future[Either[StorefrontError, SignedIn]] =
        sync(facade.loginWithPassword(sessionToken, email, rawPassword))

      override def requestCustomerOtp(
          identifier: LoginIdentifier,
          language: Language
      ): Future[Either[StorefrontError, OtpChallengeView]] =
        sync(facade.requestCustomerOtp(identifier, language))

      override def verifyOtp(
          sessionToken: SessionToken,
          challengeId: OtpChallengeId,
          code: OtpCode
      ): Future[Either[StorefrontError, SignedIn]] =
        sync(facade.verifyOtp(sessionToken, challengeId, code))

      override def logout(sessionToken: SessionToken): Future[ShopperSession] =
        sync(facade.logout(sessionToken))

      override def lookupCompany(
          sessionToken: SessionToken,
          query: String
      ): Future[Either[StorefrontError, RegisteredCompany]] =
        lookupCompanyOverride match
          case Some(fn) => fn(query)
          case None     => sync(facade.lookupCompany(sessionToken, query))

      override def getCart(sessionToken: SessionToken): Future[Either[StorefrontError, Option[CartView]]] =
        sync(facade.getCart(sessionToken))

      override def addConfiguredProductToCart(
          sessionToken: SessionToken,
          cmd: ConfigureProductCmd,
          currency: Currency,
          speed: ManufacturingSpeed,
          copies: Quantity,
          artworkIds: Map[ComponentKey, ArtworkId],
          productionNote: Option[String]
      ): Future[Either[StorefrontError, CartView]] =
        sync(facade.addConfiguredProductToCart(sessionToken, cmd, currency, speed, copies, artworkIds, productionNote))

      override def getCartLineConfiguration(
          sessionToken: SessionToken,
          lineId: OrderLineId
      ): Future[Either[StorefrontError, CartLineConfiguration]] =
        sync(facade.getCartLineConfiguration(sessionToken, lineId))

      override def updateCartLineConfiguration(
          sessionToken: SessionToken,
          lineId: OrderLineId,
          cmd: ConfigureProductCmd,
          currency: Currency,
          speed: ManufacturingSpeed,
          artworkIds: Map[ComponentKey, ArtworkId],
          productionNote: Option[String]
      ): Future[Either[StorefrontError, CartView]] =
        sync(facade.updateCartLineConfiguration(sessionToken, lineId, cmd, currency, speed, artworkIds, productionNote))

      override def updateCartLineCopies(
          sessionToken: SessionToken,
          lineId: OrderLineId,
          copies: Quantity
      ): Future[Either[StorefrontError, CartView]] =
        sync(facade.updateCartLineCopies(sessionToken, lineId, copies))

      override def removeCartLine(
          sessionToken: SessionToken,
          lineId: OrderLineId
      ): Future[Either[StorefrontError, Option[CartView]]] =
        sync(facade.removeCartLine(sessionToken, lineId))

      override def clearCart(sessionToken: SessionToken): Future[Either[StorefrontError, Unit]] =
        sync(facade.clearCart(sessionToken))

      override def applyCartPromo(
          sessionToken: SessionToken,
          promoCode: String
      ): Future[Either[StorefrontError, CartView]] =
        sync(facade.applyCartPromo(sessionToken, promoCode))

      override def removeCartPromo(sessionToken: SessionToken): Future[Either[StorefrontError, Option[CartView]]] =
        sync(facade.removeCartPromo(sessionToken))

      override def getCheckoutOptions(
          sessionToken: SessionToken,
          source: CheckoutSource,
          currency: Currency,
          promoCode: Option[String]
      ): Future[Either[StorefrontError, CheckoutOptionsView]] =
        sync(facade.getCheckoutOptions(sessionToken, source, currency, promoCode))

      override def previewCheckout(
          sessionToken: SessionToken,
          source: CheckoutSource,
          currency: Currency,
          deliveryChoice: Option[DeliveryOptionChoice],
          promoCode: Option[String]
      ): Future[Either[StorefrontError, CheckoutPreview]] =
        sync(facade.previewCheckout(sessionToken, source, currency, deliveryChoice, promoCode))

      override def submitCheckout(
          sessionToken: SessionToken,
          cmd: SubmitCheckoutCmd
      ): Future[Either[StorefrontError, CheckoutConfirmation]] =
        sync(facade.submitCheckout(sessionToken, cmd))

      override def listMyOrders(sessionToken: SessionToken): Future[Either[StorefrontError, List[OrderView]]] =
        sync(facade.listMyOrders(sessionToken))

      override def updateMyAddresses(
          sessionToken: SessionToken,
          billingAddress: Address,
          shippingAddresses: List[Address],
          defaultShippingIndex: Option[Int]
      ): Future[Either[StorefrontError, CustomerView]] =
        sync(facade.updateMyAddresses(sessionToken, billingAddress, shippingAddresses, defaultShippingIndex))

      override def getOrder(
          sessionToken: SessionToken,
          access: OrderAccess
      ): Future[Either[StorefrontError, OrderView]] =
        sync(facade.getOrder(sessionToken, access))

      override def linkGuestOrderToAccount(
          sessionToken: SessionToken,
          key: OrderAccessKey
      ): Future[Either[StorefrontError, OrderView]] =
        sync(facade.linkGuestOrderToAccount(sessionToken, key))

      override def getOrderPaymentInstructions(
          sessionToken: SessionToken,
          access: OrderAccess
      ): Future[Either[StorefrontError, PaymentInstructions]] =
        sync(facade.getOrderPaymentInstructions(sessionToken, access))

      override def beginUpload(
          sessionToken: SessionToken,
          purpose: UploadPurpose,
          fileName: NonEmptyString,
          size: ByteSize
      ): Future[Either[StorefrontError, UploadTicket]] =
        sync(facade.beginUpload(sessionToken, purpose, fileName, size))

      override def receiveUpload(
          sessionToken: SessionToken,
          uploadId: UploadId,
          part: PartNumber,
          body: ByteStream
      ): Future[Either[StorefrontError, UploadProgress]] =
        sync(facade.receiveUpload(sessionToken, uploadId, part, body))

      override def uploadDraftArtwork(
          sessionToken: SessionToken,
          componentKey: ComponentKey,
          expectedTrimSize: Dimension2D,
          expectedPageCount: Option[Int],
          payload: ArtworkUploadPayload
      ): Future[Either[StorefrontError, ArtworkSubmissionView]] =
        sync(facade.uploadDraftArtwork(sessionToken, componentKey, expectedTrimSize, expectedPageCount, payload))

      override def deleteDraftArtwork(
          sessionToken: SessionToken,
          artworkId: ArtworkId
      ): Future[Either[StorefrontError, Unit]] =
        sync(facade.deleteDraftArtwork(sessionToken, artworkId))

      override def listOrderArtworks(
          sessionToken: SessionToken,
          access: OrderAccess
      ): Future[Either[StorefrontError, List[ArtworkSubmissionView]]] =
        sync(facade.listOrderArtworks(sessionToken, access))

      override def uploadOrderLineArtwork(
          sessionToken: SessionToken,
          access: OrderAccess,
          lineIndex: Int,
          componentKey: ComponentKey,
          payload: ArtworkUploadPayload
      ): Future[Either[StorefrontError, ArtworkSubmissionView]] =
        sync(facade.uploadOrderLineArtwork(sessionToken, access, lineIndex, componentKey, payload))

      override def updateOrderLineProductionNote(
          sessionToken: SessionToken,
          access: OrderAccess,
          lineId: OrderLineId,
          note: Option[String]
      ): Future[Either[StorefrontError, OrderView]] =
        sync(facade.updateOrderLineProductionNote(sessionToken, access, lineId, note))

      override def reuploadOrderArtwork(
          sessionToken: SessionToken,
          access: OrderAccess,
          artworkId: ArtworkId,
          payload: ArtworkUploadPayload
      ): Future[Either[StorefrontError, ArtworkSubmissionView]] =
        sync(facade.reuploadOrderArtwork(sessionToken, access, artworkId, payload))

      override def listMyDesigns(sessionToken: SessionToken): Future[Either[StorefrontError, List[DesignSummary]]] =
        sync(facade.listMyDesigns(sessionToken))

      override def getDesign(sessionToken: SessionToken, id: DesignId): Future[Either[StorefrontError, DesignProject]] =
        sync(facade.getDesign(sessionToken, id))

      override def createDesign(
          sessionToken: SessionToken,
          id: DesignId,
          name: String,
          document: DesignDocument
      ): Future[Either[StorefrontError, DesignProject]] =
        sync(facade.createDesign(sessionToken, id, name, document))

      override def saveDesign(
          sessionToken: SessionToken,
          id: DesignId,
          expectedRevision: Long,
          name: String,
          document: DesignDocument
      ): Future[Either[StorefrontError, DesignProject]] =
        sync(facade.saveDesign(sessionToken, id, expectedRevision, name, document))

      override def renameDesign(
          sessionToken: SessionToken,
          id: DesignId,
          name: String
      ): Future[Either[StorefrontError, DesignProject]] =
        sync(facade.renameDesign(sessionToken, id, name))

      override def duplicateDesign(
          sessionToken: SessionToken,
          id: DesignId,
          name: String
      ): Future[Either[StorefrontError, DesignProject]] =
        sync(facade.duplicateDesign(sessionToken, id, name))

      override def deleteDesign(sessionToken: SessionToken, id: DesignId): Future[Either[StorefrontError, Unit]] =
        sync(facade.deleteDesign(sessionToken, id))

      override def checkDesignAssets(
          sessionToken: SessionToken,
          sha256s: List[Sha256Digest]
      ): Future[Either[StorefrontError, Map[Sha256Digest, DesignAssetRecord]]] =
        sync(facade.checkDesignAssets(sessionToken, sha256s))

      override def registerDesignAsset(
          sessionToken: SessionToken,
          uploadId: UploadId,
          pixelWidth: Int,
          pixelHeight: Int
      ): Future[Either[StorefrontError, DesignAssetRecord]] =
        sync(facade.registerDesignAsset(sessionToken, uploadId, pixelWidth, pixelHeight))

      override def openDesignAsset(
          sessionToken: SessionToken,
          assetId: AssetId
      ): Future[Either[StorefrontError, (DesignAssetRecord, BlobContent)]] =
        sync(facade.openDesignAsset(sessionToken, assetId))
