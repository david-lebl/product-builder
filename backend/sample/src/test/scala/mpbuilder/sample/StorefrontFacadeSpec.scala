package mpbuilder.sample

import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.identity.sample.{InMemoryOtpInbox, SampleIdentity}
import mpbuilder.ordering.*
import mpbuilder.ordering.sample.SampleDeliveryCatalog
import mpbuilder.shared.*
import mpbuilder.storefront.*
import kyo.*
import kyo.test.*
import ShowcaseTestEnv.*
import java.time.Instant

/** End-to-end Product Builder frontend scenarios exercised through `StorefrontFacade`:
  *   1. Agency OTP login by IČO / DIČ + customer password login; staff credentials are refused
  *   2. Dual pricing (walk-in base price vs B2B customer savings) + localized EN/CS breakdown
  *   3. Configurator option & parameter cap discovery (`finishParameterLimits`, speed tier availability)
  *   4. Full shopping cart lifecycle (`add` creates the shopper's cart, `updateCopies`, `applyPromo`, `removePromo`)
  *   5. Checkout options & submission:
  *      - Guest BankTransferQR + `FREESHIP` promo -> waived courier fee + SPD 1.0 QR payload + cart cleared
  *      - Corporate Print Shop Pro `InvoiceOnAccount` -> auto-confirmed + `InvoiceScheduled` + order history
  *      - Quick single-item checkout -> leaves existing shopping cart untouched
  *      - Promo redemption counter enforcement (`ONEUSE` single-use code fails on 2nd checkout!)
  */
