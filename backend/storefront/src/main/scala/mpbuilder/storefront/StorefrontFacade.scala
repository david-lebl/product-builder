package mpbuilder.storefront

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.manufacturing.ManufacturingService
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import kyo.*
import java.time.ZoneOffset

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
      alreadySelectedFinishIds: Set[FinishId] = Set.empty,
  ): List[Finish] < (Async & Abort[StorefrontError])

  def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
  ): Map[FinishType, BigDecimal] < (Async & Abort[StorefrontError])

  def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None,
      lang: Language = Language.En,
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError])

  def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      specsOverride: Option[ProductSpecs] = None,
      sessionToken: Option[SessionToken] = None,
      lang: Language = Language.En,
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError])

  def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken] = None,
      promoCode: Option[String] = None,
  ): PriceMatrix < (Async & Abort[StorefrontError])

  // ── Authentication & Session ───────────────────────────────────────────────

  /** Starts a guest session. Every storefront client holds exactly one session; signing in upgrades it. */
  def startSession: ShopperSession < Async

  /** The caller's session and account. Fails when the session expired or was revoked (the client starts a new one). */
  def currentSession(sessionToken: SessionToken): ShopperSession < (Async & Abort[StorefrontError])

  /** Signs the session in: issues a customer session, moves the guest's drafts to the customer and revokes the
    * previous session (so a token captured before sign-in stops working).
    */
  def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString,
  ): ShopperSession < (Async & Abort[StorefrontError])

  def requestCustomerOtp(identifier: LoginIdentifier): OtpChallengeView < (Async & Abort[StorefrontError])

  /** OTP variant of [[loginWithPassword]]. */
  def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode,
  ): ShopperSession < (Async & Abort[StorefrontError])

  /** Ends the session and returns a fresh guest session. */
  def logout(sessionToken: SessionToken): ShopperSession < Async

  // ── Shopping Cart ──────────────────────────────────────────────────────────

  def createCart(
      sessionToken: SessionToken,
      cartId: CartId,
      currency: Currency,
  ): CartView < (Async & Abort[StorefrontError])

  /** `artworkIds` must be drafts of the session's shopper, uploaded for the component they are attached to. */
  def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cartId: CartId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed = ManufacturingSpeed.Standard,
      copies: Quantity = Quantity.one,
      artworkIds: Map[ComponentKey, ArtworkId] = Map.empty,
      productionNote: Option[String] = None,
  ): CartView < (Async & Abort[StorefrontError])

  def updateCartLineCopies(cartId: CartId, lineId: OrderLineId, copies: Quantity): CartView < (Async & Abort[StorefrontError])

  /** Sets (or clears, with `None` / blank) a cart line's optional production instructions. */
  def updateCartLineProductionNote(
      cartId: CartId,
      lineId: OrderLineId,
      note: Option[String],
  ): CartView < (Async & Abort[StorefrontError])
  def removeCartLine(cartId: CartId, lineId: OrderLineId): CartView < (Async & Abort[StorefrontError])
  def clearCart(cartId: CartId): CartView < (Async & Abort[StorefrontError])

  def applyCartPromo(
      sessionToken: SessionToken,
      cartId: CartId,
      promoCode: String,
  ): CartView < (Async & Abort[StorefrontError])

  def removeCartPromo(cartId: CartId): CartView < (Async & Abort[StorefrontError])
  def getCart(cartId: CartId): CartView < (Async & Abort[StorefrontError])

  // ── Checkout & Order History ───────────────────────────────────────────────

  def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String] = None,
  ): CheckoutOptionsView < (Async & Abort[StorefrontError])

  def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String] = None,
  ): CheckoutPreview < (Async & Abort[StorefrontError])

  def submitCheckout(sessionToken: SessionToken, cmd: SubmitCheckoutCmd): CheckoutConfirmation < (Async & Abort[StorefrontError])

  def listMyOrders(sessionToken: SessionToken): List[OrderView] < (Async & Abort[StorefrontError])

  // ── Customer Self-Service (Addresses, Payment Re-view, Artwork Upload/Re-upload) ──

  def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int],
  ): CustomerView < (Async & Abort[StorefrontError])

  def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      orderId: OrderId,
  ): PaymentInstructions < (Async & Abort[StorefrontError])

  /** Uploads draft artwork owned by the session's shopper; signed-in B2B customers get the B2B storage limits. */
  def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int] = None,
      payload: ArtworkUploadPayload,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

  /** Discards one of the session shopper's drafts. */
  def deleteDraftArtwork(sessionToken: SessionToken, artworkId: ArtworkId): Unit < (Async & Abort[StorefrontError])

  def listOrderArtworks(
      sessionToken: SessionToken,
      orderId: OrderId,
  ): List[ArtworkSubmissionView] < (Async & Abort[StorefrontError])

  def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

  /** Customer edits the production instructions of one of their order lines (until the order is accepted). */
  def updateMyOrderLineProductionNote(
      sessionToken: SessionToken,
      orderId: OrderId,
      lineId: OrderLineId,
      note: Option[String],
  ): OrderView < (Async & Abort[StorefrontError])

  def reuploadOrderArtworkPayload(
      sessionToken: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

  def reuploadOrderArtwork(
      sessionToken: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      fileName: NonEmptyString,
      resolutionDpi: Int = 300,
      bleedMm: Int = 3,
      colorSpace: ColorSpace = ColorSpace.CMYK,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

final class StorefrontFacadeLive(
    catalogService: CatalogService,
    pricingService: PricingService,
    customerService: CustomerService,
    identityService: IdentityService,
    artworkService: ArtworkService,
    cartService: CartService,
    checkoutOptionsService: CheckoutOptionsService,
    orderService: OrderService,
    manufacturingService: ManufacturingService,
    idSequence: IdSequence,
    blobStorage: BlobStorage,
    currencyConversion: CurrencyConversionService = CurrencyConversionService.make(),
    storagePolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
) extends StorefrontFacade:

  override def getCatalog: ProductCatalog < Async =
    catalogService.getCatalog

  override def listShowcaseListings: List[ShowcaseListing] < Async =
    catalogService.getCatalog.map { cat =>
      cat.showcases.values.toList
        .filter(sc => sc.enabled && cat.categories.get(sc.categoryId).exists(_.enabled))
        .sortBy(_.sortOrder)
    }

  override def getExchangeRate(from: Currency, to: Currency): ExchangeRateQuote < (Async & Abort[StorefrontError]) =
    currencyConversion.getExchangeRate(from, to)

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId],
  ): List[Finish] < (Async & Abort[StorefrontError]) =
    catalogService
      .compatibleFinishes(categoryId, componentKey, materialId, printingMethodId, alreadySelectedFinishIds)
      .mapAbort(StorefrontError.CatalogFailure.apply)

  override def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
  ): Map[FinishType, BigDecimal] < (Async & Abort[StorefrontError]) =
    catalogService
      .finishParameterLimits(categoryId, componentKey, materialId, printingMethodId)
      .mapAbort(StorefrontError.CatalogFailure.apply)

  override def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      sessionToken: Option[SessionToken],
      promoCode: Option[String],
      lang: Language,
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError]) =
    resolveOptionalCustomer(sessionToken).map(quoteFor(_, cmd, currency, speed, promoCode, lang))

  /** Configures and prices `cmd` for `customerOpt` (B2B agreement prices) or a walk-in guest. */
  private def quoteFor(
      customerOpt: Option[CustomerView],
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      promoCode: Option[String] = None,
      lang: Language = Language.En,
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError]) =
    val pricingCurrency = if currency == Currency.EUR then Currency.CZK else currency
    for
      catalog      <- catalogService.getCatalog
      cfgRes       <- catalogService.configure(cmd).mapAbort(StorefrontError.CatalogFailure.apply)
      subject       = StorefrontTranslators.toPricingSubject(cfgRes.product, speed)
      effectiveQId <- nextQuoteId
      effectiveQ   <- pricingService
                        .quote(
                          PriceQuoteCmd(
                            quoteId = effectiveQId,
                            subject = subject,
                            currency = pricingCurrency,
                            customerId = customerOpt.map(_.id),
                            customerTier = customerOpt.map(_.tier),
                            customerSegment = customerOpt.map(_.segment),
                            promoCode = promoCode,
                          )
                        )
                        .mapAbort(StorefrontError.PricingFailure.apply)
      walkInQOpt   <- customerOpt match
                        case None => Kyo.lift(None)
                        case Some(_) =>
                          for
                            baseQId <- nextQuoteId
                            baseQ   <- pricingService
                                         .quote(
                                           PriceQuoteCmd(
                                             quoteId = baseQId,
                                             subject = subject,
                                             currency = pricingCurrency,
                                             promoCode = promoCode,
                                           )
                                         )
                                         .mapAbort(StorefrontError.PricingFailure.apply)
                          yield Some(baseQ)
      dualPricing   = buildDualPriceQuote(effectiveQ, walkInQOpt)
      speedOpts    <- evaluateSpeedOptions(cfgRes.product, pricingCurrency)
      localized     = ChargeFormatter.formatQuote(effectiveQ, catalog, lang)
      rawResult     = ProductBuilderQuoteResult(cfgRes, dualPricing, speedOpts, localized)
      converted    <- currencyConversion.convertQuoteResult(rawResult, currency)
    yield converted

  override def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed,
      specsOverride: Option[ProductSpecs],
      sessionToken: Option[SessionToken],
      lang: Language,
  ): ProductBuilderQuoteResult < (Async & Abort[StorefrontError]) =
    for
      cat    <- catalogService.getCategory(categoryId).mapAbort(StorefrontError.CatalogFailure.apply)
      preset <- (cat.presets.find(_.id == presetId)).orFail(StorefrontError.PresetNotFound(categoryId, presetId))
      seq    <- idSequence.next
      cmd     = StorefrontTranslators.presetToConfigureCmd(
                  configId = ConfigurationId.unsafe(s"cfg-${presetId.value}-$seq"),
                  categoryId = categoryId,
                  preset = preset,
                  specsOverride = specsOverride,
                )
      res    <- configureAndQuote(cmd, currency, speed, sessionToken, promoCode = None, lang = lang)
    yield res

  override def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken],
      promoCode: Option[String],
  ): PriceMatrix < (Async & Abort[StorefrontError]) =
    val pricingCurrency = if currency == Currency.EUR then Currency.CZK else currency
    val orderedSpeeds   = List(ManufacturingSpeed.Economy, ManufacturingSpeed.Standard, ManufacturingSpeed.Express)
    val sortedQtys =
      val raw = if quantities.nonEmpty then quantities else PriceMatrixTiers.forAnchor(cmd.specs.quantity.value)
      raw.distinctBy(_.value).sortBy(_.value).take(12)

    for
      customerOpt <- resolveOptionalCustomer(sessionToken)
      rawRows     <- Effects.traverse(sortedQtys) { qty =>
                       val qtyCmd = cmd.copy(specs = cmd.specs.copy(quantity = qty))
                       catalogService.configure(qtyCmd).either.flatMap {
                         case Left(_) => Kyo.lift(Option.empty[(PriceMatrixRow, BigDecimal)])
                         case Right(cfgRes) =>
                           val prod         = cfgRes.product
                           val materialIds  = prod.components.toList.map(_.material.id).toSet
                           val finishingOps = prod.components.toList.flatMap(_.finishes).flatMap(sf => StorefrontTranslators.toFinishingOperation(sf.finishType)).toSet
                           for
                             speedResults <- Effects.traverse(orderedSpeeds) { speed =>
                                               val subject = StorefrontTranslators.toPricingSubject(prod, speed)
                                               for
                                                 availRes <- manufacturingService
                                                               .checkSpeedAvailability(
                                                                 categoryId = prod.categoryId,
                                                                 speed = speed,
                                                                 quantity = prod.specs.quantity,
                                                                 componentCount = prod.components.size,
                                                                 materialIds = materialIds,
                                                                 finishingOps = finishingOps,
                                                               )
                                                               .either
                                                 qId      <- nextQuoteId
                                                 quote    <- pricingService
                                                               .quote(
                                                                 PriceQuoteCmd(
                                                                   quoteId = qId,
                                                                   subject = subject,
                                                                   currency = pricingCurrency,
                                                                   customerId = customerOpt.map(_.id),
                                                                   customerTier = customerOpt.map(_.tier),
                                                                   customerSegment = customerOpt.map(_.segment),
                                                                   promoCode = promoCode,
                                                                 )
                                                               )
                                                               .mapAbort(StorefrontError.PricingFailure.apply)
                                                 (avail, reason) = availRes match
                                                                     case Right(_)  => (true, None)
                                                                     case Left(err) => (false, Some(err.reason))
                                                 qDiv      = BigDecimal(qty.value.max(1))
                                                 unitNet   = Money(quote.netTotal.value / qDiv).rounded
                                                 unitGross = Money(quote.grossTotal.value / qDiv).rounded
                                               yield (
                                                 PriceMatrixCell(speed, avail, reason, quote.netTotal, quote.grossTotal, unitNet, unitGross),
                                                 quote.volumeMultiplier,
                                                 quote.netTotal.value / qDiv,
                                               )
                                             }
                           yield
                             val cells        = speedResults.map(_._1)
                             val stdEntry     = speedResults.find(_._1.speed == ManufacturingSpeed.Standard).orElse(speedResults.headOption)
                             val volMult      = stdEntry.map(_._2).getOrElse(BigDecimal(1))
                             val exactUnitNet = stdEntry.map(_._3).getOrElse(BigDecimal(0))
                             Some((PriceMatrixRow(qty, cells, volMult, savingsVsSmallestPercent = None), exactUnitNet))
                       }
                     }
      validRows    = rawRows.flatten
      baselineUnit = validRows.headOption.map(_._2).getOrElse(BigDecimal(0))
      rowsWithSav  = validRows.zipWithIndex.map { case ((row, exactUnit), idx) =>
                       val savOpt =
                         if idx > 0 && baselineUnit > BigDecimal(0) && exactUnit < baselineUnit then
                           val pct = ((baselineUnit - exactUnit) / baselineUnit * BigDecimal(100))
                             .setScale(0, BigDecimal.RoundingMode.HALF_UP)
                           Option.when(pct > BigDecimal(0))(pct)
                         else None
                       row.copy(savingsVsSmallestPercent = savOpt)
                     }
      rawMatrix    = PriceMatrix(pricingCurrency, orderedSpeeds, rowsWithSav)
      converted   <- currencyConversion.convertPriceMatrix(rawMatrix, currency)
    yield converted

  // ── Auth ───────────────────────────────────────────────────────────────────

  override def startSession: ShopperSession < Async =
    identityService.startGuestSession.map(ShopperSession(_, None))

  override def currentSession(sessionToken: SessionToken): ShopperSession < (Async & Abort[StorefrontError]) =
    resolve(sessionToken).map(_.toView)

  override def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString,
  ): ShopperSession < (Async & Abort[StorefrontError]) =
    upgradeSession(sessionToken)(identityService.loginWithPassword(email, rawPassword))

  override def requestCustomerOtp(identifier: LoginIdentifier): OtpChallengeView < (Async & Abort[StorefrontError]) =
    identityService.requestCustomerOtp(identifier).mapAbort(StorefrontError.IdentityFailure.apply)

  override def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode,
  ): ShopperSession < (Async & Abort[StorefrontError]) =
    upgradeSession(sessionToken)(identityService.verifyOtp(challengeId, code))

  override def logout(sessionToken: SessionToken): ShopperSession < Async =
    identityService.logout(sessionToken).andThen(startSession)

  /** Replaces the caller's session by the one `signIn` issues. A guest's drafts move to the signed-in customer. The
    * previous session is revoked last, so a failed sign-in leaves the caller's session (and drafts) untouched. An
    * expired previous session is not an error: there is simply nothing to carry over.
    */
  private def upgradeSession(previous: SessionToken)(
      signIn: AuthSession < (Async & Abort[IdentityError])
  ): ShopperSession < (Async & Abort[StorefrontError]) =
    for
      before   <- identityService.validateSession(previous).orNone
      session  <- signIn.mapAbort(StorefrontError.IdentityFailure.apply)
      customer <- loadCustomer(session)
      _        <- (before.flatMap(shopperOf), shopperOf(session)) match
                    case (Some(from @ Shopper.Guest(_)), Some(to)) => artworkService.transferDrafts(from, to).unit
                    case _                                         => Kyo.unit
      _        <- identityService.logout(previous)
    yield ShopperSession(session, customer)

  // ── Cart ───────────────────────────────────────────────────────────────────

  override def createCart(
      sessionToken: SessionToken,
      cartId: CartId,
      currency: Currency,
  ): CartView < (Async & Abort[StorefrontError]) =
    for
      ctx  <- resolve(sessionToken)
      cart <- cartService.createCart(cartId, currency, ctx.shopper.customerIdOpt).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  override def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cartId: CartId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      copies: Quantity,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String],
  ): CartView < (Async & Abort[StorefrontError]) =
    for
      ctx    <- resolve(sessionToken)
      _      <- verifyDraftOwnership(ctx.shopper, artworkIds)
      quoted <- quoteFor(ctx.customer, cmd, currency, speed)
      lineId <- nextLineId
      line    = StorefrontTranslators.toCartLine(
                  lineId = lineId,
                  product = quoted.configuration.product,
                  speed = speed,
                  quote = quoted.pricing.effectiveQuote,
                  copies = copies,
                  artworkIds = artworkIds,
                  productionNote = productionNote,
                )
      cart   <- cartService.addLine(cartId, line).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  override def updateCartLineProductionNote(
      cartId: CartId,
      lineId: OrderLineId,
      note: Option[String],
  ): CartView < (Async & Abort[StorefrontError]) =
    cartService.updateLineProductionNote(cartId, lineId, note).mapAbort(StorefrontError.OrderFailure.apply)

  override def updateCartLineCopies(cartId: CartId, lineId: OrderLineId, copies: Quantity): CartView < (Async & Abort[StorefrontError]) =
    cartService.updateLineCopies(cartId, lineId, copies).mapAbort(StorefrontError.OrderFailure.apply)

  override def removeCartLine(cartId: CartId, lineId: OrderLineId): CartView < (Async & Abort[StorefrontError]) =
    cartService.removeLine(cartId, lineId).mapAbort(StorefrontError.OrderFailure.apply)

  override def clearCart(cartId: CartId): CartView < (Async & Abort[StorefrontError]) =
    cartService.clearCart(cartId).mapAbort(StorefrontError.OrderFailure.apply)

  override def applyCartPromo(
      sessionToken: SessionToken,
      cartId: CartId,
      promoCode: String,
  ): CartView < (Async & Abort[StorefrontError]) =
    for
      ctx         <- resolve(sessionToken)
      cart        <- cartService.getCart(cartId).mapAbort(StorefrontError.OrderFailure.apply)
      _           <- Effects.failWhen(cart.lines.isEmpty)(StorefrontError.OrderFailure(OrderError.EmptyCart(cartId)))
      eval        <- evaluateCartPromo(promoCode, cart.lines, cart.currency, ctx.customer)
      snap         = AppliedPromoSnapshot(eval.codeId, eval.code, eval.discountNet, eval.freeDelivery)
      updated     <- cartService.applyPromo(cartId, snap).mapAbort(StorefrontError.OrderFailure.apply)
    yield updated

  override def removeCartPromo(cartId: CartId): CartView < (Async & Abort[StorefrontError]) =
    cartService.removePromo(cartId).mapAbort(StorefrontError.OrderFailure.apply)

  override def getCart(cartId: CartId): CartView < (Async & Abort[StorefrontError]) =
    cartService.getCart(cartId).mapAbort(StorefrontError.OrderFailure.apply)

  // ── Checkout & Order History ───────────────────────────────────────────────

  override def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String],
  ): CheckoutOptionsView < (Async & Abort[StorefrontError]) =
    for
      ctx                             <- resolve(sessionToken)
      customerOpt                      = ctx.customer
      loaded                          <- loadCheckoutLines(source, customerOpt, Kyo.lift(quickPreviewLineId))
      (lines, existingPromoOpt)        = loaded
      effectivePromoOpt               <- resolveEffectivePromo(promoCode, existingPromoOpt, lines, currency, customerOpt)
      itemsNet                         = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      totalWeight                      = aggregateWeights(lines)
      freeDelivery                     = effectivePromoOpt.exists(_.freeDelivery)
      deliveryOptions                 <- checkoutOptionsService.availableDeliveryOptions(currency, itemsNet, totalWeight, freeDelivery)
      (invoiceApproved, invoiceDueOpt) = invoiceEligibility(customerOpt)
      paymentOptions                  <- checkoutOptionsService.availablePaymentOptions(invoiceApproved)
      orderedShippings                 = customerOpt.fold(Nil) { c =>
                                           c.defaultShippingIndex match
                                             case Some(idx) if idx >= 0 && idx < c.shippingAddresses.size =>
                                               c.shippingAddresses(idx) :: c.shippingAddresses.patch(idx, Nil, 1)
                                             case _ => c.shippingAddresses
                                         }
      prefill                          = CheckoutPrefill(
                                           customer = customerOpt,
                                           billingAddress = customerOpt.map(_.billingAddress),
                                           shippingAddresses = orderedShippings,
                                           invoiceApproved = invoiceApproved,
                                           invoiceDueDays = invoiceDueOpt,
                                         )
    yield CheckoutOptionsView(prefill, deliveryOptions, paymentOptions)

  override def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String],
  ): CheckoutPreview < (Async & Abort[StorefrontError]) =
    for
      ctx                       <- resolve(sessionToken)
      customerOpt                = ctx.customer
      loaded                    <- loadCheckoutLines(source, customerOpt, Kyo.lift(quickPreviewLineId))
      (lines, existingPromoOpt)  = loaded
      effectivePromoOpt         <- resolveEffectivePromo(promoCode, existingPromoOpt, lines, currency, customerOpt)
      itemsNet                   = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      totalWeight                = aggregateWeights(lines)
      freeDelivery               = effectivePromoOpt.exists(_.freeDelivery)
      deliveryOpt               <- Effects.traverse(deliveryChoice) { choice =>
                                     checkoutOptionsService
                                       .resolveDelivery(choice, currency, itemsNet, totalWeight, freeDelivery)
                                       .mapAbort(StorefrontError.OrderFailure.apply)
                                   }
      promoDisc                  = effectivePromoOpt.map(_.discountNet).getOrElse(Money.zero).atMost(itemsNet).rounded
      discountedNet              = (itemsNet - promoDisc).rounded
      linesTax                   = computeLinesTax(lines, itemsNet, discountedNet)
      (shipNet, shipTax)         = deliveryOpt match
                                     case Some(DeliverySelection.Courier(_, _, feeNet, taxRate)) =>
                                       (feeNet.rounded, taxRate.taxOnNet(feeNet))
                                     case _ => (Money.zero, Money.zero)
      totalTax                   = (linesTax + shipTax).rounded
      grandGross                 = (discountedNet + shipNet + totalTax).rounded
    yield CheckoutPreview(
      lines = lines,
      currency = currency,
      itemsNetTotal = itemsNet,
      promoDiscountNet = promoDisc,
      appliedPromo = effectivePromoOpt,
      delivery = deliveryOpt,
      shippingNet = shipNet,
      taxTotal = totalTax,
      grandTotalGross = grandGross,
      totalWeightGrams = totalWeight,
    )

  override def submitCheckout(sessionToken: SessionToken, cmd: SubmitCheckoutCmd): CheckoutConfirmation < (Async & Abort[StorefrontError]) =
    for
      ctx                             <- resolve(sessionToken)
      customerOpt                      = ctx.customer
      loaded                          <- loadCheckoutLines(cmd.source, customerOpt, nextLineId)
      (lines, existingPromoOpt)        = loaded
      nonEmptyLines                   <- NonEmptyChunk.fromIterableOption(lines).orFail(
                                             cmd.source match
                                               case CheckoutSource.FromCart(cid) => StorefrontError.OrderFailure(OrderError.EmptyCart(cid))
                                               case _                            => StorefrontError.OrderFailure(OrderError.EmptyCart(CartId.unsafe("quick")))
                                           )
      currency                         = nonEmptyLines.head.price.currency
      effectivePromoOpt               <- resolveEffectivePromo(cmd.promoCode, existingPromoOpt, lines, currency, customerOpt)
      itemsNet                         = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      totalWeight                      = aggregateWeights(lines)
      freeDelivery                     = effectivePromoOpt.exists(_.freeDelivery)
      delivery                        <- checkoutOptionsService
                                           .resolveDelivery(cmd.deliveryChoice, currency, itemsNet, totalWeight, freeDelivery)
                                           .mapAbort(StorefrontError.OrderFailure.apply)
      (invoiceApproved, invoiceDueOpt) = invoiceEligibility(customerOpt)
      payOpts                         <- checkoutOptionsService.availablePaymentOptions(invoiceApproved)
      chosenPay                       <- (payOpts.find(_.method == cmd.paymentMethod)).orFail(StorefrontError.PaymentMethodNotAllowed(cmd.paymentMethod, "Unknown payment method"))
      _                               <- Effects.failUnless(chosenPay.available)(
                                             StorefrontError.PaymentMethodNotAllowed(
                                               cmd.paymentMethod,
                                               chosenPay.unavailableReason.getOrElse("Not available"),
                                             )
                                           )
      // Fail before placing the order: every attached artwork must still be an unclaimed draft of the caller.
      _                               <- cmd.source match
                                           case CheckoutSource.QuickSingleLine(item) => verifyDraftOwnership(ctx.shopper, item.artworkIds)
                                           case CheckoutSource.FromCart(_)           => verifyStillDrafts(lines.flatMap(_.artworkIds.values))
      orderId                         <- nextOrderId
      orderNumber                     <- nextOrderNumber
      orderCustomer                    = customerOpt.fold(cmd.customer)(c => cmd.customer.copy(customerId = Some(c.id), segment = c.segment))
      order                           <- orderService
                                           .placeOrder(
                                             PlaceOrderCmd(
                                               orderId = orderId,
                                               orderNumber = orderNumber,
                                               customer = orderCustomer,
                                               billingAddress = cmd.billingAddress,
                                               delivery = delivery,
                                               paymentMethod = cmd.paymentMethod,
                                               invoiceApproved = invoiceApproved,
                                               lines = nonEmptyLines.map(_.toOrderLine),
                                               customerNote = cmd.customerNote,
                                               appliedPromo = effectivePromoOpt,
                                             )
                                           )
                                           .mapAbort(StorefrontError.OrderFailure.apply)
      // Transfer any draft artworks attached during configuration to their permanent OrderLineRef owners
      _                               <- Kyo.foreachDiscard(nonEmptyLines.toList.zipWithIndex) { case (line, lineIdx) =>
                                           Kyo.foreachDiscard(line.artworkIds.values.toList) { artId =>
                                             artworkService
                                               .reassignOwner(artId, ArtworkOwner.OrderLineRef(order.id, lineIdx))
                                               .mapAbort(StorefrontError.ArtworkFailure.apply)
                                           }
                                         }
      _                               <- Kyo.foreachDiscard(effectivePromoOpt)(p =>
                                           pricingService.redeemPromoCode(p.codeId).mapAbort(StorefrontError.PricingFailure.apply)
                                         )
      _                               <- cmd.source match
                                           case CheckoutSource.FromCart(cartId) =>
                                             cartService.clearCart(cartId).mapAbort(StorefrontError.OrderFailure.apply).unit
                                           case CheckoutSource.QuickSingleLine(_) =>
                                             Kyo.unit
      instructions                    <- checkoutOptionsService.generatePaymentInstructions(
                                           orderNumber = order.orderNumber,
                                           method = cmd.paymentMethod,
                                           grandTotalGross = order.totals.grandTotalGross,
                                           currency = order.totals.currency,
                                           invoiceDueDays = invoiceDueOpt,
                                         )
    yield CheckoutConfirmation(order, instructions)

  override def listMyOrders(sessionToken: SessionToken): List[OrderView] < (Async & Abort[StorefrontError]) =
    for
      customer <- requireCustomer(sessionToken)
      orders   <- orderService.listOrdersByCustomer(customer.id)
    yield orders

  override def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int],
  ): CustomerView < (Async & Abort[StorefrontError]) =
    for
      customer <- requireCustomer(sessionToken)
      updated  <- customerService
                    .updateAddresses(
                      UpdateCustomerAddressesCmd(
                        id = customer.id,
                        billingAddress = billingAddress,
                        shippingAddresses = shippingAddresses,
                        defaultShippingIndex = defaultShippingIndex,
                        actor = CustomerActor.CustomerSelf(
                          customer.id,
                          NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
                        ),
                      )
                    )
                    .mapAbort(StorefrontError.CustomerFailure.apply)
    yield updated

  override def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      orderId: OrderId,
  ): PaymentInstructions < (Async & Abort[StorefrontError]) =
    for
      customer <- requireCustomer(sessionToken)
      order    <- loadOwnedOrder(customer.id, orderId)
      (_, dueOpt) = invoiceEligibility(Some(customer))
      instr    <- checkoutOptionsService.generatePaymentInstructions(
                    orderNumber = order.orderNumber,
                    method = order.payment.method,
                    grandTotalGross = order.totals.grandTotalGross,
                    currency = order.totals.currency,
                    invoiceDueDays = dueOpt,
                  )
    yield instr

  override def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int],
      payload: ArtworkUploadPayload,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError]) =
    val trimSize = payload.trimSizeOverride.getOrElse(expectedTrimSize)
    val pageCnt  = payload.pageCount.orElse(expectedPageCount).getOrElse(1)
    val req      = buildPreflightRequirement(expectedTrimSize, expectedPageCount, orderedBleed = None)
    for
      ctx   <- resolve(sessionToken)
      artId <- nextArtworkId
      key    = s"drafts/${artId.value}-${sanitizeFileSegment(payload.fileName.value)}"
      file  <- assetFile(key, payload, limitsFor(ctx.customer))
      view  <- cleanupOnFailure(key)(artworkService
                 .upload(
                   UploadArtworkCmd(
                     artworkId = artId,
                     owner = ArtworkOwner.Draft(ctx.shopper),
                     componentKey = componentKey,
                     file = file,
                     extractedSpecs = ExtractedFileSpecs(
                       resolutionDpi = payload.resolutionDpi,
                       trimSize = trimSize,
                       bleed = NonNegativeMm.unsafe(payload.bleedMm.max(0)),
                       colorSpace = payload.colorSpace,
                       pageCount = pageCnt,
                       fontsEmbedded = payload.fontsEmbedded,
                       hasUnflattenedTransparency = payload.hasUnflattenedTransparency,
                     ),
                     requirement = Some(req),
                   )
                 )
                 .mapAbort(StorefrontError.ArtworkFailure.apply))
    yield view

  override def deleteDraftArtwork(sessionToken: SessionToken, artworkId: ArtworkId): Unit < (Async & Abort[StorefrontError]) =
    for
      ctx      <- resolve(sessionToken)
      existing <- artworkService.getById(artworkId).orNone
      _        <- Effects.failUnless(existing.exists(_.owner == ArtworkOwner.Draft(ctx.shopper)))(StorefrontError.DraftArtworkNotOwned(artworkId))
      _        <- artworkService.deleteDraft(artworkId).mapAbort(StorefrontError.ArtworkFailure.apply)
      // Best-effort cleanup of stored print files & previews of the discarded draft.
      keys      = existing.toList.flatMap(_.revisions.map(_.file.storageKey.value))
      _        <- Kyo.foreachDiscard(keys)(k => blobStorage.delete(k).ignore *> blobStorage.delete(s"$k.preview").ignore)
    yield ()

  override def listOrderArtworks(
      sessionToken: SessionToken,
      orderId: OrderId,
  ): List[ArtworkSubmissionView] < (Async & Abort[StorefrontError]) =
    for
      customer <- requireCustomer(sessionToken)
      order    <- loadOwnedOrder(customer.id, orderId)
      byIdx    <- Effects.traverse(order.lines.toList.zipWithIndex) { case (_, idx) =>
                    artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, idx))
                  }
    yield byIdx.flatten

  override def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError]) =
    for
      customer <- requireCustomer(sessionToken)
      order    <- loadOwnedOrder(customer.id, orderId)
      _        <- Effects.failUnless(order.status.allowsCustomerArtworkUpload)(StorefrontError.OrderAlreadyAcceptedForArtwork(orderId, order.status))
      line     <- order.lines.lift(lineIndex).orFail(StorefrontError.OrderFailure(OrderError.OrderLineNotFound(orderId, OrderLineId.unsafe(s"index-$lineIndex"))))
      existingList <- artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, lineIndex))
      existingOpt   = existingList.find(_.componentKey == componentKey)
      res <- existingOpt match
               case Some(existing) =>
                 reuploadOrderArtworkPayload(sessionToken, orderId, existing.id, payload)
               case None =>
                 val comp     = line.product.component(componentKey)
                 val expPages = line.product.expectedArtworkPages(componentKey)
                 val trimSize = payload.trimSizeOverride.getOrElse(comp.finishedSize)
                 val pageCnt  = payload.pageCount.getOrElse(expPages)
                 val req      = buildPreflightRequirement(comp.finishedSize, Some(expPages), Some(line.product.bleed))
                 for
                   artId <- nextArtworkId
                   key    = s"uploads/${orderId.value}/${artId.value}-${sanitizeFileSegment(payload.fileName.value)}"
                   file  <- assetFile(key, payload, limitsFor(Some(customer)))
                   view  <- cleanupOnFailure(key)(artworkService
                              .upload(
                                UploadArtworkCmd(
                                  artworkId = artId,
                                  owner = ArtworkOwner.OrderLineRef(orderId, lineIndex),
                                  componentKey = componentKey,
                                  file = file,
                                  extractedSpecs = ExtractedFileSpecs(
                                    resolutionDpi = payload.resolutionDpi,
                                    trimSize = trimSize,
                                    bleed = NonNegativeMm.unsafe(payload.bleedMm.max(0)),
                                    colorSpace = payload.colorSpace,
                                    pageCount = pageCnt,
                                    fontsEmbedded = payload.fontsEmbedded,
                                    hasUnflattenedTransparency = payload.hasUnflattenedTransparency,
                                  ),
                                  requirement = Some(req),
                                )
                              )
                              .mapAbort(StorefrontError.ArtworkFailure.apply))
                   _ <- orderService.attachArtwork(orderId, lineIndex, componentKey, artId).mapAbort(StorefrontError.OrderFailure.apply)
                 yield view
    yield res

  override def updateMyOrderLineProductionNote(
      sessionToken: SessionToken,
      orderId: OrderId,
      lineId: OrderLineId,
      note: Option[String],
  ): OrderView < (Async & Abort[StorefrontError]) =
    for
      customer <- requireCustomer(sessionToken)
      order    <- loadOwnedOrder(customer.id, orderId)
      actor     = OrderActor.Customer(Some(customer.id), order.customer.fullName)
      updated  <- orderService.updateLineProductionNote(orderId, lineId, note, actor).mapAbort(StorefrontError.OrderFailure.apply)
    yield updated

  override def reuploadOrderArtworkPayload(
      sessionToken: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError]) =
    for
      customer <- requireCustomer(sessionToken)
      order    <- loadOwnedOrder(customer.id, orderId)
      existing <- artworkService.getById(artworkId).mapAbort(StorefrontError.ArtworkFailure.apply)
      _        <- existing.owner match
                    case ArtworkOwner.OrderLineRef(oid, _) if oid == orderId => Kyo.unit
                    case _ => Abort.fail(StorefrontError.OrderNotOwned(orderId))
      needsRevision = existing.status match
                        case ArtworkStatus.ChangesRequested(_) | ArtworkStatus.PreflightFailed => true
                        case _                                                                 => false
      canUpload = order.status.allowsCustomerArtworkUpload || (!order.status.isTerminal && needsRevision)
      _        <- Effects.failUnless(canUpload)(StorefrontError.OrderAlreadyAcceptedForArtwork(orderId, order.status))
      lineOpt   = existing.owner match
                    case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
                    case _                                 => None
      compOpt   = lineOpt.map(_.product.component(existing.componentKey))
      expTrim   = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
      trimSize  = payload.trimSizeOverride.getOrElse(expTrim)
      pageCnt   = payload.pageCount.getOrElse(existing.latestRevision.extractedSpecs.pageCount)
      req       = buildPreflightRequirement(expTrim, Some(existing.latestRevision.extractedSpecs.pageCount), lineOpt.map(_.product.bleed))
      limits    = limitsFor(Some(customer))
      // Checked before storing bytes so a capped artwork never leaves an orphaned file behind.
      _        <- Effects.failWhen(existing.revisionCount >= limits.maxRevisionsPerArtwork)(
                    StorefrontError.ArtworkFailure(ArtworkError.TooManyRevisions(artworkId, limits.maxRevisionsPerArtwork))
                  )
      revNum    = existing.revisionCount + 1
      key       = s"uploads/${orderId.value}/${artworkId.value}-v$revNum-${sanitizeFileSegment(payload.fileName.value)}"
      file     <- assetFile(key, payload, limits)
      updated  <- cleanupOnFailure(key)(artworkService
                    .uploadRevision(
                      UploadRevisionCmd(
                        artworkId = artworkId,
                        file = file,
                        extractedSpecs = ExtractedFileSpecs(
                          resolutionDpi = payload.resolutionDpi,
                          trimSize = trimSize,
                          bleed = NonNegativeMm.unsafe(payload.bleedMm.max(0)),
                          colorSpace = payload.colorSpace,
                          pageCount = pageCnt,
                          fontsEmbedded = payload.fontsEmbedded,
                          hasUnflattenedTransparency = payload.hasUnflattenedTransparency,
                        ),
                        requirement = Some(req),
                        maxRevisions = Some(limits.maxRevisionsPerArtwork),
                      )
                    )
                    .mapAbort(StorefrontError.ArtworkFailure.apply))
    yield updated

  override def reuploadOrderArtwork(
      sessionToken: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      fileName: NonEmptyString,
      resolutionDpi: Int,
      bleedMm: Int,
      colorSpace: ColorSpace,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError]) =
    reuploadOrderArtworkPayload(
      sessionToken = sessionToken,
      orderId = orderId,
      artworkId = artworkId,
      payload = ArtworkUploadPayload(
        fileName = fileName,
        resolutionDpi = resolutionDpi,
        bleedMm = bleedMm,
        colorSpace = colorSpace,
        sizeBytes = 6_400_000L,
      ),
    )

  // ── Private Helpers ────────────────────────────────────────────────────────

  private def loadOwnedOrder(customerId: CustomerId, orderId: OrderId): OrderView < (Async & Abort[StorefrontError]) =
    for
      order <- orderService.getOrder(orderId).mapAbort(StorefrontError.OrderFailure.apply)
      _     <- Effects.failUnless(order.customer.customerId.contains(customerId))(StorefrontError.OrderNotOwned(orderId))
    yield order

  /** The caller behind a storefront session: the shopper owning cart & drafts, and the customer account if signed in. */
  private final case class ShopperContext(session: AuthSession, shopper: Shopper, customer: Option[CustomerView]):
    def toView: ShopperSession = ShopperSession(session, customer)

  private def shopperOf(session: AuthSession): Option[Shopper] =
    session.subject match
      case SessionSubject.Guest(id)                                    => Some(Shopper.Guest(id))
      case SessionSubject.Authenticated(Principal.Customer(id, _, _), _) => Some(Shopper.Customer(id))
      case SessionSubject.Authenticated(_: Principal.Employee, _)      => None

  private def resolve(sessionToken: SessionToken): ShopperContext < (Async & Abort[StorefrontError]) =
    for
      session  <- identityService.validateSession(sessionToken).mapAbort(StorefrontError.IdentityFailure.apply)
      shopper  <- shopperOf(session).orFail(StorefrontError.NotAShopperSession)
      customer <- loadCustomer(session)
    yield ShopperContext(session, shopper, customer)

  private def requireCustomer(sessionToken: SessionToken): CustomerView < (Async & Abort[StorefrontError]) =
    resolve(sessionToken).map(_.customer.orFail(StorefrontError.NotACustomerSession))

  /** Pricing works without a session (walk-in prices); a session only personalises them. */
  private def resolveOptionalCustomer(sessionToken: Option[SessionToken]): Option[CustomerView] < (Async & Abort[StorefrontError]) =
    sessionToken match
      case None      => Kyo.lift(None)
      case Some(tok) => resolve(tok).map(_.customer)

  private def loadCustomer(session: AuthSession): Option[CustomerView] < (Async & Abort[StorefrontError]) =
    session.customerId match
      case None      => Kyo.lift(None)
      case Some(cid) => customerService.getById(cid).mapAbort(StorefrontError.CustomerFailure.apply).map(Some(_))

  private def buildDualPriceQuote(effective: PriceQuote, walkInOpt: Option[PriceQuote]): DualPriceQuote =
    walkInOpt match
      case Some(base) if base.netTotal > effective.netTotal =>
        val savingsNet = (base.netTotal - effective.netTotal).rounded
        val pct =
          if base.netTotal.isPositive then
            ((savingsNet.value / base.netTotal.value) * BigDecimal(100)).setScale(1, BigDecimal.RoundingMode.HALF_UP)
          else BigDecimal(0)
        DualPriceQuote(effective, Some(base), Some(savingsNet), Some(pct))
      case other =>
        DualPriceQuote(effective, other, None, None)

  private def evaluateSpeedOptions(
      product: ConfiguredProduct,
      currency: Currency,
  ): List[SpeedTierOption] < (Async & Abort[StorefrontError]) =
    val materialIds  = product.components.toList.map(_.material.id).toSet
    val finishingOps = product.components.toList.flatMap(_.finishes).flatMap(sf => StorefrontTranslators.toFinishingOperation(sf.finishType)).toSet
    for
      multipliers <- pricingService.speedMultipliers(currency).mapAbort(StorefrontError.PricingFailure.apply)
      options     <- Effects.traverse(multipliers) { m =>
                       manufacturingService
                         .checkSpeedAvailability(
                           categoryId = product.categoryId,
                           speed = m.speed,
                           quantity = product.specs.quantity,
                           componentCount = product.components.size,
                           materialIds = materialIds,
                           finishingOps = finishingOps,
                         )
                         .either
                         .map {
                           case Right(_) =>
                             SpeedTierOption(m.speed, available = true, unavailableReason = None, m.baseMultiplier, m.effectiveMultiplier, m.surchargePercent)
                           case Left(err) =>
                             SpeedTierOption(m.speed, available = false, unavailableReason = Some(err.reason), m.baseMultiplier, m.effectiveMultiplier, m.surchargePercent)
                         }
                     }
    yield options

  /** Line ID used for quick-order lines in options / preview, so repeated previews don't consume the ID sequence. */
  private val quickPreviewLineId: OrderLineId = OrderLineId.unsafe("quick-preview")

  /** Loads the lines to check out. Cart lines carry the server-side price snapshot taken at add-to-cart time;
    * a quick-order item is always re-configured and re-priced here — the client never supplies a price.
    */
  private def loadCheckoutLines(
      source: CheckoutSource,
      customerOpt: Option[CustomerView],
      quickLineId: OrderLineId < Async,
  ): ((List[CartLine], Option[AppliedPromoSnapshot])) < (Async & Abort[StorefrontError]) =
    source match
      case CheckoutSource.FromCart(cartId) =>
        cartService.getCart(cartId).mapAbort(StorefrontError.OrderFailure.apply).map(c => (c.lines, c.appliedPromo))
      case CheckoutSource.QuickSingleLine(item) =>
        for
          quoted <- quoteFor(customerOpt, item.cmd, item.currency, item.speed)
          lineId <- quickLineId
        yield (
          List(
            StorefrontTranslators.toCartLine(
              lineId = lineId,
              product = quoted.configuration.product,
              speed = item.speed,
              quote = quoted.pricing.effectiveQuote,
              copies = item.copies,
              artworkIds = item.artworkIds,
              productionNote = item.productionNote,
            )
          ),
          None,
        )

  private def resolveEffectivePromo(
      promoCodeOverride: Option[String],
      existingPromo: Option[AppliedPromoSnapshot],
      lines: List[CartLine],
      currency: Currency,
      customerOpt: Option[CustomerView],
  ): Option[AppliedPromoSnapshot] < (Async & Abort[StorefrontError]) =
    val rawCodeOpt = promoCodeOverride.map(_.trim).filter(_.nonEmpty).orElse(existingPromo.map(_.code.value))
    rawCodeOpt match
      case None => Kyo.lift(None)
      case Some(code) if lines.nonEmpty =>
        evaluateCartPromo(code, lines, currency, customerOpt).map { eval =>
          Some(AppliedPromoSnapshot(eval.codeId, eval.code, eval.discountNet, eval.freeDelivery))
        }
      case Some(_) => Kyo.lift(None)

  private def evaluateCartPromo(
      code: String,
      lines: List[CartLine],
      currency: Currency,
      customerOpt: Option[CustomerView],
  ): PromoEvaluation < (Async & Abort[StorefrontError]) =
    val orderNet = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
    val catIds   = lines.map(_.product.categoryId).toSet
    pricingService
      .evaluatePromoCode(
        EvaluatePromoCmd(
          code = code,
          orderNetTotal = orderNet,
          categoryIds = catIds,
          currency = currency,
          customerId = customerOpt.map(_.id),
          customerSegment = customerOpt.map(_.segment),
        )
      )
      .mapAbort(StorefrontError.PricingFailure.apply)

  private def invoiceEligibility(customerOpt: Option[CustomerView]): (Boolean, Option[Int]) =
    customerOpt match
      case Some(c) if c.status == CustomerStatus.Active =>
        c.paymentTerms match
          case PaymentTerms.NetInvoice(days, _) => (true, Some(days))
          case PaymentTerms.PrepaidOnly         => (false, None)
      case _ => (false, None)

  private def aggregateWeights(lines: List[CartLine]): Option[BigDecimal] =
    val ws = lines.map(_.totalWeightGrams)
    if ws.nonEmpty && ws.forall(_.isDefined) then Some(ws.flatten.sum) else None

  private def computeLinesTax(lines: List[CartLine], rawNet: Money, discountedNet: Money): Money =
    if !rawNet.isPositive || !discountedNet.isPositive then Money.zero
    else
      val distinctRates = lines.map(_.price.taxRate).distinct
      distinctRates match
        case single :: Nil => single.taxOnNet(discountedNet)
        case _ =>
          val ratio = discountedNet.value / rawNet.value
          lines.map(l => l.price.taxRate.taxOnNet((l.lineNetTotal * ratio).rounded)).foldLeft(Money.zero)(_ + _).rounded

  private def nextQuoteId: QuoteId < Async =
    idSequence.next.map(n => QuoteId.unsafe(s"q-$n"))

  private def nextLineId: OrderLineId < Async =
    idSequence.next.map(n => OrderLineId.unsafe(s"line-$n"))

  private def nextOrderId: OrderId < Async =
    idSequence.next.map(n => OrderId.unsafe(s"ord-$n"))

  private def nextOrderNumber: OrderNumber < Async =
    for
      now <- Effects.now
      n   <- idSequence.next
      year = now.atZone(ZoneOffset.UTC).getYear
    yield OrderNumber.unsafe(f"ORD-$year-$n%04d")

  private def nextArtworkId: ArtworkId < Async =
    idSequence.next.map(n => ArtworkId.unsafe(s"art-$n"))

  /** Preflight requirement for an artwork; order lines pass their ordered bleed, drafts fall back to 3 mm. */
  private def buildPreflightRequirement(
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int],
      orderedBleed: Option[NonNegativeMm],
  ): PreflightRequirement =
    val isLargeFormat = expectedTrimSize.width.value >= BigDecimal(400) || expectedTrimSize.height.value >= BigDecimal(400)
    PreflightRequirement(
      expectedTrimSize = expectedTrimSize,
      requiredBleed = orderedBleed.getOrElse(NonNegativeMm.unsafe(3)),
      minResolutionDpi = if isLargeFormat then 150 else 300,
      expectedPageCount = expectedPageCount,
    )

  /** Builds artwork file metadata, moving inline `data:` URL payloads into `BlobStorage` (Phase 5). */
  private def assetFile(
      storageKey: String,
      payload: ArtworkUploadPayload,
      limits: ArtworkTierLimits,
  ): AssetFileMetadata < (Async & Abort[StorefrontError]) =
    BlobIngest
      .ingest(
        blobStorage,
        storageKey,
        payload.downloadUrl.map(_.value),
        payload.previewUrl.orElse(payload.downloadUrl).map(_.value),
        storagePolicy.ingestRules(limits),
      )
      .mapAbort(StorefrontError.BlobFailure.apply)
      .map { ing =>
        AssetFileMetadata(
          fileName = payload.fileName,
          // The detected format wins over the client's claim whenever bytes were stored.
          mimeType = ing.format.map(f => NonEmptyString.unsafe(f.mimeType)).getOrElse(payload.mimeType),
          sizeBytes = ing.sizeBytes.getOrElse(payload.sizeBytes).max(1L),
          storageKey = NonEmptyString.unsafe(storageKey),
          checksumSha256 = ing.checksumSha256.map(NonEmptyString.unsafe),
          downloadUrl = ing.downloadUrl.map(NonEmptyString.unsafe),
          previewUrl = ing.previewUrl.map(NonEmptyString.unsafe),
        )
      }

  private def isB2b(c: CustomerView): Boolean =
    c.status == CustomerStatus.Active && (c.segment == CustomerSegment.Business || c.segment == CustomerSegment.Agency)

  private def limitsFor(customer: Option[CustomerView]): ArtworkTierLimits =
    storagePolicy.limitsFor(customer.exists(isB2b))

  /** Every artwork must be a draft of `shopper` uploaded for the component it is attached to. Unknown ids fail the
    * same way as foreign ones, so the check does not reveal which artwork ids exist.
    */
  private def verifyDraftOwnership(
      shopper: Shopper,
      artworkIds: Map[ComponentKey, ArtworkId],
  ): Unit < (Async & Abort[StorefrontError]) =
    Kyo.foreachDiscard(artworkIds.toList) { case (componentKey, artId) =>
      artworkService.getById(artId).orNone.map { viewOpt =>
        val owned = viewOpt.exists(v => v.componentKey == componentKey && v.owner == ArtworkOwner.Draft(shopper))
        Effects.failUnless(owned)(StorefrontError.DraftArtworkNotOwned(artId))
      }
    }

  /** Cart lines were ownership-checked when added; at checkout they must not have been claimed by another order. */
  private def verifyStillDrafts(artworkIds: List[ArtworkId]): Unit < (Async & Abort[StorefrontError]) =
    Kyo.foreachDiscard(artworkIds) { artId =>
      artworkService.getById(artId).orNone.map { viewOpt =>
        Effects.failUnless(viewOpt.exists(_.owner.isDraft))(StorefrontError.DraftArtworkNotOwned(artId))
      }
    }

  /** Removes the just-stored blob (and preview) when the follow-up domain write fails, so failures leave no orphans. */
  private def cleanupOnFailure[A](storageKey: String)(eff: A < (Async & Abort[StorefrontError])): A < (Async & Abort[StorefrontError]) =
    Abort.run[StorefrontError](eff).map {
      case Result.Success(a) => a
      case Result.Failure(e) =>
        blobStorage.delete(storageKey).ignore.andThen(blobStorage.delete(s"$storageKey.preview").ignore).andThen(Abort.fail(e))
      case Result.Panic(t) => Abort.panic(t)
    }

  private def sanitizeFileSegment(raw: String): String =
    val cleaned = raw.trim.replaceAll("[^a-zA-Z0-9._-]+", "-")
    if cleaned.nonEmpty then cleaned else "artwork.pdf"

object StorefrontFacade:
  def make(
      catalog: CatalogService,
      pricing: PricingService,
      customers: CustomerService,
      identity: IdentityService,
      artwork: ArtworkService,
      carts: CartService,
      checkoutOptions: CheckoutOptionsService,
      orders: OrderService,
      manufacturing: ManufacturingService,
      idSequence: IdSequence,
      blobs: BlobStorage,
      currencyConversion: CurrencyConversionService = CurrencyConversionService.make(),
      storagePolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
  ): StorefrontFacade =
    new StorefrontFacadeLive(
      catalog, pricing, customers, identity, artwork, carts, checkoutOptions, orders, manufacturing, idSequence, blobs, currencyConversion,
      storagePolicy,
    )

