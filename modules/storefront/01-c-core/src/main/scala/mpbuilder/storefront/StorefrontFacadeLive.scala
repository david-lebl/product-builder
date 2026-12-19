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

  override def getCatalog: ProductCatalog =
    catalogService.getCatalog

  override def listShowcaseListings: List[ShowcaseListing] =
    val cat = catalogService.getCatalog
    cat.showcases.values.toList
      .filter(sc => sc.enabled && cat.categories.get(sc.categoryId).exists(_.enabled))
      .sortBy(_.sortOrder)

  override def getExchangeRate(from: Currency, to: Currency): Either[StorefrontError, ExchangeRateQuote] =
    currencyConversion.getExchangeRate(from, to)

  override def compatibleFinishes(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId],
      alreadySelectedFinishIds: Set[FinishId]
  ): Either[StorefrontError, List[Finish]] =
    catalogService
      .compatibleFinishes(categoryId, componentKey, materialId, printingMethodId, alreadySelectedFinishIds)
      .mapError(StorefrontError.CatalogFailure.apply)

  override def finishParameterLimits(
      categoryId: CategoryId,
      componentKey: ComponentKey,
      materialId: MaterialId,
      printingMethodId: Option[PrintingMethodId]
  ): Either[StorefrontError, Map[FinishType, BigDecimal]] =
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
  ): Either[StorefrontError, ProductBuilderQuoteResult] =
    resolveOptionalCustomer(sessionToken).flatMap(quoteFor(_, cmd, currency, speed, promoCode, lang))

  /** Configures and prices `cmd` for `customerOpt` (B2B agreement prices) or a walk-in guest. */
  private def quoteFor(
      customerOpt: Option[CustomerView],
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      promoCode: Option[String],
      lang: Language
  ): Either[StorefrontError, ProductBuilderQuoteResult] =
    val pricingCurrency = if currency == Currency.EUR then Currency.CZK else currency
    either {
      val catalog      = catalogService.getCatalog
      val cfgRes       = catalogService.configure(cmd).mapError(StorefrontError.CatalogFailure.apply).ok
      val subject      = StorefrontTranslators.toPricingSubject(cfgRes.product, speed)
      val effectiveQId = nextQuoteId
      val effectiveQ   = pricingService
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
        .ok
      val walkInQOpt = customerOpt.map { _ =>
        val baseQId = nextQuoteId
        pricingService
          .quote(
            PriceQuoteCmd(
              quoteId = baseQId,
              subject = subject,
              currency = pricingCurrency,
              promoCode = promoCode
            )
          )
          .mapError(StorefrontError.PricingFailure.apply)
          .ok
      }
      val dualPricing = buildDualPriceQuote(effectiveQ, walkInQOpt)
      val speedOpts   = evaluateSpeedOptions(cfgRes.product, pricingCurrency).ok
      val localized   = ChargeFormatter.formatQuote(effectiveQ, catalog, lang)
      val rawResult   = ProductBuilderQuoteResult(cfgRes, dualPricing, speedOpts, localized)
      currencyConversion.convertQuoteResult(rawResult, currency).ok
    }

  override def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed,
      specsOverride: Option[ProductSpecs],
      sessionToken: Option[SessionToken],
      lang: Language
  ): Either[StorefrontError, ProductBuilderQuoteResult] =
    either {
      val cat    = catalogService.getCategory(categoryId).mapError(StorefrontError.CatalogFailure.apply).ok
      val preset = cat.presets.find(_.id == presetId).orFail(StorefrontError.PresetNotFound(categoryId, presetId))
      val seq    = idSequence.next()
      val cmd    = StorefrontTranslators.presetToConfigureCmd(
        configId = ConfigurationId.unsafe(s"cfg-${presetId.value}-$seq"),
        categoryId = categoryId,
        preset = preset,
        specsOverride = specsOverride
      )
      configureAndQuote(cmd, currency, speed, sessionToken, promoCode = None, lang = lang).ok
    }

  override def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken],
      promoCode: Option[String]
  ): Either[StorefrontError, PriceMatrix] =
    val pricingCurrency = if currency == Currency.EUR then Currency.CZK else currency
    val orderedSpeeds   = List(ManufacturingSpeed.Economy, ManufacturingSpeed.Standard, ManufacturingSpeed.Express)
    val sortedQtys      =
      val raw = if quantities.nonEmpty then quantities else PriceMatrixTiers.forAnchor(cmd.specs.quantity.value)
      raw.distinctBy(_.value).sortBy(_.value).take(12)

    either {
      val customerOpt = resolveOptionalCustomer(sessionToken).ok
      // One ID draw per matrix: the cell quotes are throw-away previews, each tagged `q-<n>-<row>.<speed>`.
      val matrixSeq = idSequence.next()
      val validRows = sortedQtys.zipWithIndex.flatMap { case (qty, rowIdx) =>
        val qtyCmd = cmd.copy(specs = cmd.specs.copy(quantity = qty))
        catalogService.configure(qtyCmd) match
          case Left(_)       => None
          case Right(cfgRes) =>
            val prod         = cfgRes.product
            val materialIds  = prod.components.toList.map(_.material.id).toSet
            val finishingOps = prod.components.toList
              .flatMap(_.finishes)
              .flatMap(sf => StorefrontTranslators.toFinishingOperation(sf.finishType))
              .toSet
            val speedResults = orderedSpeeds.zipWithIndex.map { case (speed, speedIdx) =>
              val subject  = StorefrontTranslators.toPricingSubject(prod, speed)
              val availRes = manufacturingService.checkSpeedAvailability(
                categoryId = prod.categoryId,
                speed = speed,
                quantity = prod.specs.quantity,
                componentCount = prod.components.size,
                materialIds = materialIds,
                finishingOps = finishingOps
              )
              val quote = pricingService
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
                .ok
              val (avail, reason) = availRes match
                case Right(_)  => (true, None)
                case Left(err) => (false, Some(err.reason))
              val qDiv      = BigDecimal(qty.value.max(1))
              val unitNet   = Money(quote.netTotal.value / qDiv).rounded
              val unitGross = Money(quote.grossTotal.value / qDiv).rounded
              (
                PriceMatrixCell(speed, avail, reason, quote.netTotal, quote.grossTotal, unitNet, unitGross),
                quote.volumeMultiplier,
                quote.netTotal.value / qDiv
              )
            }
            val cells    = speedResults.map(_._1)
            val stdEntry =
              speedResults.find(_._1.speed == ManufacturingSpeed.Standard).orElse(speedResults.headOption)
            val volMult      = stdEntry.map(_._2).getOrElse(BigDecimal(1))
            val exactUnitNet = stdEntry.map(_._3).getOrElse(BigDecimal(0))
            Some((PriceMatrixRow(qty, cells, volMult, savingsVsSmallestPercent = None), exactUnitNet))
      }
      val baselineUnit = validRows.headOption.map(_._2).getOrElse(BigDecimal(0))
      val rowsWithSav  = validRows.zipWithIndex.map { case ((row, exactUnit), idx) =>
        val savOpt =
          if idx > 0 && baselineUnit > BigDecimal(0) && exactUnit < baselineUnit then
            val pct = ((baselineUnit - exactUnit) / baselineUnit * BigDecimal(100))
              .setScale(0, BigDecimal.RoundingMode.HALF_UP)
            Option.when(pct > BigDecimal(0))(pct)
          else None
        row.copy(savingsVsSmallestPercent = savOpt)
      }
      val rawMatrix = PriceMatrix(pricingCurrency, orderedSpeeds, rowsWithSav)
      currencyConversion.convertPriceMatrix(rawMatrix, currency).ok
    }

  // ── Auth ───────────────────────────────────────────────────────────────────

  override def startSession: ShopperSession =
    ShopperSession(identityService.startGuestSession, None)

  override def currentSession(sessionToken: SessionToken): Either[StorefrontError, ShopperSession] =
    resolve(sessionToken).map(_.session)

  override def loginWithPassword(
      sessionToken: SessionToken,
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): Either[StorefrontError, SignedIn] =
    upgradeSession(sessionToken)(identityService.loginWithPassword(email, rawPassword))

  override def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): Either[StorefrontError, OtpChallengeView] =
    identityService.requestCustomerOtp(identifier, language).mapError(StorefrontError.IdentityFailure.apply)

  override def verifyOtp(
      sessionToken: SessionToken,
      challengeId: OtpChallengeId,
      code: OtpCode
  ): Either[StorefrontError, SignedIn] =
    upgradeSession(sessionToken)(identityService.verifyOtp(challengeId, code))

  override def logout(sessionToken: SessionToken): ShopperSession =
    identityService.logout(sessionToken)
    startSession

  override def lookupCompany(
      sessionToken: SessionToken,
      query: String
  ): Either[StorefrontError, RegisteredCompany] =
    either {
      val _ = validShopperSession(sessionToken).ok
      CompanyRegistry.lookupQuery(companyRegistry, query).mapError(StorefrontError.CompanyLookupFailure.apply).ok
    }

  /** Replaces the caller's session by the one `signIn` issues. Only customers can sign in here: a staff session is
    * revoked straight away and the caller keeps their session. A guest's cart and drafts move to the customer (the
    * guest cart merges into the customer's; lines in another currency are reported, not kept). The previous session
    * is revoked last, so a failed sign-in leaves the caller's session (and drafts) untouched. An expired previous
    * session is not an error: there is simply nothing to carry over.
    */
  private def upgradeSession(previous: SessionToken)(
      signIn: => Either[IdentityError, AuthSession]
  ): Either[StorefrontError, SignedIn] =
    either {
      val before  = identityService.validateSession(previous).orNone
      val session = signIn.mapError(StorefrontError.IdentityFailure.apply).ok
      val to      = session.shopper match
        case Some(customer: Shopper.Customer) => customer
        case _                                =>
          identityService.logout(session.token)
          Effects.fail(StorefrontError.NotAShopperSession)
      val customer = loadCustomer(session).ok
      val dropped  = before.flatMap(_.shopper) match
        case Some(from: Shopper.Guest) =>
          val _ = artworkService.transferDrafts(from, to)
          val _ = designService.transferDesigns(from, to)
          cartService.transferCart(from, to)
        case _ => Nil
      identityService.logout(previous)
      SignedIn(ShopperSession(session, customer), dropped)
    }

  // ── Cart ───────────────────────────────────────────────────────────────────

  /** Runs a fallible cart operation on the session shopper's cart. */
  private def onCart[A](sessionToken: SessionToken)(
      f: Shopper => Either[OrderError, A]
  ): Either[StorefrontError, A] =
    resolveShopper(sessionToken).flatMap(f(_).mapError(StorefrontError.OrderFailure.apply))

  override def getCart(sessionToken: SessionToken): Either[StorefrontError, Option[CartView]] =
    resolveShopper(sessionToken).map(cartService.getCart)

  override def addConfiguredProductToCart(
      sessionToken: SessionToken,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      copies: Quantity,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): Either[StorefrontError, CartView] =
    either {
      val ctx = resolve(sessionToken).ok
      verifyDraftOwnership(ctx.shopper, artworkIds).ok
      val quoted = quoteFor(ctx.customer, cmd, currency, speed, promoCode = None, Language.En).ok
      val lineId = nextLineId
      val owned  = artworksOfOwn(ctx.shopper, lineId, artworkIds).ok
      val line   = StorefrontTranslators.toCartLine(
        lineId = lineId,
        product = quoted.configuration.product,
        speed = speed,
        quote = quoted.pricing.effectiveQuote,
        copies = copies,
        artworkIds = owned,
        productionNote = productionNote
      )
      cartService.addLine(ctx.shopper, line).mapError(StorefrontError.OrderFailure.apply).ok
    }

  override def getCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): Either[StorefrontError, CartLineConfiguration] =
    either {
      val shopper  = resolveShopper(sessionToken).ok
      val line     = cartLine(shopper, lineId).ok
      val configId = ConfigurationId.unsafe(s"cfg-line-${idSequence.next()}")
      val explicit = StorefrontTranslators.toConfigureCmd(configId, line.product, line.runQuantity, line.versionCount)
      val cmd      = withoutDefaultBleed(explicit, line.product.bleed)
      val artworks = line.artworkIds.toList.flatMap { (key, artId) =>
        artworkService.getById(artId).orNone.map(key -> _)
      }
      CartLineConfiguration(lineId, cmd, line.speed, line.copies, artworks.toMap, line.productionNote)
    }

  override def updateCartLineConfiguration(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      cmd: ConfigureProductCmd,
      currency: Currency,
      speed: ManufacturingSpeed,
      artworkIds: Map[ComponentKey, ArtworkId],
      productionNote: Option[String]
  ): Either[StorefrontError, CartView] =
    either {
      val ctx      = resolve(sessionToken).ok
      val existing = cartLine(ctx.shopper, lineId).ok
      verifyDraftOwnership(ctx.shopper, artworkIds).ok
      val quoted = quoteFor(ctx.customer, cmd, currency, speed, promoCode = None, Language.En).ok
      val owned  = artworksOfOwn(ctx.shopper, lineId, artworkIds).ok
      val line   = StorefrontTranslators.toCartLine(
        lineId = lineId,
        product = quoted.configuration.product,
        speed = speed,
        quote = quoted.pricing.effectiveQuote,
        copies = existing.copies,
        artworkIds = owned,
        productionNote = productionNote
      )
      val cart = cartService.replaceLine(ctx.shopper, line).mapError(StorefrontError.OrderFailure.apply).ok
      // Artworks the edit replaced or removed are referenced by nothing any more.
      (existing.artworkIds.values.toSet -- owned.values).foreach { artId =>
        val _ = artworkService.deleteDraft(artId)
      }
      cart
    }

  override def updateCartLineCopies(
      sessionToken: SessionToken,
      lineId: OrderLineId,
      copies: Quantity
  ): Either[StorefrontError, CartView] =
    onCart(sessionToken)(cartService.updateLineCopies(_, lineId, copies))

  override def removeCartLine(
      sessionToken: SessionToken,
      lineId: OrderLineId
  ): Either[StorefrontError, Option[CartView]] =
    onCart(sessionToken)(cartService.removeLine(_, lineId))

  override def clearCart(sessionToken: SessionToken): Either[StorefrontError, Unit] =
    resolveShopper(sessionToken).map(cartService.clearCart)

  override def applyCartPromo(
      sessionToken: SessionToken,
      promoCode: String
  ): Either[StorefrontError, CartView] =
    either {
      val ctx  = resolve(sessionToken).ok
      val cart = cartService.getCart(ctx.shopper).orFail(StorefrontError.OrderFailure(OrderError.EmptyCart))
      val eval = evaluateCartPromo(promoCode, cart.lines, cart.currency, ctx.customer).ok
      val snap = AppliedPromoSnapshot(eval.codeId, eval.code, eval.discountNet, eval.freeDelivery)
      cartService.applyPromo(ctx.shopper, snap).mapError(StorefrontError.OrderFailure.apply).ok
    }

  override def removeCartPromo(sessionToken: SessionToken): Either[StorefrontError, Option[CartView]] =
    resolveShopper(sessionToken).map(cartService.removePromo)

  // ── Checkout & Order History ───────────────────────────────────────────────

  override def getCheckoutOptions(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      promoCode: Option[String]
  ): Either[StorefrontError, CheckoutOptionsView] =
    either {
      val ctx                      = resolve(sessionToken).ok
      val customerOpt              = ctx.customer
      val (lines, existingPromoOpt) = loadCheckoutLines(source, ctx, quickPreviewLineId).ok
      val effectivePromoOpt        = resolveEffectivePromo(promoCode, existingPromoOpt, lines, currency, customerOpt).ok
      val itemsNet                 = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      val totalWeight              = aggregateWeights(lines)
      val freeDelivery             = effectivePromoOpt.exists(_.freeDelivery)
      val deliveryOptions          =
        checkoutOptionsService.availableDeliveryOptions(currency, itemsNet, totalWeight, freeDelivery)
      val (invoiceApproved, invoiceDueOpt) = invoiceEligibility(customerOpt)
      val paymentOptions                   = checkoutOptionsService.availablePaymentOptions(invoiceApproved)
      val orderedShippings                 = customerOpt.fold(Nil) { c =>
        c.defaultShippingIndex match
          case Some(idx) if idx >= 0 && idx < c.shippingAddresses.size =>
            c.shippingAddresses(idx) :: c.shippingAddresses.patch(idx, Nil, 1)
          case _ => c.shippingAddresses
      }
      val prefill = CheckoutPrefill(
        customer = customerOpt,
        billingAddress = customerOpt.map(_.billingAddress),
        shippingAddresses = orderedShippings,
        invoiceApproved = invoiceApproved,
        invoiceDueDays = invoiceDueOpt
      )
      CheckoutOptionsView(prefill, deliveryOptions, paymentOptions)
    }

  override def previewCheckout(
      sessionToken: SessionToken,
      source: CheckoutSource,
      currency: Currency,
      deliveryChoice: Option[DeliveryOptionChoice],
      promoCode: Option[String]
  ): Either[StorefrontError, CheckoutPreview] =
    either {
      val ctx                       = resolve(sessionToken).ok
      val customerOpt               = ctx.customer
      val (lines, existingPromoOpt) = loadCheckoutLines(source, ctx, quickPreviewLineId).ok
      val effectivePromoOpt         = resolveEffectivePromo(promoCode, existingPromoOpt, lines, currency, customerOpt).ok
      val itemsNet                  = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      val totalWeight               = aggregateWeights(lines)
      val freeDelivery              = effectivePromoOpt.exists(_.freeDelivery)
      val deliveryOpt               = Effects
        .traverseOption(deliveryChoice) { choice =>
          checkoutOptionsService
            .resolveDelivery(choice, currency, itemsNet, totalWeight, freeDelivery)
            .mapError(StorefrontError.OrderFailure.apply)
        }
        .ok
      val promoDisc          = effectivePromoOpt.map(_.discountNet).getOrElse(Money.zero).atMost(itemsNet).rounded
      val discountedNet      = (itemsNet - promoDisc).rounded
      val linesTax           = computeLinesTax(lines, itemsNet, discountedNet)
      val (shipNet, shipTax) = deliveryOpt match
        case Some(DeliverySelection.Courier(_, _, feeNet, taxRate)) =>
          (feeNet.rounded, taxRate.taxOnNet(feeNet))
        case _ => (Money.zero, Money.zero)
      val totalTax   = (linesTax + shipTax).rounded
      val grandGross = (discountedNet + shipNet + totalTax).rounded
      CheckoutPreview(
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
    }

  override def submitCheckout(
      sessionToken: SessionToken,
      cmd: SubmitCheckoutCmd
  ): Either[StorefrontError, CheckoutConfirmation] =
    either {
      val ctx                       = resolve(sessionToken).ok
      val customerOpt               = ctx.customer
      val checkoutCustomer          = normalizeCompanyIds(cmd.customer, cmd.billingAddress).ok
      val (lines, existingPromoOpt) = loadCheckoutLines(cmd.source, ctx, nextLineId).ok
      val nonEmptyLines             = NonEmptyChunk
        .fromIterableOption(lines)
        .orFail(StorefrontError.OrderFailure(OrderError.EmptyCart))
      val currency          = nonEmptyLines.head.price.currency
      val effectivePromoOpt = resolveEffectivePromo(cmd.promoCode, existingPromoOpt, lines, currency, customerOpt).ok
      val itemsNet          = lines.map(_.lineNetTotal).foldLeft(Money.zero)(_ + _).rounded
      val totalWeight       = aggregateWeights(lines)
      val freeDelivery      = effectivePromoOpt.exists(_.freeDelivery)
      val delivery          = checkoutOptionsService
        .resolveDelivery(cmd.deliveryChoice, currency, itemsNet, totalWeight, freeDelivery)
        .mapError(StorefrontError.OrderFailure.apply)
        .ok
      val (invoiceApproved, invoiceDueOpt) = invoiceEligibility(customerOpt)
      val payOpts                          = checkoutOptionsService.availablePaymentOptions(invoiceApproved)
      val chosenPay                        = payOpts
        .find(_.method == cmd.paymentMethod)
        .orFail(StorefrontError.PaymentMethodNotAllowed(cmd.paymentMethod, "Unknown payment method"))
      Effects.failUnless(chosenPay.available)(
        StorefrontError.PaymentMethodNotAllowed(
          cmd.paymentMethod,
          chosenPay.unavailableReason.getOrElse("Not available")
        )
      )
      // Fail before placing the order: every attached artwork must still be an unclaimed draft of the caller,
      // and any Design Studio artwork must have its source design on the server with all used photos uploaded.
      cmd.source match
        case CheckoutSource.QuickSingleLine(item) => verifyDraftOwnership(ctx.shopper, item.artworkIds).ok
        // Cart lines were ownership-checked when added; they must not have been claimed since.
        case CheckoutSource.FromCart => verifyDrafts(lines.flatMap(_.artworkIds.values))(_.owner.isDraft).ok
      val attachedArtworks = nonEmptyLines.toList.zipWithIndex.flatMap { case (line, lineIdx) =>
        line.artworkIds.toList.map { case (compKey, artId) =>
          val art = artworkService.getById(artId).mapError(StorefrontError.ArtworkFailure.apply).ok
          (line, lineIdx, compKey, art)
        }
      }
      attachedArtworks.foreach { case (_, _, _, art) =>
        art.source match
          case ArtworkSource.DesignStudio(designId, _) =>
            val proj    = designService.get(designId, ctx.shopper).mapError(StorefrontError.DesignFailure.apply).ok
            val pending = DesignOps.pruneAssets(proj.document).pendingUploads
            Effects.failWhen(pending.nonEmpty)(
              StorefrontError.DesignFailure(DesignError.PendingAssetUploads(designId, pending.map(_.id).toList))
            )
          case ArtworkSource.CustomerUpload => ()
      }
      val orderId       = nextOrderId
      val orderNumber   = nextOrderNumber
      val orderCustomer = customerOpt.fold(checkoutCustomer)(c =>
        checkoutCustomer.copy(customerId = Some(c.id), segment = c.segment)
      )
      val order = orderService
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
        .ok
      // Transfer any draft artworks attached during configuration to their permanent OrderLineRef owners
      // and freeze immutable DesignSnapshots + auto-generate default manufacturing PDFs for Design Studio items.
      attachedArtworks.foreach { case (line, lineIdx, compKey, art) =>
        val _ = artworkService
          .reassignOwner(art.id, ArtworkOwner.OrderLineRef(order.id, lineIdx))
          .mapError(StorefrontError.ArtworkFailure.apply)
          .ok
        art.source match
          case ArtworkSource.DesignStudio(designId, _) =>
            val snapId = nextDesignSnapshotId
            val snap   = designService
              .createSnapshot(
                CreateSnapshotCmd(snapId, designId, ctx.shopper, order.id, lineIdx, compKey, art.id)
              )
              .mapError(StorefrontError.DesignFailure.apply)
              .ok
            val _ = artworkService
              .attachDesignSnapshot(art.id, snap.id)
              .mapError(StorefrontError.ArtworkFailure.apply)
              .ok
            val outId    = nextProductionOutputId
            val profile  = ProductionProfiles.recommendFor(snap.document)
            val hasWhite = line.product
              .component(compKey)
              .ink
              .exists(i =>
                i.front.specialInks.contains(SideInkSnapshot.SpecialInk.White) ||
                  i.back.specialInks.contains(SideInkSnapshot.SpecialInk.White)
              )
            // Enqueue default manufacturing PDF in the background (`Queued`); checkout never blocks on rendering.
            productionService.enqueue(
              GenerateProductionPdfCmd(
                outputId = outId,
                snapshotId = snap.id,
                profileId = profile.id,
                requestedBy = None,
                includeWhiteUnderprint = hasWhite
              )
            ) match
              case Right(_)  => ()
              case Left(err) =>
                PlatformLog.warn(s"Enqueueing manufacturing PDF for snapshot '${snap.id.value}' failed: $err")
          case ArtworkSource.CustomerUpload => ()
      }
      effectivePromoOpt.foreach { p =>
        pricingService.redeemPromoCode(p.codeId).mapError(StorefrontError.PricingFailure.apply).ok
      }
      cmd.source match
        case CheckoutSource.FromCart           => cartService.clearCart(ctx.shopper)
        case CheckoutSource.QuickSingleLine(_) => ()
      val instructions = checkoutOptionsService.generatePaymentInstructions(
        orderNumber = order.orderNumber,
        method = cmd.paymentMethod,
        grandTotalGross = order.totals.grandTotalGross,
        currency = order.totals.currency,
        invoiceDueDays = invoiceDueOpt
      )
      CheckoutConfirmation(order, instructions)
    }

  override def listMyOrders(sessionToken: SessionToken): Either[StorefrontError, List[OrderView]] =
    requireCustomer(sessionToken).map(c => orderService.listOrdersByCustomer(c.id))

  override def updateMyAddresses(
      sessionToken: SessionToken,
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): Either[StorefrontError, CustomerView] =
    either {
      val customer = requireCustomer(sessionToken).ok
      customerService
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
        .ok
    }

  override def getOrder(
      sessionToken: SessionToken,
      access: OrderAccess
  ): Either[StorefrontError, OrderView] =
    openOrder(sessionToken, access).map(_.order)

  override def linkGuestOrderToAccount(
      sessionToken: SessionToken,
      key: OrderAccessKey
  ): Either[StorefrontError, OrderView] =
    either {
      val customer = requireCustomer(sessionToken).ok
      val actor    = OrderActor.Customer(
        Some(customer.id),
        NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}")
      )
      orderService
        .linkGuestOrderToCustomer(key, customer.id, actor)
        .mapError(StorefrontError.OrderFailure.apply)
        .ok
    }

  override def getOrderPaymentInstructions(
      sessionToken: SessionToken,
      access: OrderAccess
  ): Either[StorefrontError, PaymentInstructions] =
    openOrder(sessionToken, access).map { opened =>
      val order       = opened.order
      val (_, dueOpt) = invoiceEligibility(opened.owner)
      checkoutOptionsService.generatePaymentInstructions(
        orderNumber = order.orderNumber,
        method = order.payment.method,
        grandTotalGross = order.totals.grandTotalGross,
        currency = order.totals.currency,
        invoiceDueDays = dueOpt
      )
    }

  override def beginUpload(
      sessionToken: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): Either[StorefrontError, UploadTicket] =
    either {
      val ctx = resolve(sessionToken).ok
      artworkService
        .beginUpload(
          BeginUploadCmd(UploadOwner.Shopper(ctx.shopper), purpose, fileName, size, uploaderOf(ctx.customer))
        )
        .mapError(StorefrontError.ArtworkFailure.apply)
        .ok
    }

  override def receiveUpload(
      sessionToken: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): Either[StorefrontError, UploadProgress] =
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
  ): Either[StorefrontError, ArtworkSubmissionView] =
    val trimSize = payload.trimSizeOverride.getOrElse(expectedTrimSize)
    val pageCnt  = payload.pageCount.orElse(expectedPageCount).getOrElse(1)
    val req      = buildPreflightRequirement(expectedTrimSize, expectedPageCount, orderedBleed = None)
    either {
      val ctx    = resolve(sessionToken).ok
      val source = payload.designId match
        case Some(designId) =>
          val _ = designService.get(designId, ctx.shopper).mapError(StorefrontError.DesignFailure.apply).ok
          ArtworkSource.DesignStudio(designId, None)
        case None => ArtworkSource.CustomerUpload
      val artId = nextArtworkId
      artworkService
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
        .ok
    }

  override def deleteDraftArtwork(
      sessionToken: SessionToken,
      artworkId: ArtworkId
  ): Either[StorefrontError, Unit] =
    either {
      val shopper = resolveShopper(sessionToken).ok
      verifyDrafts(List(artworkId))(_.owner == ArtworkOwner.Draft(shopper)).ok
      val onCart = cartService.getCart(shopper).exists(_.lines.exists(_.artworkIds.values.exists(_ == artworkId)))
      // Still printed by a cart line: the configurator only lets go of it (an edit that replaces it deletes it).
      if !onCart then artworkService.deleteDraft(artworkId).mapError(StorefrontError.ArtworkFailure.apply).ok
    }

  override def listOrderArtworks(
      sessionToken: SessionToken,
      access: OrderAccess
  ): Either[StorefrontError, List[ArtworkSubmissionView]] =
    openOrder(sessionToken, access).map { opened =>
      val orderId = opened.order.id
      opened.order.lines.toList.indices.toList.flatMap { idx =>
        artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, idx))
      }
    }

  override def uploadOrderLineArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: ArtworkUploadPayload
  ): Either[StorefrontError, ArtworkSubmissionView] =
    either {
      val opened  = openOrder(sessionToken, access).ok
      val order   = opened.order
      val orderId = order.id
      Effects.failUnless(order.status.allowsCustomerArtworkUpload)(
        StorefrontError.OrderAlreadyAcceptedForArtwork(orderId, order.status)
      )
      val line = order.lines
        .lift(lineIndex)
        .orFail(
          StorefrontError.OrderFailure(OrderError.OrderLineNotFound(orderId, OrderLineId.unsafe(s"index-$lineIndex")))
        )
      val existingList = artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, lineIndex))
      existingList.find(_.componentKey == componentKey) match
        case Some(existing) =>
          reviseOrderArtwork(opened, existing.id, payload).ok
        case None =>
          val comp     = line.product.component(componentKey)
          val expPages = line.product.expectedArtworkPages(componentKey)
          val trimSize = payload.trimSizeOverride.getOrElse(comp.finishedSize)
          val pageCnt  = payload.pageCount.getOrElse(expPages)
          val req      = buildPreflightRequirement(comp.finishedSize, Some(expPages), Some(line.product.bleed))
          val artId    = nextArtworkId
          val view     = artworkService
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
            .ok
          val _ = orderService
            .attachArtwork(orderId, lineIndex, componentKey, artId)
            .mapError(StorefrontError.OrderFailure.apply)
            .ok
          view
    }

  override def updateOrderLineProductionNote(
      sessionToken: SessionToken,
      access: OrderAccess,
      lineId: OrderLineId,
      note: Option[String]
  ): Either[StorefrontError, OrderView] =
    either {
      val opened = openOrder(sessionToken, access).ok
      val order  = opened.order
      val actor  = OrderActor.Customer(order.customer.customerId, order.customer.fullName)
      orderService
        .updateLineProductionNote(order.id, lineId, note, actor)
        .mapError(StorefrontError.OrderFailure.apply)
        .ok
    }

  override def reuploadOrderArtwork(
      sessionToken: SessionToken,
      access: OrderAccess,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): Either[StorefrontError, ArtworkSubmissionView] =
    openOrder(sessionToken, access).flatMap(reviseOrderArtwork(_, artworkId, payload))

  /** A new revision of one of `opened`'s artworks: before acceptance, or later when prepress asked for a new file. */
  private def reviseOrderArtwork(
      opened: OpenedOrder,
      artworkId: ArtworkId,
      payload: ArtworkUploadPayload
  ): Either[StorefrontError, ArtworkSubmissionView] =
    val order = opened.order
    either {
      val existing = artworkService.getById(artworkId).mapError(StorefrontError.ArtworkFailure.apply).ok
      existing.owner match
        case ArtworkOwner.OrderLineRef(oid, _) if oid == order.id => ()
        case _                                                    => Effects.fail(StorefrontError.OrderNotOwned(order.id))
      val needsRevision = existing.status match
        case ArtworkStatus.ChangesRequested(_) | ArtworkStatus.PreflightFailed => true
        case _                                                                 => false
      val canUpload = order.status.allowsCustomerArtworkUpload || (!order.status.isTerminal && needsRevision)
      Effects.failUnless(canUpload)(StorefrontError.OrderAlreadyAcceptedForArtwork(order.id, order.status))
      val lineOpt = existing.owner match
        case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
        case _                                 => None
      val compOpt  = lineOpt.map(_.product.component(existing.componentKey))
      val expTrim  = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
      val trimSize = payload.trimSizeOverride.getOrElse(expTrim)
      val pageCnt  = payload.pageCount.getOrElse(existing.latestRevision.extractedSpecs.pageCount)
      val req      = buildPreflightRequirement(
        expTrim,
        Some(existing.latestRevision.extractedSpecs.pageCount),
        lineOpt.map(_.product.bleed)
      )
      artworkService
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
        .ok
    }

  // ── Private Helpers ────────────────────────────────────────────────────────

  /** The company identifiers typed at checkout, normalised; for a Czech billing address a given IČO / DIČ must be
    * valid (the same rules as customer accounts).
    */
  private def normalizeCompanyIds(
      snapshot: OrderCustomerSnapshot,
      billing: Address
  ): Either[StorefrontError, OrderCustomerSnapshot] =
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
    normalized.mapError(reason => StorefrontError.CustomerFailure(CustomerError.InvalidCompanyIdentifier(reason)))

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
  ): Either[StorefrontError, OpenedOrder] =
    either {
      val ctx   = resolve(sessionToken).ok
      val order = access match
        case OrderAccess.Mine(orderId) =>
          val c = ctx.customer.orFail(StorefrontError.NotACustomerSession)
          loadOwnedOrder(c.id, orderId).ok
        case OrderAccess.Link(key) =>
          orderService.getOrderByAccessKey(key).mapError(StorefrontError.OrderFailure.apply).ok
      OpenedOrder(ctx, order)
    }

  private def loadOwnedOrder(customerId: CustomerId, orderId: OrderId): Either[StorefrontError, OrderView] =
    either {
      val order = orderService.getOrder(orderId).mapError(StorefrontError.OrderFailure.apply).ok
      Effects.failUnless(order.customer.customerId.contains(customerId))(StorefrontError.OrderNotOwned(orderId))
      order
    }

  /** The caller behind a storefront session: the shopper owning cart & drafts, and their session view (with the
    * customer account when signed in).
    */
  private final case class ShopperContext(shopper: Shopper, session: ShopperSession):
    def customer: Option[CustomerView] = session.customer

  private def validShopperSession(
      sessionToken: SessionToken
  ): Either[StorefrontError, (AuthSession, Shopper)] =
    either {
      val session = identityService.validateSession(sessionToken).mapError(StorefrontError.IdentityFailure.apply).ok
      val shopper = session.shopper.orFail(StorefrontError.NotAShopperSession)
      (session, shopper)
    }

  /** Just the shopper (no customer lookup): enough for cart and draft calls. */
  private def resolveShopper(sessionToken: SessionToken): Either[StorefrontError, Shopper] =
    validShopperSession(sessionToken).map(_._2)

  private def resolve(sessionToken: SessionToken): Either[StorefrontError, ShopperContext] =
    either {
      val (session, shopper) = validShopperSession(sessionToken).ok
      val customer           = loadCustomer(session).ok
      ShopperContext(shopper, ShopperSession(session, customer))
    }

  private def requireCustomer(sessionToken: SessionToken): Either[StorefrontError, CustomerView] =
    resolve(sessionToken).flatMap(_.customer.toRight(StorefrontError.NotACustomerSession))

  /** Pricing works without a session (walk-in prices); a session only personalises them. */
  private def resolveOptionalCustomer(
      sessionToken: Option[SessionToken]
  ): Either[StorefrontError, Option[CustomerView]] =
    sessionToken match
      case None      => Right(None)
      case Some(tok) => resolve(tok).map(_.customer)

  private def loadCustomer(session: AuthSession): Either[StorefrontError, Option[CustomerView]] =
    session.customerId match
      case None      => Right(None)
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
  ): Either[StorefrontError, List[SpeedTierOption]] =
    val materialIds  = product.components.toList.map(_.material.id).toSet
    val finishingOps = product.components.toList
      .flatMap(_.finishes)
      .flatMap(sf => StorefrontTranslators.toFinishingOperation(sf.finishType))
      .toSet
    pricingService.speedMultipliers(currency).mapError(StorefrontError.PricingFailure.apply).map { multipliers =>
      multipliers.map { m =>
        manufacturingService.checkSpeedAvailability(
          categoryId = product.categoryId,
          speed = m.speed,
          quantity = product.specs.quantity,
          componentCount = product.components.size,
          materialIds = materialIds,
          finishingOps = finishingOps
        ) match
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

  /** Line ID used for quick-order lines in options / preview, so repeated previews don't consume the ID sequence. */
  private val quickPreviewLineId: OrderLineId = OrderLineId.unsafe("quick-preview")

  /** Loads the lines to check out. Cart lines carry the server-side price snapshot taken at add-to-cart time;
    * a quick-order item is always re-configured and re-priced here — the client never supplies a price.
    */
  private def loadCheckoutLines(
      source: CheckoutSource,
      ctx: ShopperContext,
      quickLineId: => OrderLineId
  ): Either[StorefrontError, (List[CartLine], Option[AppliedPromoSnapshot])] =
    source match
      case CheckoutSource.FromCart =>
        val c = cartService.getCart(ctx.shopper)
        Right((c.fold(Nil)(_.lines), c.flatMap(_.appliedPromo)))
      case CheckoutSource.QuickSingleLine(item) =>
        quoteFor(ctx.customer, item.cmd, item.currency, item.speed, promoCode = None, Language.En).map { quoted =>
          (
            List(
              StorefrontTranslators.toCartLine(
                lineId = quickLineId,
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
        }

  private def resolveEffectivePromo(
      promoCodeOverride: Option[String],
      existingPromo: Option[AppliedPromoSnapshot],
      lines: List[CartLine],
      currency: Currency,
      customerOpt: Option[CustomerView]
  ): Either[StorefrontError, Option[AppliedPromoSnapshot]] =
    val rawCodeOpt = promoCodeOverride.map(_.trim).filter(_.nonEmpty).orElse(existingPromo.map(_.code.value))
    rawCodeOpt match
      case None                         => Right(None)
      case Some(code) if lines.nonEmpty =>
        evaluateCartPromo(code, lines, currency, customerOpt).map { eval =>
          Some(AppliedPromoSnapshot(eval.codeId, eval.code, eval.discountNet, eval.freeDelivery))
        }
      case Some(_) => Right(None)

  private def evaluateCartPromo(
      code: String,
      lines: List[CartLine],
      currency: Currency,
      customerOpt: Option[CustomerView]
  ): Either[StorefrontError, PromoEvaluation] =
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

  private def nextQuoteId: QuoteId =
    QuoteId.unsafe(s"q-${idSequence.next()}")

  private def nextLineId: OrderLineId =
    OrderLineId.unsafe(s"line-${idSequence.next()}")

  private def nextOrderId: OrderId =
    OrderId.unsafe(s"ord-${idSequence.next()}")

  private def nextOrderNumber: OrderNumber =
    val now  = Effects.now
    val n    = idSequence.next()
    val year = now.atZone(ZoneOffset.UTC).getYear
    OrderNumber.unsafe(f"ORD-$year-$n%04d")

  private def nextArtworkId: ArtworkId =
    ArtworkId.unsafe(s"art-${idSequence.next()}")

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

  private def cartLine(shopper: Shopper, lineId: OrderLineId): Either[StorefrontError, CartLine] =
    cartService
      .getCart(shopper)
      .flatMap(_.lines.find(_.lineId == lineId))
      .toRight(StorefrontError.OrderFailure(OrderError.CartLineNotFound(lineId)))

  /** The snapshot keeps the effective bleed; request it only when it differs from the product's default, so the
    * re-opened configuration behaves like the original (e.g. switching to large format picks its larger default).
    */
  private def withoutDefaultBleed(cmd: ConfigureProductCmd, bleed: NonNegativeMm): ConfigureProductCmd =
    val auto = cmd.copy(specs = cmd.specs.copy(bleed = None))
    catalogService.configure(auto) match
      case Right(res) if StorefrontTranslators.defaultBleed(res.product) == bleed => auto
      case _                                                                      => cmd

  /** The artworks for cart line `lineId`: each one already backing *another* line of the shopper's cart (a line
    * copied as an alternative) is replaced by a copy, because an artwork belongs to exactly one line.
    */
  private def artworksOfOwn(
      shopper: Shopper,
      lineId: OrderLineId,
      artworkIds: Map[ComponentKey, ArtworkId]
  ): Either[StorefrontError, Map[ComponentKey, ArtworkId]] =
    either {
      val cartOpt = cartService.getCart(shopper)
      val taken   = cartOpt.toList.flatMap(_.lines).filterNot(_.lineId == lineId).flatMap(_.artworkIds.values).toSet
      artworkIds.toList.map { (key, artId) =>
        if !taken(artId) then key -> artId
        else
          val copyId = nextArtworkId
          val v      = artworkService.copyDraft(artId, copyId).mapError(StorefrontError.ArtworkFailure.apply).ok
          key -> v.id
      }.toMap
    }

  /** Fails with `DraftArtworkNotOwned` unless every artwork exists and satisfies `allowed`. Unknown ids fail the same
    * way as foreign ones, so the check does not reveal which artwork ids exist.
    */
  private def verifyDrafts(artworkIds: Iterable[ArtworkId])(
      allowed: ArtworkSubmissionView => Boolean
  ): Either[StorefrontError, Unit] =
    either {
      artworkIds.foreach { artId =>
        val view = artworkService.getById(artId).orNone
        Effects.failUnless(view.exists(allowed))(StorefrontError.DraftArtworkNotOwned(artId))
      }
    }

  /** Every artwork must be a draft of `shopper` uploaded for the component it is attached to. */
  private def verifyDraftOwnership(
      shopper: Shopper,
      artworkIds: Map[ComponentKey, ArtworkId]
  ): Either[StorefrontError, Unit] =
    either {
      artworkIds.foreach { (componentKey, artId) =>
        verifyDrafts(List(artId))(v => v.componentKey == componentKey && v.owner == ArtworkOwner.Draft(shopper)).ok
      }
    }

  // ── Design Studio ──────────────────────────────────────────────────────────

  override def listMyDesigns(sessionToken: SessionToken): Either[StorefrontError, List[DesignSummary]] =
    resolveShopper(sessionToken).map(designService.listByOwner)

  override def getDesign(sessionToken: SessionToken, id: DesignId): Either[StorefrontError, DesignProject] =
    resolveShopper(sessionToken).flatMap(s => designService.get(id, s).mapError(StorefrontError.DesignFailure.apply))

  override def createDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String,
      document: DesignDocument
  ): Either[StorefrontError, DesignProject] =
    resolveShopper(sessionToken).flatMap(s =>
      designService.create(CreateDesignCmd(id, s, name, document)).mapError(StorefrontError.DesignFailure.apply)
    )

  override def saveDesign(
      sessionToken: SessionToken,
      id: DesignId,
      expectedRevision: Long,
      name: String,
      document: DesignDocument
  ): Either[StorefrontError, DesignProject] =
    resolveShopper(sessionToken).flatMap(s =>
      designService
        .save(SaveDesignCmd(id, s, expectedRevision, name, document))
        .mapError(StorefrontError.DesignFailure.apply)
    )

  override def renameDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): Either[StorefrontError, DesignProject] =
    resolveShopper(sessionToken).flatMap(s =>
      designService.rename(id, s, name).mapError(StorefrontError.DesignFailure.apply)
    )

  override def duplicateDesign(
      sessionToken: SessionToken,
      id: DesignId,
      name: String
  ): Either[StorefrontError, DesignProject] =
    either {
      val shopper = resolveShopper(sessionToken).ok
      val newId   = nextDesignId
      designService.duplicate(id, newId, shopper, name).mapError(StorefrontError.DesignFailure.apply).ok
    }

  override def deleteDesign(sessionToken: SessionToken, id: DesignId): Either[StorefrontError, Unit] =
    resolveShopper(sessionToken).flatMap(s => designService.delete(id, s).mapError(StorefrontError.DesignFailure.apply))

  override def checkDesignAssets(
      sessionToken: SessionToken,
      sha256s: List[Sha256Digest]
  ): Either[StorefrontError, Map[Sha256Digest, DesignAssetRecord]] =
    resolveShopper(sessionToken).map(designService.checkAssets(_, sha256s))

  override def registerDesignAsset(
      sessionToken: SessionToken,
      uploadId: UploadId,
      pixelWidth: Int,
      pixelHeight: Int
  ): Either[StorefrontError, DesignAssetRecord] =
    either {
      val shopper            = resolveShopper(sessionToken).ok
      val (fileName, stored) = artworkService
        .claimDesignAssetUpload(uploadId, UploadOwner.Shopper(shopper), DesignAssetArea.assetKey)
        .mapError(StorefrontError.ArtworkFailure.apply)
        .ok
      designService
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
        .ok
    }

  override def openDesignAsset(
      sessionToken: SessionToken,
      assetId: AssetId
  ): Either[StorefrontError, (DesignAssetRecord, BlobContent)] =
    resolveShopper(sessionToken).flatMap(s =>
      designService.openAsset(assetId, s).mapError(StorefrontError.DesignFailure.apply)
    )

  private def nextDesignId: DesignId =
    DesignId.unsafe(s"dsg-${idSequence.next()}")

  private def nextDesignSnapshotId: DesignSnapshotId =
    DesignSnapshotId.unsafe(s"dsnap-${idSequence.next()}")

  private def nextProductionOutputId: ProductionOutputId =
    ProductionOutputId.unsafe(s"pout-${idSequence.next()}")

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