class StorefrontFacadeSpec extends Test[Any]:

  private val tinyPdfUrl: NonEmptyString =
    NonEmptyString.unsafe(DataUrl.encode("application/pdf", Chunk.from("%PDF-1.7\n%%EOF".getBytes("UTF-8"))))

  private val validNow = Instant.parse("2025-06-15T12:00:00Z")

  private val pragueAddress = Address(
    street = NonEmptyString.unsafe("Vinohradská 10"),
    city = NonEmptyString.unsafe("Praha"),
    postalCode = NonEmptyString.unsafe("12000"),
    countryCode = NonEmptyString.unsafe("CZ"),
  )

  private val guestCustomer = OrderCustomerSnapshot(
    customerId = None,
    segment = CustomerSegment.Individual,
    fullName = NonEmptyString.unsafe("Anna Nová"),
    email = EmailAddress.unsafe("anna@example.com"),
    phone = Some(NonEmptyString.unsafe("+420 600 111 222")),
  )

  private def guestToken =
    Env.get[StorefrontFacade].map(_.startSession).map(_.token)

  /** Signs a fresh guest session in: the storefront always upgrades the caller's existing session. */
  private def signIn(email: EmailAddress, password: NonEmptyString) =
    for
      sf    <- Env.get[StorefrontFacade]
      guest <- sf.startSession
      auth  <- sf.loginWithPassword(guest.token, email, password)
    yield auth.session

  private def flyersCmd(qty: Int = 500): ConfigureProductCmd =
    ConfigureProductCmd(
      configurationId = ConfigurationId.unsafe(s"cfg-flyers-$qty"),
      categoryId = SampleCatalog.flyersId,
      components = NonEmptyChunk.single(
        ComponentSelection(
          key = ComponentKey.Main,
          materialId = SampleCatalog.coatedGlossy170gsmId,
          printingMethodId = Some(SampleCatalog.digitalId),
          inkConfiguration = Some(InkConfiguration.cmyk4_4),
        )
      ),
      specs = ProductSpecs(
        dimensions = ProductDimensions.Flat2D(Dimension2D.A5),
        quantity = Quantity.unsafe(qty),
        orientation = Some(Orientation.Portrait),
      ),
    )

  "StorefrontFacadeSpec" - {
    "Agency OTP login via IČO, Customer password login, and Employee password login work seamlessly" in {
      for
        facade   <- Env.get[StorefrontFacade]
        otpInbox <- Env.get[InMemoryOtpInbox]
        // 1) Agency OTP login via Czech Company Registration Number (IČO = 12345601 -> Print Shop Pro)
        ch       <- facade.requestCustomerOtp(LoginIdentifier.CompanyRegNo(NonEmptyString.unsafe("12345601")))
        codeOpt  <- otpInbox.codeFor(ch.challengeId)
        guest    <- facade.startSession
        otpAuth  <- facade.verifyOtp(guest.token, ch.challengeId, codeOpt.get).map(_.session)
        // Signing in replaces the guest session: the old token stops working
        oldGuest <- facade.currentSession(guest.token).either
        // 2) Customer password login
        pwAuth   <- signIn(EmailAddress.unsafe("marie@graphicdesign.cz"), SampleIdentity.demoCustomerPassword)
        // 3) Staff credentials are refused on the storefront; the caller keeps their guest session
        guest2   <- facade.startSession
        empAuth  <- facade.loginWithPassword(guest2.token, SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).either
        kept     <- facade.currentSession(guest2.token)
        // 4) Suspended customer blocked from OTP login
        suspRes  <- facade.requestCustomerOtp(LoginIdentifier.Email(EmailAddress.unsafe("karel@suspendedco.cz"))).either
      yield {
        assert(otpAuth.customer.exists(_.company.exists(_.legalName.value == "Print Shop Pro s.r.o.")))
        assert(pwAuth.customer.exists(_.tier == CustomerTier.Silver))
        assert(empAuth == Left(StorefrontError.NotAShopperSession))
        assert(kept.session.token == guest2.token && !kept.isSignedIn)
        assert(guest.customer.isEmpty && guest.session.subject.isInstanceOf[SessionSubject.Guest])
        assert(oldGuest == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(suspRes.isLeft)
      }
    }.provideRuntime().atTime(validNow)

    "configureAndQuote returns dual base-vs-customer pricing, EN/CS breakdown, speed options, and finish parameter limits" in {
      for
        facade   <- Env.get[StorefrontFacade]
        auth     <- signIn(EmailAddress.unsafe("petr@megacorp.cz"), SampleIdentity.demoCustomerPassword)
        // Configure flyers as Platinum customer (MegaCorp) in CZK
        quotedCs <- facade.configureAndQuote(
                      cmd = flyersCmd(500),
                      currency = Currency.CZK,
                      speed = ManufacturingSpeed.Standard,
                      sessionToken = Some(auth.session.token),
                      lang = Language.Cs,
                    )
        quotedEn <- facade.configureAndQuote(
                      cmd = flyersCmd(500),
                      currency = Currency.CZK,
                      speed = ManufacturingSpeed.Standard,
                      sessionToken = Some(auth.session.token),
                      lang = Language.En,
                    )
        // Check finish parameter cap discovery (Scoring max creases on heavy 350gsm board on Digital)
        limits   <- facade.finishParameterLimits(
                      categoryId = SampleCatalog.brochuresId,
                      componentKey = ComponentKey.Main,
                      materialId = SampleCatalog.coatedGlossy350gsmId,
                      printingMethodId = Some(SampleCatalog.digitalId),
                    )
      yield {
        // MegaCorp Platinum agreement gives meaningful savings over walk-in base price
        assert(quotedCs.pricing.walkInBaseQuote.isDefined)
        assert(quotedCs.pricing.effectiveQuote.netTotal < quotedCs.pricing.walkInBaseQuote.get.netTotal)
        assert(quotedCs.pricing.savingsNet.exists(_.isPositive))
        assert(quotedCs.pricing.savingsPercent.exists(_ > BigDecimal(0)))
        // Speed tier cards populated with surcharge labels
        assert(quotedCs.speedOptions.map(_.speed).toSet == ManufacturingSpeed.values.toSet)
        assert(quotedCs.speedOptions.find(_.speed == ManufacturingSpeed.Express).exists(_.surchargePercent > BigDecimal(0)))
        assert(quotedCs.speedOptions.find(_.speed == ManufacturingSpeed.Economy).exists(_.surchargePercent < BigDecimal(0)))
        // Localized breakdown differs cleanly between CS and EN
        assert(quotedCs.localizedBreakdown.nonEmpty)
        assert(quotedEn.localizedBreakdown.nonEmpty)
        assert(quotedCs.localizedBreakdown.map(_.label) != quotedEn.localizedBreakdown.map(_.label))
        // RuleEngine discovers scoring crease cap before user picks scoring!
        assert(limits.get(FinishType.Scoring) == Some(BigDecimal(4)))
      }
    }.provideRuntime().atTime(validNow)

    "Guest checkout with cart lifecycle, FREESHIP promo, QR payment instructions, and cart clearing" in {
      for
        facade   <- Env.get[StorefrontFacade]
        guest    <- guestToken
        added    <- facade.addConfiguredProductToCart(guest, flyersCmd(250), Currency.CZK, copies = Quantity.unsafe(1))
        lineId    = added.lines.head.lineId
        doubled  <- facade.updateCartLineCopies(guest, lineId, Quantity.unsafe(2))
        // Apply FREESHIP promo to cart
        withFree <- facade.applyCartPromo(guest, "FREESHIP")
        opts     <- facade.getCheckoutOptions(guest, CheckoutSource.FromCart, Currency.CZK)
        preview  <- facade.previewCheckout(
                      sessionToken = guest,
                      source = CheckoutSource.FromCart,
                      currency = Currency.CZK,
                      deliveryChoice = Some(DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress)),
                    )
        // Guest cannot choose InvoiceOnAccount
        badInv   <- facade
                      .submitCheckout(
                        guest,
                        SubmitCheckoutCmd(
                          source = CheckoutSource.FromCart,
                          customer = guestCustomer,
                          billingAddress = pragueAddress,
                          deliveryChoice = DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress),
                          paymentMethod = PaymentMethod.InvoiceOnAccount,
                        )
                      )
                      .either
        // Guest succeeds with BankTransferQR
        confirm  <- facade.submitCheckout(
                      guest,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.FromCart,
                        customer = guestCustomer,
                        billingAddress = pragueAddress,
                        deliveryChoice = DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress),
                        paymentMethod = PaymentMethod.BankTransferQR,
                        customerNote = Some("Leave at reception"),
                      )
                    )
        afterCart <- facade.getCart(guest)
      yield {
        assert(doubled.linesNetTotal == (added.linesNetTotal * BigDecimal(2)).rounded)
        assert(withFree.appliedPromo.exists(_.freeDelivery))
        // Guest options: InvoiceOnAccount unavailable, standard courier fee waived by FREESHIP
        assert(!opts.paymentOptions.find(_.method == PaymentMethod.InvoiceOnAccount).get.available)
        assert(opts.deliveryOptions.find(_.id == SampleDeliveryCatalog.courierStandardId).exists(d => d.feeNet == Money.zero && d.freeShippingApplied))
        assert(preview.shippingNet == Money.zero)
        assert(badInv.isLeft)
        assert(confirm.order.status == OrderStatus.AwaitingPayment)
        assert(confirm.order.totals.shippingNet == Money.zero)
        assert(confirm.paymentInstructions match
          case PaymentInstructions.BankTransferQR(_, _, _, _, amt, Currency.CZK, qr) =>
            amt == confirm.order.totals.grandTotalGross && qr.startsWith("SPD*1.0*ACC:")
          case _ => false)
        // Cart cleared after basket checkout
        assert(afterCart.isEmpty) // checkout ends the cart
      }
    }.provideRuntime().atTime(validNow)

    "Corporate InvoiceOnAccount auto-confirms, redeems single-use promo once, quick checkout preserves cart, and listMyOrders shows history" in {
      for
        facade   <- Env.get[StorefrontFacade]
        auth     <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        token     = auth.session.token
        customer  = auth.customer.get
        custSnap  = StorefrontTranslators.toOrderCustomerSnapshot(customer)

        // Add item to persistent shopping cart
        _        <- facade.addConfiguredProductToCart(token, flyersCmd(500), Currency.CZK)

        // Quick single-item checkout with single-use promo code ONEUSE (does NOT clear cart-corp-1!)
        catalog  <- facade.getCatalog
        bcCat     = catalog.categories(SampleCatalog.businessCardsId)
        quickItem = QuickOrderItem(
                      StorefrontTranslators.presetToConfigureCmd(
                        ConfigurationId.unsafe("cfg-quick-1"),
                        bcCat.id,
                        bcCat.presets.find(_.id == PresetId.unsafe("preset-bc-basic")).get,
                      ),
                      Currency.CZK,
                    )
        serverQ  <- facade.configureAndQuote(quickItem.cmd, Currency.CZK, ManufacturingSpeed.Standard, Some(token), None)
        opts     <- facade.getCheckoutOptions(token, CheckoutSource.QuickSingleLine(quickItem), Currency.CZK)
        confirm1 <- facade.submitCheckout(
                      token,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.QuickSingleLine(quickItem),
                        customer = custSnap,
                        billingAddress = customer.billingAddress,
                        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                        paymentMethod = PaymentMethod.InvoiceOnAccount,
                        promoCode = Some("ONEUSE"),
                      )
                    )
        // Cart is STILL intact after quick checkout!
        cartStillFull <- facade.getCart(token)
        // Reusing ONEUSE on cart checkout now fails because redemption incremented currentUses to maxUses (1)!
        reusedPromo   <- facade
                           .submitCheckout(
                             token,
                             SubmitCheckoutCmd(
                               source = CheckoutSource.FromCart,
                               customer = custSnap,
                               billingAddress = customer.billingAddress,
                               deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                               paymentMethod = PaymentMethod.InvoiceOnAccount,
                               promoCode = Some("ONEUSE"),
                             )
                           )
                           .either
        // Checkout cart without ONEUSE succeeds
        confirm2 <- facade.submitCheckout(
                      token,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.FromCart,
                        customer = custSnap,
                        billingAddress = customer.billingAddress,
                        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                        paymentMethod = PaymentMethod.InvoiceOnAccount,
                      )
                    )
        history  <- facade.listMyOrders(token)
      yield {
        assert(opts.prefill.invoiceApproved)
        assert(opts.prefill.invoiceDueDays == Some(14))
        assert(confirm1.order.status == OrderStatus.Confirmed)
        // Quick-order line is priced server-side from the configuration, not taken from the client
        assert(confirm1.order.lines.head.price.copy(quoteId = serverQ.pricing.effectiveQuote.quoteId) ==
          StorefrontTranslators.toLinePriceSnapshot(serverQ.pricing.effectiveQuote))
        assert(confirm1.order.totals.promoDiscountNet.isPositive)
        assert(confirm1.paymentInstructions == PaymentInstructions.InvoiceScheduled(14, NonEmptyString.unsafe(confirm1.order.orderNumber.value)))
        assert(cartStillFull.map(_.lines.size) == Some(1))
        assert(reusedPromo.isLeft)
        assert(confirm2.order.status == OrderStatus.Confirmed)
        assert(history.size == 2)
        assert(history.map(_.id).toSet == Set(confirm1.order.id, confirm2.order.id))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "draft artwork flows through cart & checkout to order line; post-checkout upload locks once accepted unless changes are requested" in {
      import mpbuilder.artwork.*
      import mpbuilder.backoffice.*

      for
        sf       <- Env.get[StorefrontFacade]
        bo       <- Env.get[BackofficeFacade]
        auth     <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        tok       = auth.session.token
        customer  = auth.customer.get
        empAuth  <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword)
        empTok    = empAuth.session.token

        // 1. Upload draft artwork during product configuration (owned by the signed-in customer)
        draftArt <- sf.uploadDraftArtwork(
                      sessionToken = tok,
                      componentKey = ComponentKey.Main,
                      expectedTrimSize = Dimension2D.A5,
                      expectedPageCount = Some(2),
                      payload = ArtworkUploadPayload(
                        fileName = NonEmptyString.unsafe("flyers-draft-press.pdf"),
                        mimeType = NonEmptyString.unsafe("application/pdf"),
                        sizeBytes = 1_850_000L,
                        downloadUrl = Some(tinyPdfUrl),
                        previewUrl = Some(NonEmptyString.unsafe("data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=")),
                        resolutionDpi = 300,
                        bleedMm = 3,
                        colorSpace = ColorSpace.CMYK,
                        pageCount = Some(2),
                      ),
                    )

        // 2. Add two items to cart: line 0 with draft artwork, line 1 without artwork yet
        _        <- sf.addConfiguredProductToCart(
                      sessionToken = tok,
                      cmd = flyersCmd(500),
                      currency = Currency.CZK,
                      speed = ManufacturingSpeed.Standard,
                      copies = Quantity.unsafe(1),
                      artworkIds = Map(ComponentKey.Main -> draftArt.id),
                    )
        _        <- sf.addConfiguredProductToCart(
                      sessionToken = tok,
                      cmd = flyersCmd(1000),
                      currency = Currency.CZK,
                      speed = ManufacturingSpeed.Standard,
                      copies = Quantity.unsafe(1),
                      artworkIds = Map.empty,
                    )

        // 3. Submit checkout -> draft artwork owner reassigned to OrderLineRef(order.id, 0)
        custSnap = OrderCustomerSnapshot(
                     customerId = Some(customer.id),
                     segment = customer.segment,
                     fullName = NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
                     email = customer.contact.email,
                     phone = customer.contact.phone,
                     companyName = customer.company.map(_.legalName),
                   )
        confirm  <- sf.submitCheckout(
                      tok,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.FromCart,
                        customer = custSnap,
                        billingAddress = customer.billingAddress,
                        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                        paymentMethod = PaymentMethod.InvoiceOnAccount,
                      )
                    )
        orderId   = confirm.order.id
        arts1    <- sf.listOrderArtworks(tok, orderId)

        // 4. Before acceptance (order is Confirmed), customer uploads missing artwork to line 1 -> succeeds
        line1Art <- sf.uploadOrderLineArtwork(
                      sessionToken = tok,
                      orderId = orderId,
                      lineIndex = 1,
                      componentKey = ComponentKey.Main,
                      payload = ArtworkUploadPayload(
                        fileName = NonEmptyString.unsafe("line2-artwork.pdf"),
                        mimeType = NonEmptyString.unsafe("application/pdf"),
                        sizeBytes = 900_000L,
                        resolutionDpi = 300,
                        bleedMm = 3,
                        colorSpace = ColorSpace.CMYK,
                        pageCount = Some(1),
                      ),
                    )

        // 5. Staff accepts the order -> subsequent customer new-upload is blocked with OrderAlreadyAcceptedForArtwork
        _        <- bo.acceptOrder(empTok, orderId, Some(NonEmptyString.unsafe("Accepted for prepress")))
        blocked  <- sf
                      .uploadOrderLineArtwork(
                        sessionToken = tok,
                        orderId = orderId,
                        lineIndex = 1,
                        componentKey = ComponentKey.Main,
                        payload = ArtworkUploadPayload(
                          fileName = NonEmptyString.unsafe("late-upload.pdf"),
                          mimeType = NonEmptyString.unsafe("application/pdf"),
                          sizeBytes = 500_000L,
                        ),
                      )
                      .either

        // 6. Staff requests changes on line1Art -> customer reuploadOrderArtworkPayload succeeds even after acceptance!
        _        <- bo.requestArtworkChanges(empTok, line1Art.id, NonEmptyString.unsafe("Please outline fonts"))
        fixedArt <- sf.reuploadOrderArtworkPayload(
                      sessionToken = tok,
                      orderId = orderId,
                      artworkId = line1Art.id,
                      payload = ArtworkUploadPayload(
                        fileName = NonEmptyString.unsafe("line2-artwork-v2.pdf"),
                        mimeType = NonEmptyString.unsafe("application/pdf"),
                        sizeBytes = 1_100_000L,
                        downloadUrl = Some(tinyPdfUrl),
                        resolutionDpi = 300,
                        bleedMm = 3,
                        colorSpace = ColorSpace.CMYK,
                        pageCount = Some(1),
                      ),
                    )
      yield {
        assert(draftArt.owner == ArtworkOwner.Draft(Shopper.Customer(customer.id)))
        assert(arts1.size == 1)
        assert(arts1.head.id == draftArt.id)
        assert(arts1.head.owner == ArtworkOwner.OrderLineRef(orderId, 0))
        assert(confirm.order.lines.head.artworkIds == Map(ComponentKey.Main -> draftArt.id))
        assert(line1Art.owner == ArtworkOwner.OrderLineRef(orderId, 1))
        assert(blocked == Left(StorefrontError.OrderAlreadyAcceptedForArtwork(orderId, OrderStatus.Accepted)))
        assert(fixedArt.revisionCount == 2)
        assert(fixedArt.latestRevision.file.fileName.value == "line2-artwork-v2.pdf")
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "line production instructions flow from cart to order, stay customer-editable until acceptance, then lock" in {
      import mpbuilder.backoffice.*

      for
        sf       <- Env.get[StorefrontFacade]
        bo       <- Env.get[BackofficeFacade]
        auth     <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        tok       = auth.session.token
        customer  = auth.customer.get
        empAuth  <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword)
        empTok    = empAuth.session.token
        added    <- sf.addConfiguredProductToCart(
                      sessionToken = tok,
                      cmd = flyersCmd(500),
                      currency = Currency.CZK,
                      productionNote = Some("  Logo side is the front  "),
                    )
        lineId    = added.lines.head.lineId
        blanked  <- sf.updateCartLineConfiguration(tok, lineId, flyersCmd(500), Currency.CZK, productionNote = Some("   "))
        edited   <- sf.updateCartLineConfiguration(tok, lineId, flyersCmd(500), Currency.CZK, productionNote = Some("Match Pantone 286 C"))

        custSnap  = OrderCustomerSnapshot(
                      customerId = Some(customer.id),
                      segment = customer.segment,
                      fullName = NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
                      email = customer.contact.email,
                    )
        confirm  <- sf.submitCheckout(
                      tok,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.FromCart,
                        customer = custSnap,
                        billingAddress = customer.billingAddress,
                        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                        paymentMethod = PaymentMethod.InvoiceOnAccount,
                      )
                    )
        orderId   = confirm.order.id
        orderLine = confirm.order.lines.head.lineId
        updated  <- sf.updateMyOrderLineProductionNote(tok, orderId, orderLine, Some("Match Pantone 286 C, cut tight to trim"))
        staffSees <- bo.getOrder(empTok, orderId)
        _        <- bo.acceptOrder(empTok, orderId, None)
        locked   <- sf.updateMyOrderLineProductionNote(tok, orderId, orderLine, Some("Too late")).either
      yield {
        assert(added.lines.head.productionNote.contains("Logo side is the front"))
        assert(blanked.lines.head.productionNote.isEmpty)
        assert(edited.lines.head.productionNote.contains("Match Pantone 286 C"))
        assert(confirm.order.lines.head.productionNote.contains("Match Pantone 286 C"))
        assert(updated.lines.head.productionNote.contains("Match Pantone 286 C, cut tight to trim"))
        assert(updated.statusHistory.exists(_.note.exists(_.startsWith("Production instructions updated"))))
        assert(staffSees.lines.head.productionNote == updated.lines.head.productionNote)
        assert(locked == Left(StorefrontError.OrderFailure(OrderError.ProductionNoteLocked(orderId, OrderStatus.Accepted))))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "the full product configuration (orientation, bleed, binding, delivery format, finish sides) is frozen on cart and order lines" in {
      val preset = SampleCatalog.booklets.presets.find(_.id == PresetId.unsafe("preset-booklet-a4-saddle")).get
      val cmd = StorefrontTranslators.presetToConfigureCmd(
        ConfigurationId.unsafe("cfg-booklet-full-spec"),
        SampleCatalog.bookletsId,
        preset,
        Some(preset.defaultSpecs.copy(orientation = Some(Orientation.Landscape), bleed = Some(NonNegativeMm.unsafe(2)))),
      )
      for
        sf      <- Env.get[StorefrontFacade]
        guest   <- guestToken
        other   <- guestToken
        added   <- sf.addConfiguredProductToCart(guest, cmd = cmd, currency = Currency.CZK)
        defaulted <- sf.addConfiguredProductToCart(other, cmd = flyersCmd(), currency = Currency.CZK)
        confirm <- sf.submitCheckout(
                     guest,
                     SubmitCheckoutCmd(
                       source = CheckoutSource.FromCart,
                       customer = OrderCustomerSnapshot(
                         customerId = None,
                         segment = CustomerSegment.Individual,
                         fullName = NonEmptyString.unsafe("Eva Spec"),
                         email = EmailAddress.unsafe("eva.spec@email.cz"),
                       ),
                       billingAddress = Address(
                         NonEmptyString.unsafe("Korunní 1"),
                         NonEmptyString.unsafe("Praha"),
                         NonEmptyString.unsafe("12000"),
                         NonEmptyString.unsafe("CZ"),
                       ),
                       deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                       paymentMethod = PaymentMethod.BankTransferQR,
                     )
                   )
      yield {
        val cartProduct = added.lines.head.product
        val specs       = cartProduct.specs
        assert(specs.dimensions == ProductSpecSnapshot.Dimensions.Flat2D(Dimension2D.A4))
        assert(specs.orientation.contains(ProductSpecSnapshot.Orientation.Landscape))
        assert(specs.bleed == NonNegativeMm.unsafe(2))
        assert(specs.binding.contains(ProductSpecSnapshot.Binding(ProductSpecSnapshot.BindingMethod.SaddleStitch, 16, selfCover = false)))
        assert(specs.deliveryFormat == ProductSpecSnapshot.DeliveryFormat.CutSingles)
        val coverFinish = cartProduct.component(ComponentKey.Cover).finishes
        assert(coverFinish.map(f => (f.finishId, f.finishType, f.side)) ==
          List((SampleCatalog.matteLaminationId, "Lamination", Some(FinishSnapshot.Side.Front))))
        // Artwork expectations follow the ordered binding: 16 pp minus a separate 4-page cover
        assert(cartProduct.expectedArtworkPages(ComponentKey.Body) == 12)
        assert(cartProduct.expectedArtworkPages(ComponentKey.Cover) == 2)
        // No bleed chosen: the digital-print default (3 mm) is frozen
        assert(defaulted.lines.head.product.specs.bleed == NonNegativeMm.unsafe(3))
        // The order line keeps exactly what the cart line froze
        assert(confirm.order.lines.head.product == cartProduct)
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "Storefront currency conversion computes EUR quotes from CZK pricelist via ExchangeRateProvider adapter" in {
      for
        facade      <- Env.get[StorefrontFacade]
        rateCzkEur  <- facade.getExchangeRate(Currency.CZK, Currency.EUR)
        rateEurCzk  <- facade.getExchangeRate(Currency.EUR, Currency.CZK)
        unsupported <- facade.getExchangeRate(Currency.CZK, Currency.GBP).either
        czkQuote    <- facade.configureAndQuote(flyersCmd(500), Currency.CZK)
        eurQuote    <- facade.configureAndQuote(flyersCmd(500), Currency.EUR)
        // Custom adapter test (e.g. future external rate provider returning 1 EUR = 20 CZK)
        customSvc    = CurrencyConversionService.make(ExchangeRateProvider.hardcoded(BigDecimal("20.00")))
        customEur   <- customSvc.convertQuoteResult(czkQuote, Currency.EUR)
      yield {
        assert(rateCzkEur.rate == BigDecimal("0.04"))
        assert(rateEurCzk.rate == BigDecimal("25.00"))
        assert(unsupported == Left(StorefrontError.UnsupportedCurrencyConversion(Currency.CZK, Currency.GBP)))
        assert(czkQuote.pricing.effectiveQuote.currency == Currency.CZK)
        assert(eurQuote.pricing.effectiveQuote.currency == Currency.EUR)
        assert(eurQuote.pricing.effectiveQuote.netTotal == (czkQuote.pricing.effectiveQuote.netTotal * rateCzkEur.rate).rounded)
        assert(
          eurQuote.pricing.effectiveQuote.grossTotal ==
            (eurQuote.pricing.effectiveQuote.netTotal + eurQuote.pricing.effectiveQuote.tax.taxAmount).rounded
        )
        assert(eurQuote.localizedBreakdown.size == czkQuote.localizedBreakdown.size)
        assert(
          eurQuote.localizedBreakdown.head.total ==
            (czkQuote.localizedBreakdown.head.total * rateCzkEur.rate).rounded
        )
        assert(customEur.pricing.effectiveQuote.currency == Currency.EUR)
        assert(customEur.pricing.effectiveQuote.netTotal == (czkQuote.pricing.effectiveQuote.netTotal * BigDecimal("0.05")).rounded)
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "Quantity & Speed Price Matrix computes volume breaks, savings badges, speed tiers, B2B discounts and EUR conversion" in {
      for
        facade    <- Env.get[StorefrontFacade]
        tiers      = PriceMatrixTiers.forAnchor(250)
        czkMatrix <- facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.CZK)
        eurMatrix <- facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.EUR)
        ref500    <- facade.configureAndQuote(flyersCmd(500), Currency.CZK, ManufacturingSpeed.Standard)
        auth      <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
        b2bMatrix <- facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.CZK, Some(auth.session.token))
      yield {
        assert(tiers.map(_.value) == List(100, 250, 500, 1000, 2500))
        assert(PriceMatrixTiers.forAnchor(1).map(_.value) == List(1, 2, 5, 10, 25))
        assert(czkMatrix.currency == Currency.CZK)
        assert(czkMatrix.speeds == List(ManufacturingSpeed.Economy, ManufacturingSpeed.Standard, ManufacturingSpeed.Express))
        assert(czkMatrix.rows.map(_.quantity.value) == List(100, 250, 500, 1000, 2500))

        // Baseline row has no savings badge; largest tier saves meaningfully per piece vs smallest tier
        assert(czkMatrix.rows.head.savingsVsSmallestPercent.isEmpty)
        assert(czkMatrix.rows.last.savingsVsSmallestPercent.exists(_ > BigDecimal(0)))

        // Unit net price decreases monotonically from smallest to largest tier on Standard speed
        val stdUnits = czkMatrix.rows.flatMap(_.cells.find(_.speed == ManufacturingSpeed.Standard)).map(_.unitNet.value)
        assert(stdUnits.size == 5)
        assert(stdUnits.head > stdUnits.last)

        // Economy <= Standard <= Express for the 500-piece row, and Standard cell matches configureAndQuote
        val row500 = czkMatrix.rows.find(_.quantity.value == 500).get
        val eco500 = row500.cells.find(_.speed == ManufacturingSpeed.Economy).get
        val std500 = row500.cells.find(_.speed == ManufacturingSpeed.Standard).get
        val exp500 = row500.cells.find(_.speed == ManufacturingSpeed.Express).get
        assert(eco500.netTotal.value <= std500.netTotal.value)
        assert(std500.netTotal.value <= exp500.netTotal.value)
        assert(std500.netTotal == ref500.pricing.effectiveQuote.netTotal)
        assert(std500.grossTotal == ref500.pricing.effectiveQuote.grossTotal)

        // EUR conversion matches CZK -> EUR rate
        assert(eurMatrix.currency == Currency.EUR)
        val eurStd500 = eurMatrix.rows.find(_.quantity.value == 500).get.cells.find(_.speed == ManufacturingSpeed.Standard).get
        assert(eurStd500.netTotal.value < std500.netTotal.value)

        // B2B signed-in customer receives lower prices in the matrix
        val b2bStd500 = b2bMatrix.rows.find(_.quantity.value == 500).get.cells.find(_.speed == ManufacturingSpeed.Standard).get
        assert(b2bStd500.netTotal.value < std500.netTotal.value)
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "draft artwork belongs to the session's shopper: other sessions cannot delete, attach or check it out; bad files are rejected" in {
      import mpbuilder.artwork.*

      val payload = ArtworkUploadPayload(fileName = NonEmptyString.unsafe("flyer.pdf"), downloadUrl = Some(tinyPdfUrl), pageCount = Some(2))
      def upload(tok: SessionToken, p: ArtworkUploadPayload = payload) =
        Env.get[StorefrontFacade].map(_.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), p))
      def dataUrl(mime: String, text: String) = Some(NonEmptyString.unsafe(DataUrl.encode(mime, Chunk.from(text.getBytes("UTF-8")))))
      def withArt(id: ArtworkId) = Map(ComponentKey.Main -> id)

      for
        sf         <- Env.get[StorefrontFacade]
        owner      <- sf.startSession
        thief      <- guestToken
        art        <- upload(owner.token)
        noSession  <- upload(SessionToken.unsafe("forged-token")).either
        html       <- upload(owner.token, payload.copy(downloadUrl = dataUrl("application/pdf", "<html><script>alert(1)</script></html>"))).either
        external   <- upload(owner.token, payload.copy(downloadUrl = Some(NonEmptyString.unsafe("https://evil.example/x.pdf")))).either
        bigPreview <- upload(owner.token, payload.copy(previewUrl = dataUrl("image/svg+xml", "<svg>" + "x" * (3 * 1024 * 1024) + "</svg>"))).either
        // the stored MIME type is the detected one, not the client's claim
        lying      <- upload(owner.token, payload.copy(mimeType = NonEmptyString.unsafe("text/html")))

        foreignDel <- sf.deleteDraftArtwork(thief, art.id).either
        foreignAdd <- sf.addConfiguredProductToCart(thief, flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id)).either
        unknownId  <- sf.addConfiguredProductToCart(owner.token, flyersCmd(500), Currency.CZK, artworkIds = withArt(ArtworkId.unsafe("art-999999"))).either
        quickItem   = QuickOrderItem(flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id))
        foreignBuy <- sf
                        .submitCheckout(
                          thief,
                          SubmitCheckoutCmd(
                            source = CheckoutSource.QuickSingleLine(quickItem),
                            customer = guestCustomer,
                            billingAddress = pragueAddress,
                            deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                            paymentMethod = PaymentMethod.BankTransferQR,
                          )
                        )
                        .either
        stillDraft <- Env.get[ArtworkService].map(_.getById(art.id))
        ownAdd     <- sf.addConfiguredProductToCart(owner.token, flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id))
        ownDel     <- sf.deleteDraftArtwork(owner.token, lying.id).either
      yield {
        val ownerShopper = owner.session.subject match
          case SessionSubject.Guest(id) => Shopper.Guest(id)
          case other                    => fail(s"expected a guest session, got $other")
        assert(noSession == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(html.left.exists {
          case StorefrontError.ArtworkFailure(ArtworkError.FileRejected(BlobError.UnsupportedFormat(None, _))) => true
          case _                                                                => false
        })
        assert(external == Left(StorefrontError.ArtworkFailure(ArtworkError.FileRejected(BlobError.UrlNotAllowed("https")))))
        assert(bigPreview.left.exists {
          case StorefrontError.ArtworkFailure(ArtworkError.FileRejected(BlobError.TooLarge(_, max))) => max == ArtworkStoragePolicy.default.maxPreviewBytes
          case _                                                       => false
        })
        assert(lying.latestRevision.file.mimeType.value == "application/pdf")
        assert(foreignDel == Left(StorefrontError.DraftArtworkNotOwned(art.id)))
        assert(foreignAdd == Left(StorefrontError.DraftArtworkNotOwned(art.id)))
        assert(unknownId == Left(StorefrontError.DraftArtworkNotOwned(ArtworkId.unsafe("art-999999"))))
        assert(foreignBuy == Left(StorefrontError.DraftArtworkNotOwned(art.id)))
        assert(stillDraft.owner == ArtworkOwner.Draft(ownerShopper))
        assert(ownAdd.lines.exists(_.artworkIds.get(ComponentKey.Main).contains(art.id)))
        assert(ownDel == Right(()))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "a cart line re-opens as its exact configuration and is edited in place; replaced artwork is deleted" in {
      import mpbuilder.artwork.*

      val payload = ArtworkUploadPayload(fileName = NonEmptyString.unsafe("flyer.pdf"), downloadUrl = Some(tinyPdfUrl), pageCount = Some(2))
      for
        sf       <- Env.get[StorefrontFacade]
        arts     <- Env.get[ArtworkService]
        catalog  <- Env.get[CatalogService]
        session  <- sf.startSession
        tok       = session.token
        first    <- sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload)
        other    <- sf.addConfiguredProductToCart(tok, flyersCmd(250), Currency.CZK)
        added    <- sf.addConfiguredProductToCart(
                      tok, flyersCmd(500), Currency.CZK, ManufacturingSpeed.Express, Quantity.unsafe(2),
                      Map(ComponentKey.Main -> first.id), Some("logo side first"),
                    )
        line      = added.lines.last
        config   <- sf.getCartLineConfiguration(tok, line.lineId)
        reopened <- catalog.configure(config.cmd)
        // the configurator re-opening the line lets go of its artwork without deleting it
        _        <- sf.deleteDraftArtwork(tok, first.id)
        kept     <- arts.getById(first.id).either
        second   <- sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload)
        edited   <- sf.updateCartLineConfiguration(
                      tok, line.lineId, flyersCmd(1000), Currency.CZK, ManufacturingSpeed.Standard,
                      Map(ComponentKey.Main -> second.id), Some("new note"),
                    )
        replaced <- arts.getById(first.id).either
        missing  <- sf.getCartLineConfiguration(tok, OrderLineId.unsafe("line-missing")).either
      yield {
        assert(config.lineId == line.lineId)
        assert(config.cmd.specs.bleed.isEmpty) // the default bleed is not pinned
        assert(StorefrontTranslators.toProductSnapshot(reopened.product) == line.product)
        assert(config.speed == ManufacturingSpeed.Express && config.copies == Quantity.unsafe(2))
        assert(config.artworks.get(ComponentKey.Main).map(_.id).contains(first.id))
        assert(config.productionNote.contains("logo side first"))
        assert(kept.isRight)

        val editedLine = edited.lines.find(_.lineId == line.lineId).get
        assert(edited.lines.map(_.lineId) == added.lines.map(_.lineId)) // same line, same position
        assert(editedLine.runQuantity == Quantity.unsafe(1000))
        assert(editedLine.speed == ManufacturingSpeed.Standard)
        assert(editedLine.copies == Quantity.unsafe(2))
        assert(editedLine.price.netAmount != line.price.netAmount)
        assert(editedLine.artworkIds == Map(ComponentKey.Main -> second.id))
        assert(editedLine.productionNote.contains("new note"))
        assert(edited.lines.head == other.lines.head)
        assert(replaced.isLeft)
        assert(missing == Left(StorefrontError.OrderFailure(OrderError.CartLineNotFound(OrderLineId.unsafe("line-missing")))))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "a line copied as an alternative gets its own copy of the artwork, so both lines can be checked out" in {
      import mpbuilder.artwork.*

      val payload = ArtworkUploadPayload(fileName = NonEmptyString.unsafe("flyer.pdf"), downloadUrl = Some(tinyPdfUrl), pageCount = Some(2))
      for
        sf       <- Env.get[StorefrontFacade]
        arts     <- Env.get[ArtworkService]
        session  <- sf.startSession
        tok       = session.token
        art      <- sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload)
        original <- sf.addConfiguredProductToCart(tok, flyersCmd(500), Currency.CZK, artworkIds = Map(ComponentKey.Main -> art.id))
        config   <- sf.getCartLineConfiguration(tok, original.lines.head.lineId)
        copied   <- sf.addConfiguredProductToCart(
                      tok, config.cmd.copy(specs = config.cmd.specs.copy(quantity = Quantity.unsafe(1000))), Currency.CZK,
                      artworkIds = config.artworks.view.mapValues(_.id).toMap,
                    )
        copyArt   = copied.lines.last.artworkIds(ComponentKey.Main)
        copyView <- arts.getById(copyArt)
        placed   <- sf.submitCheckout(
                      tok,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.FromCart,
                        customer = guestCustomer,
                        billingAddress = pragueAddress,
                        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                        paymentMethod = PaymentMethod.BankTransferQR,
                      ),
                    )
        claimedA <- arts.getById(art.id)
        claimedB <- arts.getById(copyArt)
      yield {
        assert(copied.lines.size == 2)
        assert(copyArt != art.id)
        assert(copyView.componentKey == ComponentKey.Main && copyView.owner == art.owner)
        assert(copied.lines.head.artworkIds(ComponentKey.Main) == art.id)
        assert(claimedA.owner == ArtworkOwner.OrderLineRef(placed.order.id, 0))
        assert(claimedB.owner == ArtworkOwner.OrderLineRef(placed.order.id, 1))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "signing in carries the guest's cart and drafts over to the customer; a failed sign-in keeps the guest session; sign-out starts a new guest" in {
      import mpbuilder.artwork.*

      val payload = ArtworkUploadPayload(fileName = NonEmptyString.unsafe("flyer.pdf"), downloadUrl = Some(tinyPdfUrl), pageCount = Some(2))
      for
        sf        <- Env.get[StorefrontFacade]
        guest     <- sf.startSession
        art       <- sf.uploadDraftArtwork(guest.token, ComponentKey.Main, Dimension2D.A5, Some(2), payload)
        guestCart <- sf.addConfiguredProductToCart(guest.token, flyersCmd(250), Currency.CZK)
        badLogin  <- sf.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("wrong")).either
        stillMine <- sf.currentSession(guest.token)
        signedIn  <- sf.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        auth       = signedIn.session
        moved     <- Env.get[ArtworkService].map(_.getById(art.id))
        added     <- sf.addConfiguredProductToCart(auth.token, flyersCmd(500), Currency.CZK, artworkIds = Map(ComponentKey.Main -> art.id))
        oldToken  <- sf.uploadDraftArtwork(guest.token, ComponentKey.Main, Dimension2D.A5, Some(2), payload).either
        signedOut <- sf.logout(auth.token)
        afterOut  <- sf.currentSession(auth.token).either
        newGuest  <- sf.getCart(signedOut.token)
      yield {
        val customerId = auth.customer.map(_.id).get
        assert(badLogin.isLeft)
        assert(stillMine.session.token == guest.token)
        assert(auth.token != guest.token && auth.isSignedIn)
        assert(moved.owner == ArtworkOwner.Draft(Shopper.Customer(customerId)))
        assert(added.owner == Shopper.Customer(customerId))
        assert(added.lines.map(_.lineId) == guestCart.lines.map(_.lineId) :+ added.lines.last.lineId)
        assert(added.lines.last.artworkIds.get(ComponentKey.Main).contains(art.id))
        assert(oldToken == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(!signedOut.isSignedIn && signedOut.token != auth.token)
        assert(afterOut == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(signedIn.droppedCartLines.isEmpty)
        assert(newGuest.isEmpty)
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "order-line revisions are capped per customer tier and a capped upload stores nothing" in {
      import mpbuilder.artwork.*
      for
        sf     <- Env.get[StorefrontFacade]
        auth   <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        tok     = auth.session.token
        isB2b   = auth.customer.exists(_.isActiveB2b)
        limit   = ArtworkStoragePolicy.default.b2b.maxRevisionsPerArtwork
        confirm <- sf.submitCheckout(
                     tok,
                     SubmitCheckoutCmd(
                       source = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(500), Currency.CZK)),
                       customer = guestCustomer.copy(customerId = auth.customer.map(_.id)),
                       billingAddress = pragueAddress,
                       deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                       paymentMethod = PaymentMethod.BankTransferQR,
                     )
                   )
        orderId  = confirm.order.id
        payload  = ArtworkUploadPayload(fileName = NonEmptyString.unsafe("rev.pdf"), downloadUrl = Some(tinyPdfUrl), pageCount = Some(2))
        first   <- sf.uploadOrderLineArtwork(tok, orderId, 0, ComponentKey.Main, payload)
        _       <- Kyo.foreachDiscard((2 to limit).toList)(_ => sf.reuploadOrderArtworkPayload(tok, orderId, first.id, payload).unit)
        capped  <- sf.reuploadOrderArtworkPayload(tok, orderId, first.id, payload).either
        blobs   <- Env.get[BlobStorage]
        orphan  <- blobs.get(s"artwork/${first.id.value}/r${limit + 1}-rev.pdf")
      yield {
        assert(isB2b)
        assert(capped == Left(StorefrontError.ArtworkFailure(ArtworkError.TooManyRevisions(first.id, limit))))
        assert(orphan.isEmpty)
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "company registry lookup needs a session, resolves IČO / DIČ, and checkout normalises & validates Czech company ids" in {
      for
        sf        <- Env.get[StorefrontFacade]
        guest     <- guestToken
        byIco     <- sf.lookupCompany(guest, "289 911 25")
        byDic     <- sf.lookupCompany(guest, "cz28991125")
        missing   <- sf.lookupCompany(guest, "87654334").either
        badDigit  <- sf.lookupCompany(guest, "28991126").either
        noSession <- sf.lookupCompany(SessionToken.unsafe("nope"), "28991125").either
        company    = guestCustomer.copy(
                       segment = CustomerSegment.Business,
                       companyName = Some(NonEmptyString.unsafe("Atelier Nova s.r.o.")),
                       companyRegNo = Some(NonEmptyString.unsafe("289 911 26")),
                     )
        quick      = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(250), Currency.CZK))
        cmd        = SubmitCheckoutCmd(
                       source = quick,
                       customer = company,
                       billingAddress = pragueAddress,
                       deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                       paymentMethod = PaymentMethod.BankTransferQR,
                     )
        rejected  <- sf.submitCheckout(guest, cmd).either
        placed    <- sf.submitCheckout(
                       guest,
                       cmd.copy(customer = company.copy(companyRegNo = Some(NonEmptyString.unsafe("289 911 25")), vatId = Some(NonEmptyString.unsafe("cz28991125")))),
                     )
        foreign   <- sf.submitCheckout(
                       guest,
                       cmd.copy(billingAddress = pragueAddress.copy(countryCode = NonEmptyString.unsafe("DE")), customer = company.copy(companyRegNo = Some(NonEmptyString.unsafe("HRB 12345")))),
                     )
      yield {
        assert(byIco.legalName.value == "Atelier Nova s.r.o.")
        assert(byIco.address.map(_.city.value).contains("Praha 10"))
        assert(byDic == byIco)
        assert(missing == Left(StorefrontError.CompanyLookupFailure(CompanyLookupError.NotFound("87654334"))))
        assert(badDigit.left.exists(_.isInstanceOf[StorefrontError.CompanyLookupFailure]))
        assert(noSession.left.exists(_.isInstanceOf[StorefrontError.IdentityFailure]))
        assert(rejected.left.exists {
          case StorefrontError.CustomerFailure(_: CustomerError.InvalidCompanyIdentifier) => true
          case _                                                                         => false
        })
        assert(placed.order.customer.companyRegNo.map(_.value).contains("28991125"))
        assert(placed.order.customer.vatId.map(_.value).contains("CZ28991125"))
        assert(foreign.order.customer.companyRegNo.map(_.value).contains("HRB12345"))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)
  }
