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

  def startSession: AuthSession < Async
  def currentSession(sessionToken: SessionToken): ShopperSession < (Async & Abort[StorefrontError])
  def loginWithPassword(
      currentToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString,
  ): SignedIn < (Async & Abort[StorefrontError])
  def requestCustomerOtp(identifier: LoginIdentifier): OtpChallengeView < (Async & Abort[StorefrontError])
  def verifyOtp(
      currentToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode,
  ): SignedIn < (Async & Abort[StorefrontError])
  def currentCustomer(sessionToken: SessionToken): CustomerView < (Async & Abort[StorefrontError])
  def logout(sessionToken: SessionToken): AuthSession < Async

  // ── Shopping Cart ──────────────────────────────────────────────────────────

  def createCart(
      sessionToken: SessionToken,
      cartId: CartId,
      currency: Currency,
  ): CartView < (Async & Abort[StorefrontError])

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

  def updateCartLineCopies(
      sessionToken: SessionToken,
      cartId: CartId,
      lineId: OrderLineId,
      copies: Quantity,
  ): CartView < (Async & Abort[StorefrontError])

  /** Sets (or clears, with `None` / blank) a cart line's optional production instructions. */
  def updateCartLineProductionNote(
      sessionToken: SessionToken,
      cartId: CartId,
      lineId: OrderLineId,
      note: Option[String],
  ): CartView < (Async & Abort[StorefrontError])
  def removeCartLine(sessionToken: SessionToken, cartId: CartId, lineId: OrderLineId): CartView < (Async & Abort[StorefrontError])
  def clearCart(sessionToken: SessionToken, cartId: CartId): CartView < (Async & Abort[StorefrontError])

  def applyCartPromo(
      sessionToken: SessionToken,
      cartId: CartId,
      promoCode: String,
  ): CartView < (Async & Abort[StorefrontError])

  def removeCartPromo(sessionToken: SessionToken, cartId: CartId): CartView < (Async & Abort[StorefrontError])
  def getCart(sessionToken: SessionToken, cartId: CartId): CartView < (Async & Abort[StorefrontError])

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

  def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int] = None,
      payload: ArtworkUploadPayload,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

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
    currencyConversion: CurrencyConversionService = CurrencyConversionService.make(),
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
    val pricingCurrency = if currency == Currency.EUR then Currency.CZK else currency
    for
      customerOpt  <- resolveOptionalCustomer(sessionToken)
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

  override def startSession: AuthSession < Async =
    identityService.startGuestSession

  override def currentSession(sessionToken: SessionToken): ShopperSession < (Async & Abort[StorefrontError]) =
    for
      ctx         <- resolveShopper(sessionToken)
      customerOpt <- loadCustomerForContext(ctx)
    yield ShopperSession(ctx.session, customerOpt)

  override def loginWithPassword(
      currentToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString,
  ): SignedIn < (Async & Abort[StorefrontError]) =
    upgradeSession(currentToken)(identityService.loginWithPassword(email, rawPassword))

  override def requestCustomerOtp(identifier: LoginIdentifier): OtpChallengeView < (Async & Abort[StorefrontError]) =
    identityService.requestCustomerOtp(identifier).mapAbort(StorefrontError.IdentityFailure.apply)

  override def verifyOtp(
      currentToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode,
  ): SignedIn < (Async & Abort[StorefrontError]) =
    upgradeSession(currentToken)(identityService.verifyOtp(challengeId, code))

  override def currentCustomer(sessionToken: SessionToken): CustomerView < (Async & Abort[StorefrontError]) =
    resolveCustomer(sessionToken).map(_._2)

  override def logout(sessionToken: SessionToken): AuthSession < Async =
    identityService.logout(sessionToken).andThen(identityService.startGuestSession)

  private def upgradeSession(
      currentToken: SessionToken,
  )(authenticate: => AuthSession < (Async & Abort[IdentityError])): SignedIn < (Async & Abort[StorefrontError]) =
    for
      prevSessOpt <- identityService.validateSession(currentToken).orNone
      prevGuest    = prevSessOpt.flatMap(_.shopper).collect { case g: Shopper.Guest => g }
      newSession  <- authenticate.mapAbort(StorefrontError.IdentityFailure.apply)
      custShopper <- newSession.shopper match
                       case Some(c: Shopper.Customer) => Kyo.lift(c)
                       case _ =>
                         identityService.logout(newSession.token).andThen(Abort.fail(StorefrontError.NotAShopperSession))
      customer    <- Effects.onAbort(
                       customerService.getById(custShopper.customerId).mapAbort(StorefrontError.CustomerFailure.apply)
                     )(identityService.logout(newSession.token))
      _           <- prevGuest match
                       case Some(guest) => artworkService.transferDrafts(guest, custShopper).unit
                       case None        => Kyo.unit
      _           <- Effects.when(currentToken != newSession.token)(identityService.logout(currentToken))
    yield SignedIn(ShopperSession(newSession, Some(customer)))

  // ── Cart ───────────────────────────────────────────────────────────────────

  override def createCart(
      sessionToken: SessionToken,
      cartId: CartId,
      currency: Currency,
  ): CartView < (Async & Abort[StorefrontError]) =
    for
      ctx  <- resolveShopper(sessionToken)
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
      ctx    <- resolveShopper(sessionToken)
      _      <- validateOwnedDrafts(ctx.shopper, artworkIds)
      quoted <- configureAndQuote(cmd, currency, speed, Some(sessionToken), promoCode = None)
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
      sessionToken: SessionToken,
      cartId: CartId,
      lineId: OrderLineId,
      note: Option[String],
  ): CartView < (Async & Abort[StorefrontError]) =
    for
      _    <- resolveShopper(sessionToken)
      cart <- cartService.updateLineProductionNote(cartId, lineId, note).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  override def updateCartLineCopies(
      sessionToken: SessionToken,
      cartId: CartId,
      lineId: OrderLineId,
      copies: Quantity,
  ): CartView < (Async & Abort[StorefrontError]) =
    for
      _    <- resolveShopper(sessionToken)
      cart <- cartService.updateLineCopies(cartId, lineId, copies).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  override def removeCartLine(sessionToken: SessionToken, cartId: CartId, lineId: OrderLineId): CartView < (Async & Abort[StorefrontError]) =
    for
      _    <- resolveShopper(sessionToken)
      cart <- cartService.removeLine(cartId, lineId).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  override def clearCart(sessionToken: SessionToken, cartId: CartId): CartView < (Async & Abort[StorefrontError]) =
    for
      _    <- resolveShopper(sessionToken)
      cart <- cartService.clearCart(cartId).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  override def applyCartPromo(
      sessionToken: SessionToken,
      cartId: CartId,
      promoCode: String,
  ): CartView < (Async & Abort[StorefrontError]) =
    for
      ctx         <- resolveShopper(sessionToken)
      cart        <- cartService.getCart(cartId).mapAbort(StorefrontError.OrderFailure.apply)
      _           <- Effects.failWhen(cart.lines.isEmpty)(StorefrontError.OrderFailure(OrderError.EmptyCart(cartId)))
      customerOpt <- loadCustomerForContext(ctx)
      eval        <- evaluateCartPromo(promoCode, cart.lines, cart.currency, customerOpt)
      snap         = AppliedPromoSnapshot(eval.codeId, eval.code, eval.discountNet, eval.freeDelivery)
      updated     <- cartService.applyPromo(cartId, snap).mapAbort(StorefrontError.OrderFailure.apply)
    yield updated

  override def removeCartPromo(sessionToken: SessionToken, cartId: CartId): CartView < (Async & Abort[StorefrontError]) =
    for
      _    <- resolveShopper(sessionToken)
      cart <- cartService.removePromo(cartId).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  override def getCart(sessionToken: SessionToken, cartId: CartId): CartView < (Async & Abort[StorefrontError]) =
    for
      _    <- resolveShopper(sessionToken)
      cart <- cartService.getCart(cartId).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  // ── Checkout & Order History ───────────────────────────────────────────────

  override def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String],
  ): CheckoutOptionsView < (Async & Abort[StorefrontError]) =
    for
      ctx                             <- resolveShopper(sessionToken)
      customerOpt                     <- loadCustomerForContext(ctx)
      loaded                          <- loadCheckoutLines(source, Some(sessionToken), Kyo.lift(quickPreviewLineId))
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
      ctx                       <- resolveShopper(sessionToken)
      customerOpt               <- loadCustomerForContext(ctx)
      loaded                    <- loadCheckoutLines(source, Some(sessionToken), Kyo.lift(quickPreviewLineId))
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
      ctx                             <- resolveShopper(sessionToken)
      customerOpt                     <- loadCustomerForContext(ctx)
      loaded                          <- loadCheckoutLines(cmd.source, Some(sessionToken), nextLineId)
      (lines, existingPromoOpt)        = loaded
      nonEmptyLines                   <- NonEmptyChunk.fromIterableOption(lines).orFail(
                                             cmd.source match
                                               case CheckoutSource.FromCart(cid) => StorefrontError.OrderFailure(OrderError.EmptyCart(cid))
                                               case _                            => StorefrontError.OrderFailure(OrderError.EmptyCart(CartId.unsafe("quick")))
                                           )
      _                               <- Kyo.foreachDiscard(nonEmptyLines.toList)(line => validateOwnedDrafts(ctx.shopper, line.artworkIds))
      allDraftIds                      = nonEmptyLines.toList.flatMap(_.artworkIds.values)
      dupDraftOpt                      = allDraftIds.groupBy(identity).collectFirst { case (id, grp) if grp.size > 1 => id }
      _                               <- dupDraftOpt match
                                           case Some(dupId) => Abort.fail(StorefrontError.DraftArtworkNotFound(dupId))
                                           case None        => Kyo.unit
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
      customer <- currentCustomer(sessionToken)
      orders   <- orderService.listOrdersByCustomer(customer.id)
    yield orders

  override def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int],
  ): CustomerView < (Async & Abort[StorefrontError]) =
    for
      customer <- currentCustomer(sessionToken)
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
      customer <- currentCustomer(sessionToken)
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
      ctx         <- resolveShopper(sessionToken)
      customerOpt <- loadCustomerForContext(ctx)
      uploader     = if customerOpt.exists(_.isActiveB2b) then Uploader.B2b else Uploader.Standard
      artId       <- nextArtworkId
      view        <- artworkService
                       .upload(
                         UploadArtworkCmd(
                           artworkId = artId,
                           owner = ArtworkOwner.Draft(ctx.shopper),
                           componentKey = componentKey,
                           file = toFileUpload(payload),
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
                           uploader = uploader,
                         )
                       )
                       .mapAbort(StorefrontError.ArtworkFailure.apply)
    yield view

  override def deleteDraftArtwork(sessionToken: SessionToken, artworkId: ArtworkId): Unit < (Async & Abort[StorefrontError]) =
    for
      ctx <- resolveShopper(sessionToken)
      art <- Abort.run[ArtworkError](artworkService.getById(artworkId)).flatMap {
               case Result.Success(a)                        => Kyo.lift(a)
               case Result.Failure(ArtworkError.NotFound(id)) => Abort.fail(StorefrontError.DraftArtworkNotFound(id))
               case Result.Failure(other)                    => Abort.fail(StorefrontError.ArtworkFailure(other))
               case p: Result.Panic                          => Abort.get(p)
             }
      _   <- Effects.failUnless(art.owner == ArtworkOwner.Draft(ctx.shopper))(StorefrontError.DraftArtworkNotFound(artworkId))
      _   <- artworkService.deleteDraft(artworkId).mapAbort(StorefrontError.ArtworkFailure.apply)
    yield ()

  override def listOrderArtworks(
      sessionToken: SessionToken,
      orderId: OrderId,
  ): List[ArtworkSubmissionView] < (Async & Abort[StorefrontError]) =
    for
      customer <- currentCustomer(sessionToken)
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
      customer <- currentCustomer(sessionToken)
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
                   view  <- artworkService
                              .upload(
                                UploadArtworkCmd(
                                  artworkId = artId,
                                  owner = ArtworkOwner.OrderLineRef(orderId, lineIndex),
                                  componentKey = componentKey,
                                  file = toFileUpload(payload),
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
                                  uploader = if customer.isActiveB2b then Uploader.B2b else Uploader.Standard,
                                )
                              )
                              .mapAbort(StorefrontError.ArtworkFailure.apply)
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
      customer <- currentCustomer(sessionToken)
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
      customer <- currentCustomer(sessionToken)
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
      updated  <- artworkService
                    .uploadRevision(
                      UploadRevisionCmd(
                        artworkId = artworkId,
                        file = toFileUpload(payload),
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
                        uploader = if customer.isActiveB2b then Uploader.B2b else Uploader.Standard,
                      )
                    )
                    .mapAbort(StorefrontError.ArtworkFailure.apply)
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
    val minimalPdf = Chunk.from("%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".getBytes("UTF-8"))
    reuploadOrderArtworkPayload(
      sessionToken = sessionToken,
      orderId = orderId,
      artworkId = artworkId,
      payload = ArtworkUploadPayload(
        fileName = fileName,
        downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("application/pdf", minimalPdf))),
        resolutionDpi = resolutionDpi,
        bleedMm = bleedMm,
        colorSpace = colorSpace,
        sizeBytes = minimalPdf.size.toLong,
      ),
    )

  // ── Private Helpers ────────────────────────────────────────────────────────

  private final case class ShopperContext(shopper: Shopper, session: AuthSession)

  private def resolveShopper(sessionToken: SessionToken): ShopperContext < (Async & Abort[StorefrontError]) =
    for
      session <- identityService.validateSession(sessionToken).mapAbort(StorefrontError.IdentityFailure.apply)
      shopper <- session.shopper.orFail(StorefrontError.NotAShopperSession)
    yield ShopperContext(shopper, session)

  private def resolveCustomer(sessionToken: SessionToken): (ShopperContext, CustomerView) < (Async & Abort[StorefrontError]) =
    for
      ctx <- resolveShopper(sessionToken)
      cid <- ctx.shopper match
               case Shopper.Customer(id) => Kyo.lift(id)
               case Shopper.Guest(_)     => Abort.fail(StorefrontError.NotACustomerSession)
      cust <- customerService.getById(cid).mapAbort(StorefrontError.CustomerFailure.apply)
    yield (ctx, cust)

  private def loadCustomerForContext(ctx: ShopperContext): Option[CustomerView] < (Async & Abort[StorefrontError]) =
    ctx.shopper match
      case Shopper.Guest(_)     => Kyo.lift(None)
      case Shopper.Customer(id) => customerService.getById(id).mapAbort(StorefrontError.CustomerFailure.apply).map(Some(_))

  private def validateOwnedDrafts(
      shopper: Shopper,
      artworks: Map[ComponentKey, ArtworkId],
  ): Unit < (Async & Abort[StorefrontError]) =
    Kyo.foreachDiscard(artworks.toList) { case (compKey, artId) =>
      Abort.run[ArtworkError](artworkService.getById(artId)).flatMap {
        case Result.Success(art) =>
          Effects.failUnless(art.owner == ArtworkOwner.Draft(shopper) && art.componentKey == compKey)(
            StorefrontError.DraftArtworkNotFound(artId)
          )
        case Result.Failure(ArtworkError.NotFound(id)) =>
          Abort.fail(StorefrontError.DraftArtworkNotFound(id))
        case Result.Failure(other) =>
          Abort.fail(StorefrontError.ArtworkFailure(other))
        case p: Result.Panic =>
          Abort.get(p)
      }
    }

  private def loadOwnedOrder(customerId: CustomerId, orderId: OrderId): OrderView < (Async & Abort[StorefrontError]) =
    for
      order <- orderService.getOrder(orderId).mapAbort(StorefrontError.OrderFailure.apply)
      _     <- Effects.failUnless(order.customer.customerId.contains(customerId))(StorefrontError.OrderNotOwned(orderId))
    yield order

  private def resolveOptionalCustomer(sessionToken: Option[SessionToken]): Option[CustomerView] < (Async & Abort[StorefrontError]) =
    sessionToken match
      case None => Kyo.lift(None)
      case Some(tok) =>
        for
          session  <- identityService.validateSession(tok).mapAbort(StorefrontError.IdentityFailure.apply)
          customer <- loadCustomerForSession(session)
        yield customer

  private def loadCustomerForSession(session: AuthSession): Option[CustomerView] < (Async & Abort[StorefrontError]) =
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
      sessionToken: Option[SessionToken],
      quickLineId: OrderLineId < Async,
  ): ((List[CartLine], Option[AppliedPromoSnapshot])) < (Async & Abort[StorefrontError]) =
    source match
      case CheckoutSource.FromCart(cartId) =>
        cartService.getCart(cartId).mapAbort(StorefrontError.OrderFailure.apply).map(c => (c.lines, c.appliedPromo))
      case CheckoutSource.QuickSingleLine(item) =>
        for
          quoted <- configureAndQuote(item.cmd, item.currency, item.speed, sessionToken, promoCode = None)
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

  private def toFileUpload(payload: ArtworkUploadPayload): ArtworkFileUpload =
    ArtworkFileUpload(
      fileName = payload.fileName,
      mimeType = payload.mimeType,
      sizeBytes = payload.sizeBytes,
      downloadUrl = payload.downloadUrl,
      previewUrl = payload.previewUrl,
    )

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
      currencyConversion: CurrencyConversionService = CurrencyConversionService.make(),
  ): StorefrontFacade =
    new StorefrontFacadeLive(
      catalog, pricing, customers, identity, artwork, carts, checkoutOptions, orders, manufacturing, idSequence, currencyConversion,
    )
