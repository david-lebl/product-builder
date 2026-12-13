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
import zio.*
import java.time.ZoneOffset

/** The storefront BFF implementation over the bounded contexts' public inbound ports (see [[StorefrontFacade]]). */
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
    designService: DesignService,
    productionService: DesignProductionService,
    idSequence: IdSequence,
    companyRegistry: CompanyRegistry,
    currencyConversion: CurrencyConversionService = CurrencyConversionService.make()
) extends StorefrontFacade:

  override def getCatalog: UIO[ProductCatalog] =
    catalogService.getCatalog

  override def listShowcaseListings: UIO[List[ShowcaseListing]] =
    catalogService.getCatalog.map { cat =>
      cat.showcases.values.toList
        .filter(sc => sc.enabled && cat.categories.get(sc.categoryId).exists(_.enabled))
        .sortBy(_.sortOrder)
    }

  override def getExchangeRate(from: Currency, to: Currency): IO[StorefrontError, ExchangeRateQuote] =
    currencyConversion.getExchangeRate(from, to)

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId]
  ): IO[StorefrontError, List[Finish]] =
    catalogService
      .compatibleFinishes(categoryId, componentKey, materialId, printingMethodId, alreadySelectedFinishIds)
      .mapError(StorefrontError.CatalogFailure.apply)

  override def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): IO[StorefrontError, Map[FinishType, BigDecimal]] =
    catalogService
      .finishParameterLimits(categoryId, componentKey, materialId, printingMethodId)
      .mapError(StorefrontError.CatalogFailure.apply)

  override def configureAndQuote(
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      sessionToken: Option[SessionToken],
      promoCode: Option[String],
      lang: Language
  ): IO[StorefrontError, ProductBuilderQuoteResult] =
    resolveOptionalCustomer(sessionToken).flatMap(quoteFor(_, cmd, currency, speed, promoCode, lang))

  /** Configures and prices `cmd` for `customerOpt` (B2B agreement prices) or a walk-in guest. */
  private def quoteFor(
      customerOpt: Option[CustomerView],
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      promoCode: Option[String],
      lang: Language
  ): IO[StorefrontError, ProductBuilderQuoteResult] =
    val pricingCurrency = if currency == Currency.EUR then Currency.CZK else currency
    for
      catalog <- catalogService.getCatalog
      cfgRes  <- catalogService.configure(cmd).mapError(StorefrontError.CatalogFailure.apply)
      subject = StorefrontTranslators.toPricingSubject(cfgRes.product, speed)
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
            promoCode = promoCode
          )
        )
        .mapError(StorefrontError.PricingFailure.apply)
      walkInQOpt <- customerOpt match
        case None    => ZIO.succeed(None)
        case Some(_) =>
          for
            baseQId <- nextQuoteId
            baseQ   <- pricingService
              .quote(
                PriceQuoteCmd(
                  quoteId = baseQId,
                  subject = subject,
                  currency = pricingCurrency,
                  promoCode = promoCode
                )
              )
              .mapError(StorefrontError.PricingFailure.apply)
          yield Some(baseQ)
      dualPricing = buildDualPriceQuote(effectiveQ, walkInQOpt)
      speedOpts <- evaluateSpeedOptions(cfgRes.product, pricingCurrency)
      localized = ChargeFormatter.formatQuote(effectiveQ, catalog, lang)
      rawResult = ProductBuilderQuoteResult(cfgRes, dualPricing, speedOpts, localized)
      converted <- currencyConversion.convertQuoteResult(rawResult, currency)
    yield converted

  override def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed,
      specsOverride: Option[ProductSpecs],
      sessionToken: Option[SessionToken],
      lang: Language
  ): IO[StorefrontError, ProductBuilderQuoteResult] =
    for
      cat    <- catalogService.getCategory(categoryId).mapError(StorefrontError.CatalogFailure.apply)
      preset <- (cat.presets.find(_.id == presetId)).orFail(StorefrontError.PresetNotFound(categoryId, presetId))
      seq    <- idSequence.next
      cmd = StorefrontTranslators.presetToConfigureCmd(
        configId = ConfigurationId.unsafe(s"cfg-${presetId.value}-$seq"),
        categoryId = categoryId,
        preset = preset,
        specsOverride = specsOverride
      )
      res <- configureAndQuote(cmd, currency, speed, sessionToken, promoCode = None, lang = lang)
    yield res

  override def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken],
      promoCode: Option[String]
  ): IO[StorefrontError, PriceMatrix] =
    val pricingCurrency = if currency == Currency.EUR then Currency.CZK else currency
    val orderedSpeeds   = List(ManufacturingSpeed.Economy, ManufacturingSpeed.Standard, ManufacturingSpeed.Express)
    val sortedQtys      =
      val raw = if quantities.nonEmpty then quantities else PriceMatrixTiers.forAnchor(cmd.specs.quantity.value)
      raw.distinctBy(_.value).sortBy(_.value).take(12)

    for
      customerOpt <- resolveOptionalCustomer(sessionToken)
      // One ID draw per matrix: the cell quotes are throw-away previews, each tagged `q-<n>-<row>.<speed>`.
      matrixSeq <- idSequence.next
      rawRows   <- ZIO
        .foreachPar(sortedQtys.zipWithIndex) { case (qty, rowIdx) =>
          val qtyCmd = cmd.copy(specs = cmd.specs.copy(quantity = qty))
          catalogService.configure(qtyCmd).either.flatMap {
            case Left(_)       => ZIO.succeed(Option.empty[(PriceMatrixRow, BigDecimal)])
            case Right(cfgRes) =>
              val prod         = cfgRes.product
              val materialIds  = prod.components.toList.map(_.material.id).toSet
              val finishingOps = prod.components.toList
                .flatMap(_.finishes)
                .flatMap(sf => StorefrontTranslators.toFinishingOperation(sf.finishType))
                .toSet
              for speedResults <- Effects.traverse(orderedSpeeds.zipWithIndex) { case (speed, speedIdx) =>
                  val subject = StorefrontTranslators.toPricingSubject(prod, speed)
                  for
                    availRes <- manufacturingService
                      .checkSpeedAvailability(
                        categoryId = prod.categoryId,
                        speed = speed,
                        quantity = prod.specs.quantity,
                        componentCount = prod.components.size,
                        materialIds = materialIds,
                        finishingOps = finishingOps
                      )
                      .either
                    quote <- pricingService
                      .quote(
                        PriceQuoteCmd(
                          quoteId = QuoteId.unsafe(s"q-$matrixSeq-$rowIdx.$speedIdx"),
                          subject = subject,
                          currency = pricingCurrency,
                          customerId = customerOpt.map(_.id),
                          customerTier = customerOpt.map(_.tier),
                          customerSegment = customerOpt.map(_.segment),
                          promoCode = promoCode
                        )
                      )
                      .mapError(StorefrontError.PricingFailure.apply)
                    (avail, reason) = availRes match
                      case Right(_)  => (true, None)
                      case Left(err) => (false, Some(err.reason))
                    qDiv      = BigDecimal(qty.value.max(1))
                    unitNet   = Money(quote.netTotal.value / qDiv).rounded
                    unitGross = Money(quote.grossTotal.value / qDiv).rounded
                  yield (
                    PriceMatrixCell(speed, avail, reason, quote.netTotal, quote.grossTotal, unitNet, unitGross),
                    quote.volumeMultiplier,
                    quote.netTotal.value / qDiv
                  )
                }
              yield
                val cells    = speedResults.map(_._1)
                val stdEntry =
                  speedResults.find(_._1.speed == ManufacturingSpeed.Standard).orElse(speedResults.headOption)
                val volMult      = stdEntry.map(_._2).getOrElse(BigDecimal(1))
                val exactUnitNet = stdEntry.map(_._3).getOrElse(BigDecimal(0))
                Some((PriceMatrixRow(qty, cells, volMult, savingsVsSmallestPercent = None), exactUnitNet))
          }
        }
        .withParallelism(PriceMatrixConcurrency)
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
      rawMatrix = PriceMatrix(pricingCurrency, orderedSpeeds, rowsWithSav)
      converted <- currencyConversion.convertPriceMatrix(rawMatrix, currency)
    yield converted

  // ── Auth ───────────────────────────────────────────────────────────────────

  override def startSession: UIO[ShopperSession] =
    identityService.startGuestSession.map(ShopperSession(_, None))

  override def currentSession(sessionToken: SessionToken): IO[StorefrontError, ShopperSession] =
    resolve(sessionToken).map(_.session)

  override def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): IO[StorefrontError, SignedIn] =
    upgradeSession(sessionToken)(identityService.loginWithPassword(email, rawPassword))

  override def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): IO[StorefrontError, OtpChallengeView] =
    identityService.requestCustomerOtp(identifier, language).mapError(StorefrontError.IdentityFailure.apply)

  override def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): IO[StorefrontError, SignedIn] =
    upgradeSession(sessionToken)(identityService.verifyOtp(challengeId, code))

  override def logout(sessionToken: SessionToken): UIO[ShopperSession] =
    identityService.logout(sessionToken).zipRight(startSession)

  override def lookupCompany(
      sessionToken: SessionToken,
      query: String
  ): IO[StorefrontError, RegisteredCompany] =
    validShopperSession(sessionToken) *>
      CompanyRegistry.lookupQuery(companyRegistry, query).mapError(StorefrontError.CompanyLookupFailure.apply)

  /** Replaces the caller's session by the one `signIn` issues. Only customers can sign in here: a staff session is
    * revoked straight away and the caller keeps their session. A guest's cart and drafts move to the customer (the
    * guest cart merges into the customer's; lines in another currency are reported, not kept). The previous session
    * is revoked last, so a failed sign-in leaves the caller's session (and drafts) untouched. An expired previous
    * session is not an error: there is simply nothing to carry over.
    */
  private def upgradeSession(previous: SessionToken)(
      signIn: IO[IdentityError, AuthSession]
  ): IO[StorefrontError, SignedIn] =
    for
      before  <- identityService.validateSession(previous).orNone
      session <- signIn.mapError(StorefrontError.IdentityFailure.apply)
      to      <- session.shopper match
        case Some(customer: Shopper.Customer) => ZIO.succeed(customer)
        case _ => identityService.logout(session.token).zipRight(ZIO.fail(StorefrontError.NotAShopperSession))
      customer <- loadCustomer(session)
      dropped  <- before.flatMap(_.shopper) match
        case Some(from: Shopper.Guest) =>
          artworkService.transferDrafts(from, to) *>
            designService.transferDesigns(from, to) *>
            cartService.transferCart(from, to)
        case _ => ZIO.succeed(Nil)
      _ <- identityService.logout(previous)
    yield SignedIn(ShopperSession(session, customer), dropped)

  // ── Cart ───────────────────────────────────────────────────────────────────

  /** Runs a cart operation on the session shopper's cart. */
  private def onCart[A](sessionToken: SessionToken)(
      f: Shopper => IO[OrderError, A]
  ): IO[StorefrontError, A] =
    resolveShopper(sessionToken).flatMap(f(_).mapError(StorefrontError.OrderFailure.apply))

  override def getCart(sessionToken: SessionToken): IO[StorefrontError, Option[CartView]] =
    onCart(sessionToken)(cartService.getCart)

  override def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      copies: Quantity,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): IO[StorefrontError, CartView] =
    for
      ctx    <- resolve(sessionToken)
      _      <- verifyDraftOwnership(ctx.shopper, artworkIds)
      quoted <- quoteFor(ctx.customer, cmd, currency, speed, promoCode = None, Language.En)
      lineId <- nextLineId
      owned  <- artworksOfOwn(ctx.shopper, lineId, artworkIds)
      line = StorefrontTranslators.toCartLine(
        lineId = lineId,
        product = quoted.configuration.product,
        speed = speed,
        quote = quoted.pricing.effectiveQuote,
        copies = copies,
        artworkIds = owned,
        productionNote = productionNote
      )
      cart <- cartService.addLine(ctx.shopper, line).mapError(StorefrontError.OrderFailure.apply)
    yield cart

  override def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): IO[StorefrontError, CartLineConfiguration] =
    for
      shopper  <- resolveShopper(sessionToken)
      line     <- cartLine(shopper, lineId)
      configId <- idSequence.next.map(n => ConfigurationId.unsafe(s"cfg-line-$n"))
      explicit = StorefrontTranslators.toConfigureCmd(configId, line.product, line.runQuantity, line.versionCount)
      cmd      <- withoutDefaultBleed(explicit, line.product.bleed)
      artworks <- ZIO.foreach(line.artworkIds.toList) { (key, artId) =>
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
      productionNote: Option[String]
  ): IO[StorefrontError, CartView] =
    for
      ctx      <- resolve(sessionToken)
      existing <- cartLine(ctx.shopper, lineId)
      _        <- verifyDraftOwnership(ctx.shopper, artworkIds)
      quoted   <- quoteFor(ctx.customer, cmd, currency, speed, promoCode = None, Language.En)
      owned    <- artworksOfOwn(ctx.shopper, lineId, artworkIds)
      line = StorefrontTranslators.toCartLine(
        lineId = lineId,
        product = quoted.configuration.product,
        speed = speed,
        quote = quoted.pricing.effectiveQuote,
        copies = existing.copies,
        artworkIds = owned,
        productionNote = productionNote
      )
      cart <- cartService.replaceLine(ctx.shopper, line).mapError(StorefrontError.OrderFailure.apply)
      // Artworks the edit replaced or removed are referenced by nothing any more.
      _ <- ZIO.foreachDiscard((existing.artworkIds.values.toSet -- owned.values).toList) { artId =>
        (artworkService.deleteDraft(artId)).either.unit
      }
    yield cart

  override def updateCartLineCopies(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      copies: Quantity
  ): IO[StorefrontError, CartView] =
    onCart(sessionToken)(cartService.updateLineCopies(_, lineId, copies))

  override def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): IO[StorefrontError, Option[CartView]] =
    onCart(sessionToken)(cartService.removeLine(_, lineId))

  override def clearCart(sessionToken: SessionToken): IO[StorefrontError, Unit] =
    onCart(sessionToken)(cartService.clearCart)

  override def applyCartPromo(
      sessionToken: SessionToken,
      promoCode: String
  ): IO[StorefrontError, CartView] =
    for
      ctx  <- resolve(sessionToken)
      cart <- cartService.getCart(ctx.shopper).someOrFail(StorefrontError.OrderFailure(OrderError.EmptyCart))
      eval <- evaluateCartPromo(promoCode, cart.lines, cart.currency, ctx.customer)
      snap = AppliedPromoSnapshot(eval.codeId, eval.code, eval.discountNet, eval.freeDelivery)
      updated <- cartService.applyPromo(ctx.shopper, snap).mapError(StorefrontError.OrderFailure.apply)
    yield updated

  override def removeCartPromo(sessionToken: SessionToken): IO[StorefrontError, Option[CartView]] =
    onCart(sessionToken)(cartService.removePromo)

  // ── Checkout & Order History ───────────────────────────────────────────────

  override def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String]
  ): IO[StorefrontError, CheckoutOptionsView] =
    for
      ctx <- resolve(sessionToken)
      customerOpt = ctx.customer
      loaded <- loadCheckoutLines(source, ctx, ZIO.succeed(quickPreviewLineId))
      (lines, existingPromoOpt) = loaded
      effectivePromoOpt <- resolveEffectivePromo(promoCode, existingPromoOpt, lines, currency, customerOpt)
      itemsNet     = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      totalWeight  = aggregateWeights(lines)
      freeDelivery = effectivePromoOpt.exists(_.freeDelivery)
      deliveryOptions <- checkoutOptionsService.availableDeliveryOptions(currency, itemsNet, totalWeight, freeDelivery)
      (invoiceApproved, invoiceDueOpt) = invoiceEligibility(customerOpt)
      paymentOptions <- checkoutOptionsService.availablePaymentOptions(invoiceApproved)
      orderedShippings = customerOpt.fold(Nil) { c =>
        c.defaultShippingIndex match
          case Some(idx) if idx >= 0 && idx < c.shippingAddresses.size =>
            c.shippingAddresses(idx) :: c.shippingAddresses.patch(idx, Nil, 1)
          case _ => c.shippingAddresses
      }
      prefill = CheckoutPrefill(
        customer = customerOpt,
        billingAddress = customerOpt.map(_.billingAddress),
        shippingAddresses = orderedShippings,
        invoiceApproved = invoiceApproved,
        invoiceDueDays = invoiceDueOpt
      )
    yield CheckoutOptionsView(prefill, deliveryOptions, paymentOptions)

  override def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String]
  ): IO[StorefrontError, CheckoutPreview] =
    for
      ctx <- resolve(sessionToken)
      customerOpt = ctx.customer
      loaded <- loadCheckoutLines(source, ctx, ZIO.succeed(quickPreviewLineId))
      (lines, existingPromoOpt) = loaded
      effectivePromoOpt <- resolveEffectivePromo(promoCode, existingPromoOpt, lines, currency, customerOpt)
      itemsNet     = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      totalWeight  = aggregateWeights(lines)
      freeDelivery = effectivePromoOpt.exists(_.freeDelivery)
      deliveryOpt <- Effects.traverse(deliveryChoice) { choice =>
        checkoutOptionsService
          .resolveDelivery(choice, currency, itemsNet, totalWeight, freeDelivery)
          .mapError(StorefrontError.OrderFailure.apply)
      }
      promoDisc          = effectivePromoOpt.map(_.discountNet).getOrElse(Money.zero).atMost(itemsNet).rounded
      discountedNet      = (itemsNet - promoDisc).rounded
      linesTax           = computeLinesTax(lines, itemsNet, discountedNet)
      (shipNet, shipTax) = deliveryOpt match
        case Some(DeliverySelection.Courier(_, _, feeNet, taxRate)) =>
          (feeNet.rounded, taxRate.taxOnNet(feeNet))
        case _ => (Money.zero, Money.zero)
      totalTax   = (linesTax + shipTax).rounded
      grandGross = (discountedNet + shipNet + totalTax).rounded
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
      totalWeightGrams = totalWeight
    )

  override def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): IO[StorefrontError, CheckoutConfirmation] =
    for
      ctx <- resolve(sessionToken)
      customerOpt = ctx.customer
      checkoutCustomer <- normalizeCompanyIds(cmd.customer, cmd.billingAddress)
      loaded           <- loadCheckoutLines(cmd.source, ctx, nextLineId)
      (lines, existingPromoOpt) = loaded
      nonEmptyLines <- NonEmptyChunk
        .fromIterableOption(lines)
        .orFail(StorefrontError.OrderFailure(OrderError.EmptyCart))
      currency = nonEmptyLines.head.price.currency
      effectivePromoOpt <- resolveEffectivePromo(cmd.promoCode, existingPromoOpt, lines, currency, customerOpt)
      itemsNet     = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      totalWeight  = aggregateWeights(lines)
      freeDelivery = effectivePromoOpt.exists(_.freeDelivery)
      delivery <- checkoutOptionsService
        .resolveDelivery(cmd.deliveryChoice, currency, itemsNet, totalWeight, freeDelivery)
        .mapError(StorefrontError.OrderFailure.apply)
      (invoiceApproved, invoiceDueOpt) = invoiceEligibility(customerOpt)
      payOpts   <- checkoutOptionsService.availablePaymentOptions(invoiceApproved)
      chosenPay <- (payOpts
        .find(_.method == cmd.paymentMethod))
        .orFail(StorefrontError.PaymentMethodNotAllowed(cmd.paymentMethod, "Unknown payment method"))
      _ <- Effects.failUnless(chosenPay.available)(
        StorefrontError.PaymentMethodNotAllowed(
          cmd.paymentMethod,
          chosenPay.unavailableReason.getOrElse("Not available")
        )
      )
      // Fail before placing the order: every attached artwork must still be an unclaimed draft of the caller,
      // and any Design Studio artwork must have its source design on the server with all used photos uploaded.
      _ <- cmd.source match
        case CheckoutSource.QuickSingleLine(item) => verifyDraftOwnership(ctx.shopper, item.artworkIds)
        // Cart lines were ownership-checked when added; they must not have been claimed since.
        case CheckoutSource.FromCart => verifyDrafts(lines.flatMap(_.artworkIds.values))(_.owner.isDraft)
      attachedArtworks <- ZIO
        .foreach(nonEmptyLines.toList.zipWithIndex) { case (line, lineIdx) =>
          ZIO.foreach(line.artworkIds.toList) { case (compKey, artId) =>
            artworkService
              .getById(artId)
              .mapError(StorefrontError.ArtworkFailure.apply)
              .map(art => (line, lineIdx, compKey, art))
          }
        }
        .map(_.flatten)
      _ <- ZIO.foreachDiscard(attachedArtworks) { case (_, _, _, art) =>
        art.source match
          case ArtworkSource.DesignStudio(designId, _) =>
            designService
              .get(designId, ctx.shopper)
              .mapError(StorefrontError.DesignFailure.apply)
              .flatMap { proj =>
                val pending = DesignOps.pruneAssets(proj.document).pendingUploads
                Effects.failWhen(pending.nonEmpty)(
                  StorefrontError.DesignFailure(DesignError.PendingAssetUploads(designId, pending.map(_.id).toList))
                )
              }
          case ArtworkSource.CustomerUpload => ZIO.unit
      }
      orderId     <- nextOrderId
      orderNumber <- nextOrderNumber
      orderCustomer = customerOpt.fold(checkoutCustomer)(c =>
        checkoutCustomer.copy(customerId = Some(c.id), segment = c.segment)
      )
      order <- orderService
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
            appliedPromo = effectivePromoOpt
          )
        )
        .mapError(StorefrontError.OrderFailure.apply)
      // Transfer any draft artworks attached during configuration to their permanent OrderLineRef owners
      // and freeze immutable DesignSnapshots + auto-generate default manufacturing PDFs for Design Studio items.
      _ <- ZIO.foreachDiscard(attachedArtworks) { case (line, lineIdx, compKey, art) =>
        for
          _ <- artworkService
            .reassignOwner(art.id, ArtworkOwner.OrderLineRef(order.id, lineIdx))
            .mapError(StorefrontError.ArtworkFailure.apply)
          _ <- art.source match
            case ArtworkSource.DesignStudio(designId, _) =>
              for
                snapId <- nextDesignSnapshotId
                snap   <- designService
                  .createSnapshot(
                    CreateSnapshotCmd(snapId, designId, ctx.shopper, order.id, lineIdx, compKey, art.id)
                  )
                  .mapError(StorefrontError.DesignFailure.apply)
                _ <- artworkService
                  .attachDesignSnapshot(art.id, snap.id)
                  .mapError(StorefrontError.ArtworkFailure.apply)
                outId <- nextProductionOutputId
                profile  = ProductionProfiles.recommendFor(snap.document)
                hasWhite = line.product
                  .component(compKey)
                  .ink
                  .exists(i =>
                    i.front.specialInks.contains(SideInkSnapshot.SpecialInk.White) ||
                      i.back.specialInks.contains(SideInkSnapshot.SpecialInk.White)
                  )
                // Enqueue default manufacturing PDF in the background (`Queued`); checkout never blocks on rendering.
                _ <- (
                  productionService
                    .enqueue(
                      GenerateProductionPdfCmd(
                        outputId = outId,
                        snapshotId = snap.id,
                        profileId = profile.id,
                        requestedBy = None,
                        includeWhiteUnderprint = hasWhite
                      )
                    )
                  )
                  .either
                  .map {
                    case Right(_) => ZIO.unit
                    case other    =>
                      ZIO.logWarning(s"Enqueueing manufacturing PDF for snapshot '${snap.id.value}' failed: $other")
                  }
              yield ()
            case ArtworkSource.CustomerUpload => ZIO.unit
        yield ()
      }
      _ <- ZIO.foreachDiscard(effectivePromoOpt)(p =>
        pricingService.redeemPromoCode(p.codeId).mapError(StorefrontError.PricingFailure.apply)
      )
      _ <- cmd.source match
        case CheckoutSource.FromCart =>
          cartService.clearCart(ctx.shopper)
        case CheckoutSource.QuickSingleLine(_) =>
          ZIO.unit
      instructions <- checkoutOptionsService.generatePaymentInstructions(
        orderNumber = order.orderNumber,
        method = cmd.paymentMethod,
        grandTotalGross = order.totals.grandTotalGross,
        currency = order.totals.currency,
        invoiceDueDays = invoiceDueOpt
      )
    yield CheckoutConfirmation(order, instructions)

  override def listMyOrders(sessionToken: SessionToken): IO[StorefrontError, List[OrderView]] =
    for
      customer <- requireCustomer(sessionToken)
      orders   <- orderService.listOrdersByCustomer(customer.id)
    yield orders

  override def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): IO[StorefrontError, CustomerView] =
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
              NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}")
            )
          )
        )
        .mapError(StorefrontError.CustomerFailure.apply)
    yield updated

  override def getOrder(
      sessionToken: SessionToken,
      access: OrderAccess
  ): IO[StorefrontError, OrderView] =
    openOrder(sessionToken, access).map(_.order)

  override def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): IO[StorefrontError, OrderView] =
    for
      customer <- requireCustomer(sessionToken)
      actor = OrderActor.Customer(
        Some(customer.id),
        NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}")
      )
      linked <- orderService
        .linkGuestOrderToCustomer(key, customer.id, actor)
        .mapError(StorefrontError.OrderFailure.apply)
    yield linked

  override def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): IO[StorefrontError, PaymentInstructions] =
    for
      opened <- openOrder(sessionToken, access)
      order       = opened.order
      (_, dueOpt) = invoiceEligibility(opened.owner)
      instr <- checkoutOptionsService.generatePaymentInstructions(
        orderNumber = order.orderNumber,
        method = order.payment.method,
        grandTotalGross = order.totals.grandTotalGross,
        currency = order.totals.currency,
        invoiceDueDays = dueOpt
      )
    yield instr

  override def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): IO[StorefrontError, UploadTicket] =
    for
      ctx    <- resolve(sessionToken)
      ticket <- artworkService
        .beginUpload(
          BeginUploadCmd(UploadOwner.Shopper(ctx.shopper), purpose, fileName, size, uploaderOf(ctx.customer))
        )
        .mapError(StorefrontError.ArtworkFailure.apply)
    yield ticket

  override def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): IO[StorefrontError, UploadProgress] =
    resolveShopper(sessionToken).flatMap { shopper =>
      artworkService
        .receiveUpload(uploadId, UploadOwner.Shopper(shopper), part, body)
        .mapError(StorefrontError.ArtworkFailure.apply)
    }

  override def uploadDraftArtwork(
      sessionToken: SessionToken,
      componentKey: ComponentKey,
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int],
      payload: ArtworkUploadPayload
  ): IO[StorefrontError, ArtworkSubmissionView] =
    val trimSize = payload.trimSizeOverride.getOrElse(expectedTrimSize)
    val pageCnt  = payload.pageCount.orElse(expectedPageCount).getOrElse(1)
    val req      = buildPreflightRequirement(expectedTrimSize, expectedPageCount, orderedBleed = None)
    for
      ctx    <- resolve(sessionToken)
      source <- payload.designId match
        case Some(designId) =>
          designService
            .get(designId, ctx.shopper)
            .mapError(StorefrontError.DesignFailure.apply)
            .as(ArtworkSource.DesignStudio(designId, None))
        case None => ZIO.succeed(ArtworkSource.CustomerUpload)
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
            source = source
          )
        )
        .mapError(StorefrontError.ArtworkFailure.apply)
    yield view

  override def deleteDraftArtwork(
      sessionToken: SessionToken,
      artworkId: ArtworkId
  ): IO[StorefrontError, Unit] =
    for
      shopper <- resolveShopper(sessionToken)
      _       <- verifyDrafts(List(artworkId))(_.owner == ArtworkOwner.Draft(shopper))
      onCart  <- cartService.getCart(shopper).map(_.exists(_.lines.exists(_.artworkIds.values.exists(_ == artworkId))))
      // Still printed by a cart line: the configurator only lets go of it (an edit that replaces it deletes it).
      _ <-
        if onCart then ZIO.unit
        else artworkService.deleteDraft(artworkId).mapError(StorefrontError.ArtworkFailure.apply)
    yield ()

  override def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): IO[StorefrontError, List[ArtworkSubmissionView]] =
    for
      opened <- openOrder(sessionToken, access)
      orderId = opened.order.id
      byIdx <- Effects.traverse(opened.order.lines.toList.indices.toList) { idx =>
        artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, idx))
      }
    yield byIdx.flatten

  override def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): IO[StorefrontError, ArtworkSubmissionView] =
    for
      opened <- openOrder(sessionToken, access)
      order   = opened.order
      orderId = order.id
      _ <- Effects.failUnless(order.status.allowsCustomerArtworkUpload)(
        StorefrontError.OrderAlreadyAcceptedForArtwork(orderId, order.status)
      )
      line <- order.lines
        .lift(lineIndex)
        .orFail(
          StorefrontError.OrderFailure(OrderError.OrderLineNotFound(orderId, OrderLineId.unsafe(s"index-$lineIndex")))
        )
      existingList <- artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, lineIndex))
      existingOpt = existingList.find(_.componentKey == componentKey)
      res <- existingOpt match
        case Some(existing) =>
          reviseOrderArtwork(opened, existing.id, payload)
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
                  uploader = opened.uploader,
                  uploadedBy = opened.uploadedBy
                )
              )
              .mapError(StorefrontError.ArtworkFailure.apply)
            _ <- orderService
              .attachArtwork(orderId, lineIndex, componentKey, artId)
              .mapError(StorefrontError.OrderFailure.apply)
          yield view
    yield res

  override def updateOrderLineProductionNote(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineId: OrderLineId,
      note: Option[String]
  ): IO[StorefrontError, OrderView] =
    for
      opened <- openOrder(sessionToken, access)
      order = opened.order
      actor = OrderActor.Customer(order.customer.customerId, order.customer.fullName)
      updated <- orderService
        .updateLineProductionNote(order.id, lineId, note, actor)
        .mapError(StorefrontError.OrderFailure.apply)
    yield updated

  override def reuploadOrderArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): IO[StorefrontError, ArtworkSubmissionView] =
    openOrder(sessionToken, access).flatMap(reviseOrderArtwork(_, artworkId, payload))

  /** A new revision of one of `opened`'s artworks: before acceptance, or later when prepress asked for a new file. */
  private def reviseOrderArtwork(
      opened: OpenedOrder,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): IO[StorefrontError, ArtworkSubmissionView] =
    val order = opened.order
    for
      existing <- artworkService.getById(artworkId).mapError(StorefrontError.ArtworkFailure.apply)
      _        <- existing.owner match
        case ArtworkOwner.OrderLineRef(oid, _) if oid == order.id => ZIO.unit
        case _                                                    => ZIO.fail(StorefrontError.OrderNotOwned(order.id))
      needsRevision = existing.status match
        case ArtworkStatus.ChangesRequested(_) | ArtworkStatus.PreflightFailed => true
        case _                                                                 => false
      canUpload = order.status.allowsCustomerArtworkUpload || (!order.status.isTerminal && needsRevision)
      _ <- Effects.failUnless(canUpload)(StorefrontError.OrderAlreadyAcceptedForArtwork(order.id, order.status))
      lineOpt = existing.owner match
        case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
        case _                                 => None
      compOpt  = lineOpt.map(_.product.component(existing.componentKey))
      expTrim  = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
      trimSize = payload.trimSizeOverride.getOrElse(expTrim)
      pageCnt  = payload.pageCount.getOrElse(existing.latestRevision.extractedSpecs.pageCount)
      req      = buildPreflightRequirement(
        expTrim,
        Some(existing.latestRevision.extractedSpecs.pageCount),
        lineOpt.map(_.product.bleed)
      )
      updated <- artworkService
        .uploadRevision(
          UploadRevisionCmd(
            artworkId = artworkId,
            file = payload.file,
            extractedSpecs = payload.extractedSpecs(trimSize, pageCnt),
            requirement = Some(req),
            uploader = opened.uploader,
            uploadedBy = opened.uploadedBy
          )
        )
        .mapError(StorefrontError.ArtworkFailure.apply)
    yield updated

  // ── Private Helpers ────────────────────────────────────────────────────────

  /** The company identifiers typed at checkout, normalised; for a Czech billing address a given IČO / DIČ must be
    * valid (the same rules as customer accounts).
    */
  private def normalizeCompanyIds(
      snapshot: OrderCustomerSnapshot,
      billing: Address
  ): IO[StorefrontError, OrderCustomerSnapshot] =
    val czech = CzechBusinessIds.isCzech(billing.countryCode.value)
    def check(raw: Option[NonEmptyString])(validate: String => Either[String, String]) =
      raw match
        case None    => Right(None)
        case Some(v) =>
          val compact = CzechBusinessIds.compact(v.value)
          (if czech then validate(compact) else Right(compact)).map(n => Some(NonEmptyString.unsafe(n)))
    val normalized =
      for
        regNo <- check(snapshot.companyRegNo)(Ico(_).map(_.value))
        vatId <- check(snapshot.vatId)(CzechBusinessIds.validateDic)
      yield snapshot.copy(companyRegNo = regNo, vatId = vatId)
    normalized match
      case Right(s)     => ZIO.succeed(s)
      case Left(reason) => ZIO.fail(StorefrontError.CustomerFailure(CustomerError.InvalidCompanyIdentifier(reason)))

  /** An order the caller opened, with who acts on it: uploads are the session shopper's, made with their limits. */
  private final case class OpenedOrder(ctx: ShopperContext, order: OrderView):
    /** The signed-in customer when the order is theirs; `None` for a guest order (even when opened signed in). */
    def owner: Option[CustomerView] = ctx.customer.filter(c => order.customer.customerId.contains(c.id))
    def uploader: Uploader          = uploaderOf(ctx.customer)
    def uploadedBy: UploadOwner     = UploadOwner.Shopper(ctx.shopper)

  /** Opens the order `access` names: one of the signed-in customer's own orders, or the guest order of a link (any
    * storefront session may follow a link; holding it is the authorisation).
    */
  private def openOrder(
      sessionToken: SessionToken,
      access: OrderAccess
  ): IO[StorefrontError, OpenedOrder] =
    resolve(sessionToken).flatMap { ctx =>
      val order: IO[StorefrontError, OrderView] = access match
        case OrderAccess.Mine(orderId) =>
          ctx.customer.orFail(StorefrontError.NotACustomerSession).flatMap(c => loadOwnedOrder(c.id, orderId))
        case OrderAccess.Link(key) =>
          orderService.getOrderByAccessKey(key).mapError(StorefrontError.OrderFailure.apply)
      order.map(OpenedOrder(ctx, _))
    }

  private def loadOwnedOrder(customerId: CustomerId, orderId: OrderId): IO[StorefrontError, OrderView] =
    for
      order <- orderService.getOrder(orderId).mapError(StorefrontError.OrderFailure.apply)
      _ <- Effects.failUnless(order.customer.customerId.contains(customerId))(StorefrontError.OrderNotOwned(orderId))
    yield order

  /** The caller behind a storefront session: the shopper owning cart & drafts, and their session view (with the
    * customer account when signed in).
    */
  private final case class ShopperContext(shopper: Shopper, session: ShopperSession):
    def customer: Option[CustomerView] = session.customer

  private def validShopperSession(
      sessionToken: SessionToken
  ): IO[StorefrontError, (AuthSession, Shopper)] =
    for
      session <- identityService.validateSession(sessionToken).mapError(StorefrontError.IdentityFailure.apply)
      shopper <- session.shopper.orFail(StorefrontError.NotAShopperSession)
    yield (session, shopper)

  /** Just the shopper (no customer lookup): enough for cart and draft calls. */
  private def resolveShopper(sessionToken: SessionToken): IO[StorefrontError, Shopper] =
    validShopperSession(sessionToken).map(_._2)

  private def resolve(sessionToken: SessionToken): IO[StorefrontError, ShopperContext] =
    for
      (session, shopper) <- validShopperSession(sessionToken)
      customer           <- loadCustomer(session)
    yield ShopperContext(shopper, ShopperSession(session, customer))

  private def requireCustomer(sessionToken: SessionToken): IO[StorefrontError, CustomerView] =
    resolve(sessionToken).flatMap(_.customer.orFail(StorefrontError.NotACustomerSession))

  /** Pricing works without a session (walk-in prices); a session only personalises them. */
  private def resolveOptionalCustomer(
      sessionToken: Option[SessionToken]
  ): IO[StorefrontError, Option[CustomerView]] =
    sessionToken match
      case None      => ZIO.succeed(None)
      case Some(tok) => resolve(tok).map(_.customer)

  private def loadCustomer(session: AuthSession): IO[StorefrontError, Option[CustomerView]] =
    session.customerId match
      case None      => ZIO.succeed(None)
      case Some(cid) => customerService.getById(cid).mapError(StorefrontError.CustomerFailure.apply).map(Some(_))

  private def buildDualPriceQuote(effective: PriceQuote, walkInOpt: Option[PriceQuote]): DualPriceQuote =
    walkInOpt match
      case Some(base) if base.netTotal > effective.netTotal =>
        val savingsNet = (base.netTotal - effective.netTotal).rounded
        val pct        =
          if base.netTotal.isPositive then
            ((savingsNet.value / base.netTotal.value) * BigDecimal(100)).setScale(1, BigDecimal.RoundingMode.HALF_UP)
          else BigDecimal(0)
        DualPriceQuote(effective, Some(base), Some(savingsNet), Some(pct))
      case other =>
        DualPriceQuote(effective, other, None, None)

  private def evaluateSpeedOptions(
      product: ConfiguredProduct,
      currency: Currency
  ): IO[StorefrontError, List[SpeedTierOption]] =
    val materialIds  = product.components.toList.map(_.material.id).toSet
    val finishingOps = product.components.toList
      .flatMap(_.finishes)
      .flatMap(sf => StorefrontTranslators.toFinishingOperation(sf.finishType))
      .toSet
    for
      multipliers <- pricingService.speedMultipliers(currency).mapError(StorefrontError.PricingFailure.apply)
      options     <- Effects.traverse(multipliers) { m =>
        manufacturingService
          .checkSpeedAvailability(
            categoryId = product.categoryId,
            speed = m.speed,
            quantity = product.specs.quantity,
            componentCount = product.components.size,
            materialIds = materialIds,
            finishingOps = finishingOps
          )
          .either
          .map {
            case Right(_) =>
              SpeedTierOption(
                m.speed,
                available = true,
                unavailableReason = None,
                m.baseMultiplier,
                m.effectiveMultiplier,
                m.surchargePercent
              )
            case Left(err) =>
              SpeedTierOption(
                m.speed,
                available = false,
                unavailableReason = Some(err.reason),
                m.baseMultiplier,
                m.effectiveMultiplier,
                m.surchargePercent
              )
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
      quickLineId: UIO[OrderLineId]
  ): IO[StorefrontError, ((List[CartLine], Option[AppliedPromoSnapshot]))] =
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
              productionNote = item.productionNote
            )
          ),
          None
        )

  private def resolveEffectivePromo(
      promoCodeOverride: Option[String],
      existingPromo: Option[AppliedPromoSnapshot],
      lines: List[CartLine],
      currency: Currency,
      customerOpt: Option[CustomerView]
  ): IO[StorefrontError, Option[AppliedPromoSnapshot]] =
    val rawCodeOpt = promoCodeOverride.map(_.trim).filter(_.nonEmpty).orElse(existingPromo.map(_.code.value))
    rawCodeOpt match
      case None                         => ZIO.succeed(None)
      case Some(code) if lines.nonEmpty =>
        evaluateCartPromo(code, lines, currency, customerOpt).map { eval =>
          Some(AppliedPromoSnapshot(eval.codeId, eval.code, eval.discountNet, eval.freeDelivery))
        }
      case Some(_) => ZIO.succeed(None)

  private def evaluateCartPromo(
      code: String,
      lines: List[CartLine],
      currency: Currency,
      customerOpt: Option[CustomerView]
  ): IO[StorefrontError, PromoEvaluation] =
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
          customerSegment = customerOpt.map(_.segment)
        )
      )
      .mapError(StorefrontError.PricingFailure.apply)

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
        case _             =>
          val ratio = discountedNet.value / rawNet.value
          lines.map(l => l.price.taxRate.taxOnNet((l.lineNetTotal * ratio).rounded)).foldLeft(Money.zero)(_ + _).rounded

  private def nextQuoteId: UIO[QuoteId] =
    idSequence.next.map(n => QuoteId.unsafe(s"q-$n"))

  private def nextLineId: UIO[OrderLineId] =
    idSequence.next.map(n => OrderLineId.unsafe(s"line-$n"))

  private def nextOrderId: UIO[OrderId] =
    idSequence.next.map(n => OrderId.unsafe(s"ord-$n"))

  private def nextOrderNumber: UIO[OrderNumber] =
    for
      now <- Effects.now
      n   <- idSequence.next
      year = now.atZone(ZoneOffset.UTC).getYear
    yield OrderNumber.unsafe(f"ORD-$year-$n%04d")

  private def nextArtworkId: UIO[ArtworkId] =
    idSequence.next.map(n => ArtworkId.unsafe(s"art-$n"))

  /** Preflight requirement for an artwork; order lines pass their ordered bleed, drafts fall back to 3 mm. */
  private def buildPreflightRequirement(
      expectedTrimSize: Dimension2D,
      expectedPageCount: Option[Int],
      orderedBleed: Option[NonNegativeMm]
  ): PreflightRequirement =
    val isLargeFormat =
      expectedTrimSize.width.value >= BigDecimal(400) || expectedTrimSize.height.value >= BigDecimal(400)
    PreflightRequirement(
      expectedTrimSize = expectedTrimSize,
      requiredBleed = orderedBleed.getOrElse(NonNegativeMm.unsafe(3)),
      minResolutionDpi = if isLargeFormat then 150 else 300,
      expectedPageCount = expectedPageCount
    )

  private def uploaderOf(customer: Option[CustomerView]): Uploader =
    if customer.exists(_.isActiveB2b) then Uploader.B2b else Uploader.Standard

  private def cartLine(shopper: Shopper, lineId: OrderLineId): IO[StorefrontError, CartLine] =
    cartService
      .getCart(shopper)
      .map(_.flatMap(_.lines.find(_.lineId == lineId)))
      .someOrFail(StorefrontError.OrderFailure(OrderError.CartLineNotFound(lineId)))

  /** The snapshot keeps the effective bleed; request it only when it differs from the product's default, so the
    * re-opened configuration behaves like the original (e.g. switching to large format picks its larger default).
    */
  private def withoutDefaultBleed(cmd: ConfigureProductCmd, bleed: NonNegativeMm): UIO[ConfigureProductCmd] =
    val auto = cmd.copy(specs = cmd.specs.copy(bleed = None))
    (catalogService.configure(auto)).either.map {
      case Right(res) if StorefrontTranslators.defaultBleed(res.product) == bleed => auto
      case _                                                                      => cmd
    }

  /** The artworks for cart line `lineId`: each one already backing *another* line of the shopper's cart (a line
    * copied as an alternative) is replaced by a copy, because an artwork belongs to exactly one line.
    */
  private def artworksOfOwn(
      shopper: Shopper,
      lineId: OrderLineId,
      artworkIds: Map[ComponentKey, ArtworkId]
  ): IO[StorefrontError, Map[ComponentKey, ArtworkId]] =
    cartService.getCart(shopper).flatMap { cartOpt =>
      val taken = cartOpt.toList.flatMap(_.lines).filterNot(_.lineId == lineId).flatMap(_.artworkIds.values).toSet
      ZIO
        .foreach(artworkIds.toList) { (key, artId) =>
          if !taken(artId) then ZIO.succeed(key -> artId)
          else
            nextArtworkId.flatMap(copyId =>
              artworkService
                .copyDraft(artId, copyId)
                .mapError(StorefrontError.ArtworkFailure.apply)
                .map(v => key -> v.id)
            )
        }
        .map(_.toMap)
    }

  /** Fails with `DraftArtworkNotOwned` unless every artwork exists and satisfies `allowed`. Unknown ids fail the same
    * way as foreign ones, so the check does not reveal which artwork ids exist.
    */
  private def verifyDrafts(artworkIds: Iterable[ArtworkId])(
      allowed: ArtworkSubmissionView => Boolean
  ): IO[StorefrontError, Unit] =
    ZIO.foreachDiscard(artworkIds.toList) { artId =>
      artworkService
        .getById(artId)
        .orNone
        .flatMap(view => Effects.failUnless(view.exists(allowed))(StorefrontError.DraftArtworkNotOwned(artId)))
    }

  /** Every artwork must be a draft of `shopper` uploaded for the component it is attached to. */
  private def verifyDraftOwnership(
      shopper: Shopper,
      artworkIds: Map[ComponentKey, ArtworkId]
  ): IO[StorefrontError, Unit] =
    ZIO.foreachDiscard(artworkIds.toList) { (componentKey, artId) =>
      verifyDrafts(List(artId))(v => v.componentKey == componentKey && v.owner == ArtworkOwner.Draft(shopper))
    }

  // ── Design Studio ──────────────────────────────────────────────────────────

  override def listMyDesigns(sessionToken: SessionToken): IO[StorefrontError, List[DesignSummary]] =
    resolveShopper(sessionToken).flatMap(designService.listByOwner)

  override def getDesign(sessionToken: SessionToken, id: DesignId): IO[StorefrontError, DesignProject] =
    resolveShopper(sessionToken).flatMap(s => designService.get(id, s).mapError(StorefrontError.DesignFailure.apply))

  override def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): IO[StorefrontError, DesignProject] =
    resolveShopper(sessionToken).flatMap(s =>
      designService.create(CreateDesignCmd(id, s, name, document)).mapError(StorefrontError.DesignFailure.apply)
    )

  override def saveDesign(
      sessionToken: SessionToken,
      id: DesignId,
      expectedRevision: Long,
      name: String,
      document: DesignDocument
  ): IO[StorefrontError, DesignProject] =
    resolveShopper(sessionToken).flatMap(s =>
      designService
        .save(SaveDesignCmd(id, s, expectedRevision, name, document))
        .mapError(StorefrontError.DesignFailure.apply)
    )

  override def renameDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): IO[StorefrontError, DesignProject] =
    resolveShopper(sessionToken).flatMap(s =>
      designService.rename(id, s, name).mapError(StorefrontError.DesignFailure.apply)
    )

  override def duplicateDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): IO[StorefrontError, DesignProject] =
    for
      shopper <- resolveShopper(sessionToken)
      newId   <- nextDesignId
      copy    <- designService.duplicate(id, newId, shopper, name).mapError(StorefrontError.DesignFailure.apply)
    yield copy

  override def deleteDesign(sessionToken: SessionToken, id: DesignId): IO[StorefrontError, Unit] =
    resolveShopper(sessionToken).flatMap(s => designService.delete(id, s).mapError(StorefrontError.DesignFailure.apply))

  override def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): IO[StorefrontError, Map[Sha256Digest, DesignAssetRecord]] =
    resolveShopper(sessionToken).flatMap(designService.checkAssets(_, sha256s))

  override def registerDesignAsset(
      sessionToken: SessionToken,
      uploadId: UploadId,
      pixelWidth: Int,
      pixelHeight: Int
  ): IO[StorefrontError, DesignAssetRecord] =
    for
      shopper <- resolveShopper(sessionToken)
      claimed <- artworkService
        .claimDesignAssetUpload(uploadId, UploadOwner.Shopper(shopper), DesignAssetArea.assetKey)
        .mapError(StorefrontError.ArtworkFailure.apply)
      (fileName, stored) = claimed
      record <- designService
        .registerAsset(
          RegisterDesignAssetCmd(
            owner = shopper,
            fileName = fileName,
            storageKey = stored.key,
            format = stored.format,
            size = stored.size,
            sha256 = stored.sha256,
            pixelWidth = pixelWidth,
            pixelHeight = pixelHeight
          )
        )
        .mapError(StorefrontError.DesignFailure.apply)
    yield record

  override def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): IO[StorefrontError, (DesignAssetRecord, BlobContent)] =
    resolveShopper(sessionToken).flatMap(s =>
      designService.openAsset(assetId, s).mapError(StorefrontError.DesignFailure.apply)
    )

  private def nextDesignId: UIO[DesignId] =
    idSequence.next.map(n => DesignId.unsafe(s"dsg-$n"))

  private def nextDesignSnapshotId: UIO[DesignSnapshotId] =
    idSequence.next.map(n => DesignSnapshotId.unsafe(s"dsnap-$n"))

  private def nextProductionOutputId: UIO[ProductionOutputId] =
    idSequence.next.map(n => ProductionOutputId.unsafe(s"pout-$n"))

object StorefrontFacadeLive:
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
      designs: DesignService,
      production: DesignProductionService,
      idSequence: IdSequence,
      companyRegistry: CompanyRegistry,
      currencyConversion: CurrencyConversionService = CurrencyConversionService.make()
  ): StorefrontFacade =
    new StorefrontFacadeLive(
      catalog,
      pricing,
      customers,
      identity,
      artwork,
      carts,
      checkoutOptions,
      orders,
      manufacturing,
      designs,
      production,
      idSequence,
      companyRegistry,
      currencyConversion
    )
