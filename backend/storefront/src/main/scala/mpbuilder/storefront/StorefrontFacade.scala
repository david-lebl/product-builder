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

  /** Signs the session in: issues a customer session, moves the guest's cart and drafts to the customer and
    * revokes the previous session (so a token captured before sign-in stops working).
    */
  def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString,
  ): SignedIn < (Async & Abort[StorefrontError])

  def requestCustomerOtp(identifier: LoginIdentifier, language: Language = Language.En): OtpChallengeView < (Async & Abort[StorefrontError])

  /** OTP variant of [[loginWithPassword]]. */
  def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode,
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
      productionNote: Option[String] = None,
  ): CartView < (Async & Abort[StorefrontError])

  /** The configuration of a cart line, to re-open it in the configurator ("Edit" / "Copy as alternative"). */
  def getCartLineConfiguration(sessionToken: SessionToken, lineId: OrderLineId): CartLineConfiguration < (Async & Abort[StorefrontError])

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
      productionNote: Option[String] = None,
  ): CartView < (Async & Abort[StorefrontError])

  def updateCartLineCopies(sessionToken: SessionToken, lineId: OrderLineId, copies: Quantity): CartView < (Async & Abort[StorefrontError])

  /** `None` when the removed line was the last one. */
  def removeCartLine(sessionToken: SessionToken, lineId: OrderLineId): Option[CartView] < (Async & Abort[StorefrontError])
  def clearCart(sessionToken: SessionToken): Unit < (Async & Abort[StorefrontError])
  def applyCartPromo(sessionToken: SessionToken, promoCode: String): CartView < (Async & Abort[StorefrontError])
  def removeCartPromo(sessionToken: SessionToken): Option[CartView] < (Async & Abort[StorefrontError])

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

  /** Stages an upload of exactly `size` bytes owned by the session's shopper and says where to send them; the size
    * is checked against the shopper's limit (B2B limits for signed-in active B2B customers) before any byte is sent.
    */
  def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize,
  ): UploadTicket < (Async & Abort[StorefrontError])

  /** Receives `part` of one of the session shopper's staged uploads (see `ArtworkService.receiveUpload`: parts in
    * order, each of its exact size; the last one assembles and verifies the whole file).
    */
  def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream,
  ): UploadProgress < (Async & Abort[StorefrontError])

  /** Claims `payload.file`'s staged uploads as a draft artwork of the session's shopper. */
  def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int] = None,
      payload: ArtworkUploadPayload,
  ): ArtworkSubmissionView < (Async & Abort[StorefrontError])

  /** Discards one of the session shopper's drafts. A draft still attached to a cart line is kept (the configurator
    * re-opening that line only lets go of it); editing the line deletes it once it is replaced.
    */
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

  /** Claims `payload.file`'s staged uploads as a new revision of one of the customer's order artworks. */
  def reuploadOrderArtwork(
      sessionToken: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload,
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
    companyRegistry: CompanyRegistry,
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
    resolveOptionalCustomer(sessionToken).map(quoteFor(_, cmd, currency, speed, promoCode, lang))

  /** Configures and prices `cmd` for `customerOpt` (B2B agreement prices) or a walk-in guest. */
  private def quoteFor(
      customerOpt: Option[CustomerView],
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      promoCode: Option[String],
      lang: Language,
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
      // One ID draw per matrix: the cell quotes are throw-away previews, each tagged `q-<n>-<row>.<speed>`.
      matrixSeq   <- idSequence.next
      rawRows     <- Async.foreach(sortedQtys.zipWithIndex, concurrency = PriceMatrixConcurrency) { case (qty, rowIdx) =>
                       val qtyCmd = cmd.copy(specs = cmd.specs.copy(quantity = qty))
                       catalogService.configure(qtyCmd).either.flatMap {
                         case Left(_) => Kyo.lift(Option.empty[(PriceMatrixRow, BigDecimal)])
                         case Right(cfgRes) =>
                           val prod         = cfgRes.product
                           val materialIds  = prod.components.toList.map(_.material.id).toSet
                           val finishingOps = prod.components.toList.flatMap(_.finishes).flatMap(sf => StorefrontTranslators.toFinishingOperation(sf.finishType)).toSet
                           for
                             speedResults <- Effects.traverse(orderedSpeeds.zipWithIndex) { case (speed, speedIdx) =>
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
                                                 quote    <- pricingService
                                                               .quote(
                                                                 PriceQuoteCmd(
                                                                   quoteId = QuoteId.unsafe(s"q-$matrixSeq-$rowIdx.$speedIdx"),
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
      validRows    = rawRows.toList.flatten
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
    resolve(sessionToken).map(_.session)

  override def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString,
  ): SignedIn < (Async & Abort[StorefrontError]) =
    upgradeSession(sessionToken)(identityService.loginWithPassword(email, rawPassword))

  override def requestCustomerOtp(identifier: LoginIdentifier, language: Language = Language.En): OtpChallengeView < (Async & Abort[StorefrontError]) =
    identityService.requestCustomerOtp(identifier, language).mapAbort(StorefrontError.IdentityFailure.apply)

  override def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode,
  ): SignedIn < (Async & Abort[StorefrontError]) =
    upgradeSession(sessionToken)(identityService.verifyOtp(challengeId, code))

  override def logout(sessionToken: SessionToken): ShopperSession < Async =
    identityService.logout(sessionToken).andThen(startSession)

  override def lookupCompany(sessionToken: SessionToken, query: String): RegisteredCompany < (Async & Abort[StorefrontError]) =
    validShopperSession(sessionToken) *>
      CompanyRegistry.lookupQuery(companyRegistry, query).mapAbort(StorefrontError.CompanyLookupFailure.apply)

  /** Replaces the caller's session by the one `signIn` issues. Only customers can sign in here: a staff session is
    * revoked straight away and the caller keeps their session. A guest's cart and drafts move to the customer (the
    * guest cart merges into the customer's; lines in another currency are reported, not kept). The previous session
    * is revoked last, so a failed sign-in leaves the caller's session (and drafts) untouched. An expired previous
    * session is not an error: there is simply nothing to carry over.
    */
  private def upgradeSession(previous: SessionToken)(
      signIn: AuthSession < (Async & Abort[IdentityError])
  ): SignedIn < (Async & Abort[StorefrontError]) =
    for
      before   <- identityService.validateSession(previous).orNone
      session  <- signIn.mapAbort(StorefrontError.IdentityFailure.apply)
      to       <- session.shopper match
                    case Some(customer: Shopper.Customer) => Kyo.lift(customer)
                    case _ => identityService.logout(session.token).andThen(Abort.fail(StorefrontError.NotAShopperSession))
      customer <- loadCustomer(session)
      dropped  <- before.flatMap(_.shopper) match
                    case Some(from: Shopper.Guest) =>
                      artworkService.transferDrafts(from, to).andThen(cartService.transferCart(from, to))
                    case _ => Kyo.lift(Nil)
      _        <- identityService.logout(previous)
    yield SignedIn(ShopperSession(session, customer), dropped)

  // ── Cart ───────────────────────────────────────────────────────────────────

  /** Runs a cart operation on the session shopper's cart. */
  private def onCart[A](sessionToken: SessionToken)(f: Shopper => A < (Async & Abort[OrderError])): A < (Async & Abort[StorefrontError]) =
    resolveShopper(sessionToken).map(f(_).mapAbort(StorefrontError.OrderFailure.apply))

  override def getCart(sessionToken: SessionToken): Option[CartView] < (Async & Abort[StorefrontError]) =
    onCart(sessionToken)(cartService.getCart)

  override def addConfiguredProductToCart(
      sessionToken: SessionToken,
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
      quoted <- quoteFor(ctx.customer, cmd, currency, speed, promoCode = None, Language.En)
      lineId <- nextLineId
      owned  <- artworksOfOwn(ctx.shopper, lineId, artworkIds)
      line    = StorefrontTranslators.toCartLine(
                  lineId = lineId,
                  product = quoted.configuration.product,
                  speed = speed,
                  quote = quoted.pricing.effectiveQuote,
                  copies = copies,
                  artworkIds = owned,
                  productionNote = productionNote,
                )
      cart   <- cartService.addLine(ctx.shopper, line).mapAbort(StorefrontError.OrderFailure.apply)
    yield cart

  override def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
  ): CartLineConfiguration < (Async & Abort[StorefrontError]) =
    for
      shopper  <- resolveShopper(sessionToken)
      line     <- cartLine(shopper, lineId)
      configId <- idSequence.next.map(n => ConfigurationId.unsafe(s"cfg-line-$n"))
      explicit  = StorefrontTranslators.toConfigureCmd(configId, line.product, line.runQuantity, line.versionCount)
      cmd      <- withoutDefaultBleed(explicit, line.product.bleed)
      artworks <- Kyo.foreach(line.artworkIds.toList) { (key, artId) =>
                    artworkService.getById(artId).orNone.map(_.map(key -> _))
                  }
    yield CartLineConfiguration(lineId, cmd, line.speed, line.copies, artworks.flatten.toMap, line.productionNote)

  override def updateCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String],
  ): CartView < (Async & Abort[StorefrontError]) =
    for
      ctx      <- resolve(sessionToken)
      existing <- cartLine(ctx.shopper, lineId)
      _        <- verifyDraftOwnership(ctx.shopper, artworkIds)
      quoted   <- quoteFor(ctx.customer, cmd, currency, speed, promoCode = None, Language.En)
      owned    <- artworksOfOwn(ctx.shopper, lineId, artworkIds)
      line      = StorefrontTranslators.toCartLine(
                    lineId = lineId,
                    product = quoted.configuration.product,
                    speed = speed,
                    quote = quoted.pricing.effectiveQuote,
                    copies = existing.copies,
                    artworkIds = owned,
                    productionNote = productionNote,
                  )
      cart     <- cartService.replaceLine(ctx.shopper, line).mapAbort(StorefrontError.OrderFailure.apply)
      // Artworks the edit replaced or removed are referenced by nothing any more.
      _        <- Kyo.foreachDiscard((existing.artworkIds.values.toSet -- owned.values).toList) { artId =>
                    Abort.run[ArtworkError](artworkService.deleteDraft(artId)).unit
                  }
    yield cart

  override def updateCartLineCopies(sessionToken: SessionToken, lineId: OrderLineId, copies: Quantity): CartView < (Async & Abort[StorefrontError]) =
    onCart(sessionToken)(cartService.updateLineCopies(_, lineId, copies))

  override def removeCartLine(sessionToken: SessionToken, lineId: OrderLineId): Option[CartView] < (Async & Abort[StorefrontError]) =
    onCart(sessionToken)(cartService.removeLine(_, lineId))

  override def clearCart(sessionToken: SessionToken): Unit < (Async & Abort[StorefrontError]) =
    onCart(sessionToken)(cartService.clearCart)

  override def applyCartPromo(sessionToken: SessionToken, promoCode: String): CartView < (Async & Abort[StorefrontError]) =
    for
      ctx     <- resolve(sessionToken)
      cart    <- cartService.getCart(ctx.shopper).someOrFail(StorefrontError.OrderFailure(OrderError.EmptyCart))
      eval    <- evaluateCartPromo(promoCode, cart.lines, cart.currency, ctx.customer)
      snap     = AppliedPromoSnapshot(eval.codeId, eval.code, eval.discountNet, eval.freeDelivery)
      updated <- cartService.applyPromo(ctx.shopper, snap).mapAbort(StorefrontError.OrderFailure.apply)
    yield updated

  override def removeCartPromo(sessionToken: SessionToken): Option[CartView] < (Async & Abort[StorefrontError]) =
    onCart(sessionToken)(cartService.removePromo)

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
      loaded                          <- loadCheckoutLines(source, ctx, Kyo.lift(quickPreviewLineId))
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
      loaded                    <- loadCheckoutLines(source, ctx, Kyo.lift(quickPreviewLineId))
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
      checkoutCustomer                <- normalizeCompanyIds(cmd.customer, cmd.billingAddress)
      loaded                          <- loadCheckoutLines(cmd.source, ctx, nextLineId)
      (lines, existingPromoOpt)        = loaded
      nonEmptyLines                   <- NonEmptyChunk.fromIterableOption(lines).orFail(StorefrontError.OrderFailure(OrderError.EmptyCart))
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
                                           // Cart lines were ownership-checked when added; they must not have been claimed since.
                                           case CheckoutSource.FromCart => verifyDrafts(lines.flatMap(_.artworkIds.values))(_.owner.isDraft)
      orderId                         <- nextOrderId
      orderNumber                     <- nextOrderNumber
      orderCustomer                    = customerOpt.fold(checkoutCustomer)(c => checkoutCustomer.copy(customerId = Some(c.id), segment = c.segment))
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
                                           case CheckoutSource.FromCart =>
                                             cartService.clearCart(ctx.shopper)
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

  override def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize,
  ): UploadTicket < (Async & Abort[StorefrontError]) =
    for
      ctx    <- resolve(sessionToken)
      ticket <- artworkService
                  .beginUpload(BeginUploadCmd(UploadOwner.Shopper(ctx.shopper), purpose, fileName, size, uploaderOf(ctx.customer)))
                  .mapAbort(StorefrontError.ArtworkFailure.apply)
    yield ticket

  override def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream,
  ): UploadProgress < (Async & Abort[StorefrontError]) =
    resolveShopper(sessionToken).map { shopper =>
      artworkService.receiveUpload(uploadId, UploadOwner.Shopper(shopper), part, body).mapAbort(StorefrontError.ArtworkFailure.apply)
    }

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
      view  <- artworkService
                 .upload(
                   UploadArtworkCmd(
                     artworkId = artId,
                     owner = ArtworkOwner.Draft(ctx.shopper),
                     componentKey = componentKey,
                     file = payload.file,
                     extractedSpecs = payload.extractedSpecs(trimSize, pageCnt),
                     requirement = Some(req),
                     uploader = uploaderOf(ctx.customer),
                     uploadedBy = UploadOwner.Shopper(ctx.shopper),
                   )
                 )
                 .mapAbort(StorefrontError.ArtworkFailure.apply)
    yield view

  override def deleteDraftArtwork(sessionToken: SessionToken, artworkId: ArtworkId): Unit < (Async & Abort[StorefrontError]) =
    for
      shopper <- resolveShopper(sessionToken)
      _       <- verifyDrafts(List(artworkId))(_.owner == ArtworkOwner.Draft(shopper))
      onCart  <- cartService.getCart(shopper).map(_.exists(_.lines.exists(_.artworkIds.values.exists(_ == artworkId))))
      // Still printed by a cart line: the configurator only lets go of it (an edit that replaces it deletes it).
      _       <- if onCart then Kyo.unit
                 else artworkService.deleteDraft(artworkId).mapAbort(StorefrontError.ArtworkFailure.apply)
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
                 reuploadOrderArtwork(sessionToken, orderId, existing.id, payload)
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
                                  file = payload.file,
                                  extractedSpecs = payload.extractedSpecs(trimSize, pageCnt),
                                  requirement = Some(req),
                                  uploader = uploaderOf(Some(customer)),
                                  uploadedBy = customerUploads(customer),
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
      customer <- requireCustomer(sessionToken)
      order    <- loadOwnedOrder(customer.id, orderId)
      actor     = OrderActor.Customer(Some(customer.id), order.customer.fullName)
      updated  <- orderService.updateLineProductionNote(orderId, lineId, note, actor).mapAbort(StorefrontError.OrderFailure.apply)
    yield updated

  override def reuploadOrderArtwork(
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
      updated  <- artworkService
                    .uploadRevision(
                      UploadRevisionCmd(
                        artworkId = artworkId,
                        file = payload.file,
                        extractedSpecs = payload.extractedSpecs(trimSize, pageCnt),
                        requirement = Some(req),
                        uploader = uploaderOf(Some(customer)),
                        uploadedBy = customerUploads(customer),
                      )
                    )
                    .mapAbort(StorefrontError.ArtworkFailure.apply)
    yield updated

  // ── Private Helpers ────────────────────────────────────────────────────────

  /** The company identifiers typed at checkout, normalised; for a Czech billing address a given IČO / DIČ must be
    * valid (the same rules as customer accounts).
    */
  private def normalizeCompanyIds(
      snapshot: OrderCustomerSnapshot,
      billing: Address,
  ): OrderCustomerSnapshot < Abort[StorefrontError] =
    val czech = CzechBusinessIds.isCzech(billing.countryCode.value)
    def check(raw: Option[NonEmptyString])(validate: String => Either[String, String]) =
      raw match
        case None => Right(None)
        case Some(v) =>
          val compact = CzechBusinessIds.compact(v.value)
          (if czech then validate(compact) else Right(compact)).map(n => Some(NonEmptyString.unsafe(n)))
    val normalized =
      for
        regNo <- check(snapshot.companyRegNo)(Ico(_).map(_.value))
        vatId <- check(snapshot.vatId)(CzechBusinessIds.validateDic)
      yield snapshot.copy(companyRegNo = regNo, vatId = vatId)
    normalized match
      case Right(s)     => s
      case Left(reason) => Abort.fail(StorefrontError.CustomerFailure(CustomerError.InvalidCompanyIdentifier(reason)))

  private def loadOwnedOrder(customerId: CustomerId, orderId: OrderId): OrderView < (Async & Abort[StorefrontError]) =
    for
      order <- orderService.getOrder(orderId).mapAbort(StorefrontError.OrderFailure.apply)
      _     <- Effects.failUnless(order.customer.customerId.contains(customerId))(StorefrontError.OrderNotOwned(orderId))
    yield order

  /** The caller behind a storefront session: the shopper owning cart & drafts, and their session view (with the
    * customer account when signed in).
    */
  private final case class ShopperContext(shopper: Shopper, session: ShopperSession):
    def customer: Option[CustomerView] = session.customer

  private def validShopperSession(sessionToken: SessionToken): (AuthSession, Shopper) < (Async & Abort[StorefrontError]) =
    for
      session <- identityService.validateSession(sessionToken).mapAbort(StorefrontError.IdentityFailure.apply)
      shopper <- session.shopper.orFail(StorefrontError.NotAShopperSession)
    yield (session, shopper)

  /** Just the shopper (no customer lookup): enough for cart and draft calls. */
  private def resolveShopper(sessionToken: SessionToken): Shopper < (Async & Abort[StorefrontError]) =
    validShopperSession(sessionToken).map(_._2)

  private def resolve(sessionToken: SessionToken): ShopperContext < (Async & Abort[StorefrontError]) =
    for
      (session, shopper) <- validShopperSession(sessionToken)
      customer           <- loadCustomer(session)
    yield ShopperContext(shopper, ShopperSession(session, customer))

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

  /** Price-matrix rows (configure + 3 speed quotes each) evaluated in parallel; order is preserved. */
  private val PriceMatrixConcurrency = 8

  /** Line ID used for quick-order lines in options / preview, so repeated previews don't consume the ID sequence. */
  private val quickPreviewLineId: OrderLineId = OrderLineId.unsafe("quick-preview")

  /** Loads the lines to check out. Cart lines carry the server-side price snapshot taken at add-to-cart time;
    * a quick-order item is always re-configured and re-priced here — the client never supplies a price.
    */
  private def loadCheckoutLines(
      source: CheckoutSource,
      ctx: ShopperContext,
      quickLineId: OrderLineId < Async,
  ): ((List[CartLine], Option[AppliedPromoSnapshot])) < (Async & Abort[StorefrontError]) =
    source match
      case CheckoutSource.FromCart =>
        cartService.getCart(ctx.shopper).map(c => (c.fold(Nil)(_.lines), c.flatMap(_.appliedPromo)))
      case CheckoutSource.QuickSingleLine(item) =>
        for
          quoted <- quoteFor(ctx.customer, item.cmd, item.currency, item.speed, promoCode = None, Language.En)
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

  private def uploaderOf(customer: Option[CustomerView]): Uploader =
    if customer.exists(_.isActiveB2b) then Uploader.B2b else Uploader.Standard

  /** The owner of a signed-in customer's staged uploads. */
  private def customerUploads(customer: CustomerView): UploadOwner =
    UploadOwner.Shopper(Shopper.Customer(customer.id))

  private def cartLine(shopper: Shopper, lineId: OrderLineId): CartLine < (Async & Abort[StorefrontError]) =
    cartService.getCart(shopper).map(_.flatMap(_.lines.find(_.lineId == lineId)))
      .someOrFail(StorefrontError.OrderFailure(OrderError.CartLineNotFound(lineId)))

  /** The snapshot keeps the effective bleed; request it only when it differs from the product's default, so the
    * re-opened configuration behaves like the original (e.g. switching to large format picks its larger default).
    */
  private def withoutDefaultBleed(cmd: ConfigureProductCmd, bleed: NonNegativeMm): ConfigureProductCmd < Async =
    val auto = cmd.copy(specs = cmd.specs.copy(bleed = None))
    Abort.run[CatalogError](catalogService.configure(auto)).map {
      case Result.Success(res) if StorefrontTranslators.defaultBleed(res.product) == bleed => auto
      case _                                                                               => cmd
    }

  /** The artworks for cart line `lineId`: each one already backing *another* line of the shopper's cart (a line
    * copied as an alternative) is replaced by a copy, because an artwork belongs to exactly one line.
    */
  private def artworksOfOwn(
      shopper: Shopper,
      lineId: OrderLineId,
      artworkIds: Map[ComponentKey, ArtworkId],
  ): Map[ComponentKey, ArtworkId] < (Async & Abort[StorefrontError]) =
    cartService.getCart(shopper).map { cartOpt =>
      val taken = cartOpt.toList.flatMap(_.lines).filterNot(_.lineId == lineId).flatMap(_.artworkIds.values).toSet
      Kyo.foreach(artworkIds.toList) { (key, artId) =>
        if !taken(artId) then Kyo.lift(key -> artId)
        else
          nextArtworkId.map(copyId =>
            artworkService.copyDraft(artId, copyId).mapAbort(StorefrontError.ArtworkFailure.apply).map(v => key -> v.id)
          )
      }.map(_.toMap)
    }

  /** Fails with `DraftArtworkNotOwned` unless every artwork exists and satisfies `allowed`. Unknown ids fail the same
    * way as foreign ones, so the check does not reveal which artwork ids exist.
    */
  private def verifyDrafts(artworkIds: Iterable[ArtworkId])(
      allowed: ArtworkSubmissionView => Boolean
  ): Unit < (Async & Abort[StorefrontError]) =
    Kyo.foreachDiscard(artworkIds.toList) { artId =>
      artworkService.getById(artId).orNone.map(view => Effects.failUnless(view.exists(allowed))(StorefrontError.DraftArtworkNotOwned(artId)))
    }

  /** Every artwork must be a draft of `shopper` uploaded for the component it is attached to. */
  private def verifyDraftOwnership(shopper: Shopper, artworkIds: Map[ComponentKey, ArtworkId]): Unit < (Async & Abort[StorefrontError]) =
    Kyo.foreachDiscard(artworkIds.toList) { (componentKey, artId) =>
      verifyDrafts(List(artId))(v => v.componentKey == componentKey && v.owner == ArtworkOwner.Draft(shopper))
    }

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
      companyRegistry: CompanyRegistry,
      currencyConversion: CurrencyConversionService = CurrencyConversionService.make(),
  ): StorefrontFacade =
    new StorefrontFacadeLive(
      catalog, pricing, customers, identity, artwork, carts, checkoutOptions, orders, manufacturing, idSequence,
      companyRegistry, currencyConversion,
    )

