package mpbuilder.ui.port

import kyo.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*

/** Pure Kyo client port for the Storefront UI.
  *
  * Completely decoupled from the transport layer:
  *   - Static / backend-less frontend wires `StorefrontClient.fromFacade(...)` backed by `SampleShowcaseRuntime`
  *   - Future REST / GraphQL / Kyo UI server-push integrations simply provide another `StorefrontClient`
  */
trait StorefrontClient:

  // ── Catalog & Product Builder ──────────────────────────────────────────────

  def getCatalog: ProductCatalog < Async
  def listShowcaseListings: List[ShowcaseListing] < Async
  def getExchangeRate(from: Currency, to: Currency): ExchangeRateQuote < (Abort[StorefrontError] & Async)

  def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId] = Set.empty,
  ): List[Finish] < (Abort[StorefrontError] & Async)

  def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
  ): Map[FinishType, BigDecimal] < (Abort[StorefrontError] & Async)

  def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None,
      lang: Language = Language.En,
  ): ProductBuilderQuoteResult < (Abort[StorefrontError] & Async)

  def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      specsOverride: Option[ProductSpecs] = None,
      sessionToken: Option[SessionToken] = None,
      lang: Language = Language.En,
  ): ProductBuilderQuoteResult < (Abort[StorefrontError] & Async)

  def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None,
  ): PriceMatrix < (Abort[StorefrontError] & Async)

  // ── Authentication & Session ───────────────────────────────────────────────

  def startSession: AuthSession < Async

  def currentSession(sessionToken: SessionToken): ShopperSession < (Abort[StorefrontError] & Async)

  def loginWithPassword(
      currentToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString,
  ): SignedIn < (Abort[StorefrontError] & Async)

  def requestCustomerOtp(
      identifier: LoginIdentifier,
  ): OtpChallengeView < (Abort[StorefrontError] & Async)

  def verifyOtp(
      currentToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode,
  ): SignedIn < (Abort[StorefrontError] & Async)

  def currentCustomer(
      sessionToken: SessionToken,
  ): CustomerView < (Abort[StorefrontError] & Async)

  def logout(sessionToken: SessionToken): AuthSession < Async

  /** Optional demo-only OTP lookup so the static showcase UI can display the generated 6-digit code.
    * Real REST/GraphQL/server implementations always return `None`.
    */
  def demoOtpCode(challengeId: OtpChallengeId): Option[OtpCode] < Async = None

  // ── Shopping Cart ──────────────────────────────────────────────────────────

  def createCart(
      sessionToken: SessionToken,
      cartId: CartId,
      currency: Currency,
  ): CartView < (Abort[StorefrontError] & Async)

  def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cartId: CartId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      copies: Quantity = Quantity.one,
      artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
      productionNote: Option[String] = None,
  ): CartView < (Abort[StorefrontError] & Async)

  def updateCartLineProductionNote(
      sessionToken: SessionToken,
      cartId: CartId,
      lineId: OrderLineId,
      note: Option[String],
  ): CartView < (Abort[StorefrontError] & Async)

  def updateMyOrderLineProductionNote(
      sessionToken: SessionToken,
      orderId: OrderId,
      lineId: OrderLineId,
      note: Option[String],
  ): OrderView < (Abort[StorefrontError] & Async)

  def updateCartLineCopies(
      sessionToken: SessionToken,
      cartId: CartId,
      lineId: OrderLineId,
      copies: Quantity,
  ): CartView < (Abort[StorefrontError] & Async)

  def removeCartLine(
      sessionToken: SessionToken,
      cartId: CartId,
      lineId: OrderLineId,
  ): CartView < (Abort[StorefrontError] & Async)

  def clearCart(sessionToken: SessionToken, cartId: CartId): CartView < (Abort[StorefrontError] & Async)

  def applyCartPromo(
      sessionToken: SessionToken,
      cartId: CartId,
      promoCode: String,
  ): CartView < (Abort[StorefrontError] & Async)

  def removeCartPromo(sessionToken: SessionToken, cartId: CartId): CartView < (Abort[StorefrontError] & Async)

  def getCart(sessionToken: SessionToken, cartId: CartId): CartView < (Abort[StorefrontError] & Async)

  // ── Checkout & Order History ───────────────────────────────────────────────

  def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String] = None,
  ): CheckoutOptionsView < (Abort[StorefrontError] & Async)

  def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String] = None,
  ): CheckoutPreview < (Abort[StorefrontError] & Async)

  def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd,
  ): CheckoutConfirmation < (Abort[StorefrontError] & Async)

  def listMyOrders(
      sessionToken: SessionToken,
  ): List[OrderView] < (Abort[StorefrontError] & Async)

  // ── Customer Self-Service & Artwork Management ─────────────────────────────

  def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int],
  ): CustomerView < (Abort[StorefrontError] & Async)

  def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      orderId: OrderId,
  ): PaymentInstructions < (Abort[StorefrontError] & Async)

  def listOrderArtworks(
      sessionToken: SessionToken,
      orderId: OrderId,
  ): List[mpbuilder.artwork.ArtworkSubmissionView] < (Abort[StorefrontError] & Async)

  def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrim: Dimension2D,
      expectedPages: Option[Int],
      payload: ArtworkUploadPayload,
  ): mpbuilder.artwork.ArtworkSubmissionView < (Abort[StorefrontError] & Async)

  def deleteDraftArtwork(
      sessionToken: SessionToken,
      artworkId: ArtworkId,
  ): Unit < (Abort[StorefrontError] & Async)

  def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload,
  ): mpbuilder.artwork.ArtworkSubmissionView < (Abort[StorefrontError] & Async)

  def reuploadOrderArtworkPayload(
      sessionToken: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload,
  ): mpbuilder.artwork.ArtworkSubmissionView < (Abort[StorefrontError] & Async)

  def reuploadOrderArtwork(
      sessionToken: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      fileName: NonEmptyString,
      resolutionDpi: Int = 300,
      bleedMm: Int = 3,
      colorSpace: mpbuilder.artwork.ColorSpace = mpbuilder.artwork.ColorSpace.CMYK,
  ): mpbuilder.artwork.ArtworkSubmissionView < (Abort[StorefrontError] & Async)

object StorefrontClient:

  /** Exposes a (Kyo) `StorefrontFacade` — in-memory or HTTP-backed — as the UI's `StorefrontClient` port. */
  def fromFacade(
      facade: StorefrontFacade,
      demoOtpLookup: OtpChallengeId => Option[OtpCode] < Async = _ => None,
  ): StorefrontClient = new StorefrontClient:



    override def getCatalog: ProductCatalog < Async =
      facade.getCatalog

    override def listShowcaseListings: List[ShowcaseListing] < Async =
      facade.listShowcaseListings

    override def getExchangeRate(from: Currency, to: Currency): ExchangeRateQuote < (Abort[StorefrontError] & Async) =
      facade.getExchangeRate(from, to)

    override def compatibleFinishes(
        categoryId: CategoryId,
        componentKey: ComponentKey,
        materialId: MaterialId,
        printingMethodId: Option[PrintingMethodId],
        alreadySelectedFinishIds: Set[FinishId],
    ): List[Finish] < (Abort[StorefrontError] & Async) =
      facade.compatibleFinishes(categoryId, componentKey, materialId, printingMethodId, alreadySelectedFinishIds)

    override def finishParameterLimits(
        categoryId: CategoryId,
        componentKey: ComponentKey,
        materialId: MaterialId,
        printingMethodId: Option[PrintingMethodId],
    ): Map[FinishType, BigDecimal] < (Abort[StorefrontError] & Async) =
      facade.finishParameterLimits(categoryId, componentKey, materialId, printingMethodId)

    override def configureAndQuote(
        cmd: ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        sessionToken: Option[SessionToken],
        promoCode: Option[String],
        lang: Language,
    ): ProductBuilderQuoteResult < (Abort[StorefrontError] & Async) =
      facade.configureAndQuote(cmd, currency, speed, sessionToken, promoCode, lang)

    override def pricePreset(
        categoryId: CategoryId,
        presetId: PresetId,
        currency: Currency,
        speed: ManufacturingSpeed,
        specsOverride: Option[ProductSpecs],
        sessionToken: Option[SessionToken],
        lang: Language,
    ): ProductBuilderQuoteResult < (Abort[StorefrontError] & Async) =
      facade.pricePreset(categoryId, presetId, currency, speed, specsOverride, sessionToken, lang)

    override def quotePriceMatrix(
        cmd: ConfigureProductCmd,
        quantities: List[Quantity],
        currency: Currency,
        sessionToken: Option[SessionToken],
        promoCode: Option[String],
    ): PriceMatrix < (Abort[StorefrontError] & Async) =
      facade.quotePriceMatrix(cmd, quantities, currency, sessionToken, promoCode)

    override def startSession: AuthSession < Async =
      facade.startSession

    override def currentSession(sessionToken: SessionToken): ShopperSession < (Abort[StorefrontError] & Async) =
      facade.currentSession(sessionToken)

    override def loginWithPassword(
        currentToken: SessionToken,
        email: EmailAddress,
        rawPassword: NonEmptyString,
    ): SignedIn < (Abort[StorefrontError] & Async) =
      facade.loginWithPassword(currentToken, email, rawPassword)

    override def requestCustomerOtp(
        identifier: LoginIdentifier,
    ): OtpChallengeView < (Abort[StorefrontError] & Async) =
      facade.requestCustomerOtp(identifier)

    override def verifyOtp(
        currentToken: SessionToken,
        challengeId: OtpChallengeId,
        code: OtpCode,
    ): SignedIn < (Abort[StorefrontError] & Async) =
      facade.verifyOtp(currentToken, challengeId, code)

    override def currentCustomer(
        sessionToken: SessionToken,
    ): CustomerView < (Abort[StorefrontError] & Async) =
      facade.currentCustomer(sessionToken)

    override def logout(sessionToken: SessionToken): AuthSession < Async =
      facade.logout(sessionToken)

    override def demoOtpCode(challengeId: OtpChallengeId): Option[OtpCode] < Async =
      locally(demoOtpLookup(challengeId))

    override def createCart(
        sessionToken: SessionToken,
        cartId: CartId,
        currency: Currency,
    ): CartView < (Abort[StorefrontError] & Async) =
      facade.createCart(sessionToken, cartId, currency)

    override def addConfiguredProductToCart(
        sessionToken: SessionToken,
        cartId: CartId,
        cmd: ConfigureProductCmd,
        currency: Currency,
        speed: ManufacturingSpeed,
        copies: Quantity,
        artworkIds: Map[ComponentKey, ArtworkId],
        productionNote: Option[String],
    ): CartView < (Abort[StorefrontError] & Async) =
      facade.addConfiguredProductToCart(sessionToken, cartId, cmd, currency, speed, copies, artworkIds, productionNote)

    override def updateCartLineProductionNote(
        sessionToken: SessionToken,
        cartId: CartId,
        lineId: OrderLineId,
        note: Option[String],
    ): CartView < (Abort[StorefrontError] & Async) =
      facade.updateCartLineProductionNote(sessionToken, cartId, lineId, note)

    override def updateMyOrderLineProductionNote(
        sessionToken: SessionToken,
        orderId: OrderId,
        lineId: OrderLineId,
        note: Option[String],
    ): OrderView < (Abort[StorefrontError] & Async) =
      facade.updateMyOrderLineProductionNote(sessionToken, orderId, lineId, note)

    override def updateCartLineCopies(
        sessionToken: SessionToken,
        cartId: CartId,
        lineId: OrderLineId,
        copies: Quantity,
    ): CartView < (Abort[StorefrontError] & Async) =
      facade.updateCartLineCopies(sessionToken, cartId, lineId, copies)

    override def removeCartLine(
        sessionToken: SessionToken,
        cartId: CartId,
        lineId: OrderLineId,
    ): CartView < (Abort[StorefrontError] & Async) =
      facade.removeCartLine(sessionToken, cartId, lineId)

    override def clearCart(sessionToken: SessionToken, cartId: CartId): CartView < (Abort[StorefrontError] & Async) =
      facade.clearCart(sessionToken, cartId)

    override def applyCartPromo(
        sessionToken: SessionToken,
        cartId: CartId,
        promoCode: String,
    ): CartView < (Abort[StorefrontError] & Async) =
      facade.applyCartPromo(sessionToken, cartId, promoCode)

    override def removeCartPromo(sessionToken: SessionToken, cartId: CartId): CartView < (Abort[StorefrontError] & Async) =
      facade.removeCartPromo(sessionToken, cartId)

    override def getCart(sessionToken: SessionToken, cartId: CartId): CartView < (Abort[StorefrontError] & Async) =
      facade.getCart(sessionToken, cartId)

    override def getCheckoutOptions(
        sessionToken: SessionToken,
        source: CheckoutSource,
        currency: Currency,
        promoCode: Option[String],
    ): CheckoutOptionsView < (Abort[StorefrontError] & Async) =
      facade.getCheckoutOptions(sessionToken, source, currency, promoCode)

    override def previewCheckout(
        sessionToken: SessionToken,
        source: CheckoutSource,
        currency: Currency,
        deliveryChoice: Option[DeliveryOptionChoice],
        promoCode: Option[String],
    ): CheckoutPreview < (Abort[StorefrontError] & Async) =
      facade.previewCheckout(sessionToken, source, currency, deliveryChoice, promoCode)

    override def submitCheckout(
        sessionToken: SessionToken,
        cmd: SubmitCheckoutCmd,
    ): CheckoutConfirmation < (Abort[StorefrontError] & Async) =
      facade.submitCheckout(sessionToken, cmd)

    override def listMyOrders(
        sessionToken: SessionToken,
    ): List[OrderView] < (Abort[StorefrontError] & Async) =
      facade.listMyOrders(sessionToken)

    override def updateMyAddresses(
        sessionToken: SessionToken,
        billingAddress: Address,
        shippingAddresses: List[Address],
        defaultShippingIndex: Option[Int],
    ): CustomerView < (Abort[StorefrontError] & Async) =
      facade.updateMyAddresses(sessionToken, billingAddress, shippingAddresses, defaultShippingIndex)

    override def getOrderPaymentInstructions(
        sessionToken: SessionToken,
        orderId: OrderId,
    ): PaymentInstructions < (Abort[StorefrontError] & Async) =
      facade.getOrderPaymentInstructions(sessionToken, orderId)

    override def listOrderArtworks(
        sessionToken: SessionToken,
        orderId: OrderId,
    ): List[mpbuilder.artwork.ArtworkSubmissionView] < (Abort[StorefrontError] & Async) =
      facade.listOrderArtworks(sessionToken, orderId)

    override def uploadDraftArtwork(
        sessionToken: SessionToken,
        componentKey: ComponentKey,
        expectedTrim: Dimension2D,
        expectedPages: Option[Int],
        payload: ArtworkUploadPayload,
    ): mpbuilder.artwork.ArtworkSubmissionView < (Abort[StorefrontError] & Async) =
      facade.uploadDraftArtwork(sessionToken, componentKey, expectedTrim, expectedPages, payload)

    override def deleteDraftArtwork(
        sessionToken: SessionToken,
        artworkId: ArtworkId,
    ): Unit < (Abort[StorefrontError] & Async) =
      facade.deleteDraftArtwork(sessionToken, artworkId)

    override def uploadOrderLineArtwork(
        sessionToken: SessionToken,
        orderId: OrderId,
        lineIndex: Int,
        componentKey: ComponentKey,
        payload: ArtworkUploadPayload,
    ): mpbuilder.artwork.ArtworkSubmissionView < (Abort[StorefrontError] & Async) =
      facade.uploadOrderLineArtwork(sessionToken, orderId, lineIndex, componentKey, payload)

    override def reuploadOrderArtworkPayload(
        sessionToken: SessionToken,
        orderId: OrderId,
        artworkId: ArtworkId,
        payload: ArtworkUploadPayload,
    ): mpbuilder.artwork.ArtworkSubmissionView < (Abort[StorefrontError] & Async) =
      facade.reuploadOrderArtworkPayload(sessionToken, orderId, artworkId, payload)

    override def reuploadOrderArtwork(
        sessionToken: SessionToken,
        orderId: OrderId,
        artworkId: ArtworkId,
        fileName: NonEmptyString,
        resolutionDpi: Int,
        bleedMm: Int,
        colorSpace: mpbuilder.artwork.ColorSpace,
    ): mpbuilder.artwork.ArtworkSubmissionView < (Abort[StorefrontError] & Async) =
      facade.reuploadOrderArtwork(sessionToken, orderId, artworkId, fileName, resolutionDpi, bleedMm, colorSpace)
