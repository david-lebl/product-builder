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
  *   1. Agency OTP login by IČO / DIČ + customer password login + employee password login
  *   2. Dual pricing (walk-in base price vs B2B customer savings) + localized EN/CS breakdown
  *   3. Configurator option & parameter cap discovery (`finishParameterLimits`, speed tier availability)
  *   4. Full shopping cart lifecycle (`createCart`, `add`, `updateCopies`, `applyPromo`, `removePromo`)
  *   5. Checkout options & submission:
  *      - Guest BankTransferQR + `FREESHIP` promo -> waived courier fee + SPD 1.0 QR payload + cart cleared
  *      - Corporate Print Shop Pro `InvoiceOnAccount` -> auto-confirmed + `InvoiceScheduled` + order history
  *      - Quick single-item checkout -> leaves existing shopping cart untouched
  *      - Promo redemption counter enforcement (`ONEUSE` single-use code fails on 2nd checkout!)
  */
class StorefrontFacadeSpec extends Test[Any]:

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
    "Agency OTP login via IČO, Customer password login, and Employee session rejection work seamlessly" in {
      import mpbuilder.backoffice.BackofficeFacade
      for
        facade   <- Env.get[StorefrontFacade]
        bo       <- Env.get[BackofficeFacade]
        otpInbox <- Env.get[InMemoryOtpInbox]
        g1       <- facade.startSession
        guestNotCust <- facade.currentCustomer(g1.token).either
        // 1) Agency OTP login via Czech Company Registration Number (IČO = 12345678 -> Print Shop Pro)
        ch       <- facade.requestCustomerOtp(LoginIdentifier.CompanyRegNo(NonEmptyString.unsafe("12345678")))
        codeOpt  <- otpInbox.codeFor(ch.challengeId)
        otpAuth  <- facade.verifyOtp(g1.token, ch.challengeId, codeOpt.get)
        // 2) Customer password login
        g2       <- facade.startSession
        pwAuth   <- facade.loginWithPassword(g2.token, EmailAddress.unsafe("marie@graphicdesign.cz"), SampleIdentity.demoCustomerPassword)
        // 3) Employee password login refused on Storefront, and employee token rejected on Storefront
        g3       <- facade.startSession
        empDenied <- facade.loginWithPassword(g3.token, SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).either
        empAuth  <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword)
        notShop  <- facade.currentCustomer(empAuth.session.token).either
        // 4) Suspended customer blocked from OTP login
        suspRes  <- facade.requestCustomerOtp(LoginIdentifier.Email(EmailAddress.unsafe("karel@suspendedco.cz"))).either
      yield {
        assert(guestNotCust == Left(StorefrontError.NotACustomerSession))
        assert(otpAuth.session.customer.exists(_.company.exists(_.legalName.value == "Print Shop Pro s.r.o.")))
        assert(pwAuth.session.customer.exists(_.tier == CustomerTier.Silver))
        assert(empDenied == Left(StorefrontError.NotAShopperSession))
        assert(notShop == Left(StorefrontError.NotAShopperSession))
        assert(suspRes.isLeft)
      }
    }.provideRuntime().atTime(validNow)

    "configureAndQuote returns dual base-vs-customer pricing, EN/CS breakdown, speed options, and finish parameter limits" in {
      for
        facade   <- Env.get[StorefrontFacade]
        guest    <- facade.startSession
        auth     <- facade.loginWithPassword(guest.token, EmailAddress.unsafe("petr@megacorp.cz"), SampleIdentity.demoCustomerPassword)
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
        guest    <- facade.startSession
        tok       = guest.token
        added    <- facade.addConfiguredProductToCart(tok, flyersCmd(250), Currency.CZK, copies = Quantity.unsafe(1))
        lineId    = added.lines.head.lineId
        doubled  <- facade.updateCartLineCopies(tok, lineId, Quantity.unsafe(2))
        // Apply FREESHIP promo to cart
        withFree <- facade.applyCartPromo(tok, "FREESHIP")
        opts     <- facade.getCheckoutOptions(tok, CheckoutSource.Cart, Currency.CZK)
        preview  <- facade.previewCheckout(
                      sessionToken = tok,
                      source = CheckoutSource.Cart,
                      currency = Currency.CZK,
                      deliveryChoice = Some(DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress)),
                    )
        // Guest cannot choose InvoiceOnAccount
        badInv   <- facade
                      .submitCheckout(
                        tok,
                        SubmitCheckoutCmd(
                          source = CheckoutSource.Cart,
                          customer = guestCustomer,
                          billingAddress = pragueAddress,
                          deliveryChoice = DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress),
                          paymentMethod = PaymentMethod.InvoiceOnAccount,
                        ),
                      )
                      .either
        // Guest succeeds with BankTransferQR
        confirm  <- facade.submitCheckout(
                      tok,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.Cart,
                        customer = guestCustomer,
                        billingAddress = pragueAddress,
                        deliveryChoice = DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress),
                        paymentMethod = PaymentMethod.BankTransferQR,
                        customerNote = Some("Leave at reception"),
                      ),
                    )
        afterCart <- facade.getCart(tok)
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
        // Cart removed after basket checkout
        assert(afterCart.isEmpty)
      }
    }.provideRuntime().atTime(validNow)

    "Corporate InvoiceOnAccount auto-confirms, redeems single-use promo once, quick checkout preserves cart, and listMyOrders shows history" in {
      for
        facade   <- Env.get[StorefrontFacade]
        guest    <- facade.startSession
        auth     <- facade.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        token     = auth.session.token
        customer  = auth.session.customer.get
        custSnap  = StorefrontTranslators.toOrderCustomerSnapshot(customer)

        // Add item to persistent shopping cart
        _        <- facade.addConfiguredProductToCart(token, flyersCmd(500), Currency.CZK)

        // Quick single-item checkout with single-use promo code ONEUSE (does NOT clear cart!)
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
                      ),
                    )
        // Cart is STILL intact after quick checkout!
        cartStillFull <- facade.getCart(token)
        // Reusing ONEUSE on cart checkout now fails because redemption incremented currentUses to maxUses (1)!
        reusedPromo   <- facade
                           .submitCheckout(
                             token,
                             SubmitCheckoutCmd(
                               source = CheckoutSource.Cart,
                               customer = custSnap,
                               billingAddress = customer.billingAddress,
                               deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                               paymentMethod = PaymentMethod.InvoiceOnAccount,
                               promoCode = Some("ONEUSE"),
                             ),
                           )
                           .either
        // Checkout cart without ONEUSE succeeds
        confirm2 <- facade.submitCheckout(
                      token,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.Cart,
                        customer = custSnap,
                        billingAddress = customer.billingAddress,
                        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                        paymentMethod = PaymentMethod.InvoiceOnAccount,
                      ),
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
        assert(cartStillFull.exists(_.lines.size == 1))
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
        guest    <- sf.startSession
        auth     <- sf.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        tok       = auth.session.token
        customer  = auth.session.customer.get
        empAuth  <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword)
        empTok    = empAuth.session.token

        // 1. Upload draft artwork during product configuration
        draftArt <- sf.uploadDraftArtwork(
                      sessionToken = tok,
                      componentKey = ComponentKey.Main,
                      expectedTrimSize = Dimension2D.A5,
                      expectedPageCount = Some(2),
                      payload = ArtworkUploadPayload(
                        fileName = NonEmptyString.unsafe("flyers-draft-press.pdf"),
                        mimeType = NonEmptyString.unsafe("application/pdf"),
                        sizeBytes = 1_850_000L,
                        downloadUrl = Some(
                          NonEmptyString.unsafe(
                            DataUrl.encode("application/pdf", Chunk.from("%PDF-1.4\n%%EOF".getBytes("UTF-8")))
                          )
                        ),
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
                        source = CheckoutSource.Cart,
                        customer = custSnap,
                        billingAddress = customer.billingAddress,
                        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                        paymentMethod = PaymentMethod.InvoiceOnAccount,
                      ),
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
                        downloadUrl = Some(
                          NonEmptyString.unsafe(
                            DataUrl.encode("application/pdf", Chunk.from("%PDF-1.4\n%%EOF".getBytes("UTF-8")))
                          )
                        ),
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
                          downloadUrl = Some(
                            NonEmptyString.unsafe(
                              DataUrl.encode("application/pdf", Chunk.from("%PDF-1.4\n%%EOF".getBytes("UTF-8")))
                            )
                          ),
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
                        downloadUrl = Some(
                          NonEmptyString.unsafe(
                            DataUrl.encode("application/pdf", Chunk.from("%PDF-1.4\n%%EOF".getBytes("UTF-8")))
                          )
                        ),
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
        guest    <- sf.startSession
        auth     <- sf.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        tok       = auth.session.token
        customer  = auth.session.customer.get
        empAuth  <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword)
        empTok    = empAuth.session.token

        added    <- sf.addConfiguredProductToCart(
                      sessionToken = tok,
                      cmd = flyersCmd(500),
                      currency = Currency.CZK,
                      productionNote = Some("  Logo side is the front  "),
                    )
        lineId    = added.lines.head.lineId
        blanked  <- sf.updateCartLineProductionNote(tok, lineId, Some("   "))
        edited   <- sf.updateCartLineProductionNote(tok, lineId, Some("Match Pantone 286 C"))

        custSnap  = OrderCustomerSnapshot(
                      customerId = Some(customer.id),
                      segment = customer.segment,
                      fullName = NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
                      email = customer.contact.email,
                    )
        confirm  <- sf.submitCheckout(
                      tok,
                      SubmitCheckoutCmd(
                        source = CheckoutSource.Cart,
                        customer = custSnap,
                        billingAddress = customer.billingAddress,
                        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                        paymentMethod = PaymentMethod.InvoiceOnAccount,
                      ),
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
        guest   <- sf.startSession
        tok      = guest.token
        added   <- sf.addConfiguredProductToCart(sessionToken = tok, cmd = cmd, currency = Currency.CZK)
        defaulted <- sf.addConfiguredProductToCart(sessionToken = tok, cmd = flyersCmd(), currency = Currency.CZK)
        confirm <- sf.submitCheckout(
                     tok,
                     SubmitCheckoutCmd(
                       source = CheckoutSource.Cart,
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
                     ),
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
        assert(defaulted.lines.last.product.specs.bleed == NonNegativeMm.unsafe(3))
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
        guest     <- facade.startSession
        auth      <- facade.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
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

    "draft artwork ownership is isolated per shopper, carried across sign-in, preserved on failed or staff sign-in, and cleared on logout" in {
      import mpbuilder.artwork.*

      val pdfPayload = ArtworkUploadPayload(
        fileName = NonEmptyString.unsafe("guest-flyer.pdf"),
        mimeType = NonEmptyString.unsafe("application/pdf"),
        sizeBytes = 64_000L,
        downloadUrl = Some(
          NonEmptyString.unsafe(
            DataUrl.encode("application/pdf", Chunk.from("%PDF-1.4\n%%EOF".getBytes("UTF-8")))
          )
        ),
        resolutionDpi = 300,
        bleedMm = 3,
        colorSpace = ColorSpace.CMYK,
        pageCount = Some(2),
      )

      for
        sf        <- Env.get[StorefrontFacade]
        guestA    <- sf.startSession
        guestB    <- sf.startSession
        draftA    <- sf.uploadDraftArtwork(guestA.token, ComponentKey.Main, Dimension2D.A5, Some(2), pdfPayload)

        // Forged token and another shopper's session cannot delete, add to cart, or check out A's draft
        forgedTok  = SessionToken.unsafe("forged-token-999")
        forgedDel <- sf.deleteDraftArtwork(forgedTok, draftA.id).either
        otherDel   <- sf.deleteDraftArtwork(guestB.token, draftA.id).either
        unknownDel <- sf.deleteDraftArtwork(guestB.token, ArtworkId.unsafe("art-missing")).either
        otherCart  <- sf.addConfiguredProductToCart(guestB.token, flyersCmd(250), Currency.CZK, artworkIds = Map(ComponentKey.Main -> draftA.id)).either
        otherBuy  <- sf
                       .submitCheckout(
                         guestB.token,
                         SubmitCheckoutCmd(
                           source = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(250), Currency.CZK, artworkIds = Map(ComponentKey.Main -> draftA.id))),
                           customer = guestCustomer,
                           billingAddress = pragueAddress,
                           deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                           paymentMethod = PaymentMethod.BankTransferQR,
                         ),
                       )
                       .either

        // Failed password login keeps guestA active and keeps draftA owned by guestA
        badPw     <- sf.loginWithPassword(guestA.token, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("wrong")).either
        stillGuest <- sf.currentSession(guestA.token)

        // Staff sign-in is refused with NotAShopperSession, leaving guestA + draftA untouched
        staffTry  <- sf.loginWithPassword(guestA.token, SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).either
        afterStaff <- sf.currentSession(guestA.token)

        // Valid customer login upgrades guestA -> customer session, transfers draftA, and revokes old guest token
        signedIn  <- sf.loginWithPassword(guestA.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        oldGuestGone <- sf.currentSession(guestA.token).either
        cust       = signedIn.session.customer.get
        custSnap   = StorefrontTranslators.toOrderCustomerSnapshot(cust)
        confirm   <- sf.submitCheckout(
                       signedIn.session.token,
                       SubmitCheckoutCmd(
                         source = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(250), Currency.CZK, artworkIds = Map(ComponentKey.Main -> draftA.id))),
                         customer = custSnap,
                         billingAddress = cust.billingAddress,
                         deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                         paymentMethod = PaymentMethod.InvoiceOnAccount,
                       ),
                     )

        // Logout revokes customer session and returns a fresh active guest session
        freshGuest <- sf.logout(signedIn.session.token)
        oldCustGone <- sf.currentSession(signedIn.session.token).either
        newSess    <- sf.currentSession(freshGuest.token)
      yield {
        assert(forgedDel.left.exists { case StorefrontError.IdentityFailure(IdentityError.SessionNotFound) => true; case _ => false })
        // Other shopper sees exact same DraftArtworkNotFound as missing artwork (no existence leak)
        assert(otherDel == Left(StorefrontError.DraftArtworkNotFound(draftA.id)))
        assert(unknownDel == Left(StorefrontError.DraftArtworkNotFound(ArtworkId.unsafe("art-missing"))))
        assert(otherCart == Left(StorefrontError.DraftArtworkNotFound(draftA.id)))
        assert(otherBuy == Left(StorefrontError.DraftArtworkNotFound(draftA.id)))
        assert(badPw.isLeft)
        assert(stillGuest.isGuest && stillGuest.token == guestA.token)
        assert(staffTry == Left(StorefrontError.NotAShopperSession))
        assert(afterStaff.isGuest && afterStaff.token == guestA.token)
        assert(signedIn.session.isAuthenticated)
        assert(oldGuestGone == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(confirm.order.lines.head.artworkIds == Map(ComponentKey.Main -> draftA.id))
        assert(freshGuest.isGuest)
        assert(freshGuest.token != signedIn.session.token)
        assert(oldCustGone == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(newSess.isGuest && newSess.token == freshGuest.token)
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "shopper single cart enforces unique artwork, merges/drops on sign-in, and resets for fresh guest on sign-out" in {
      import mpbuilder.artwork.*

      val minimalPdf = Chunk.from("%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n".getBytes("UTF-8"))
      val pdfPayload = ArtworkUploadPayload(
        fileName = NonEmptyString.unsafe("flyer-art.pdf"),
        downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("application/pdf", minimalPdf))),
        resolutionDpi = 300,
        bleedMm = 3,
        colorSpace = ColorSpace.CMYK,
        pageCount = Some(2),
        sizeBytes = minimalPdf.size.toLong,
      )

      for
        sf        <- Env.get[StorefrontFacade]
        // 1. Guest1 uploads draft, adds line with draft, cannot attach same draft to a second cart line
        guest1    <- sf.startSession
        draft1    <- sf.uploadDraftArtwork(guest1.token, ComponentKey.Main, Dimension2D.A5, Some(2), pdfPayload)
        _         <- sf.addConfiguredProductToCart(guest1.token, flyersCmd(250), Currency.CZK, artworkIds = Map(ComponentKey.Main -> draft1.id))
        dupInCart <- sf.addConfiguredProductToCart(guest1.token, flyersCmd(500), Currency.CZK, artworkIds = Map(ComponentKey.Main -> draft1.id)).either

        // 2. Guest1 signs in to customer with empty cart -> moves guest cart to customer
        moveLogin <- sf.loginWithPassword(guest1.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        oldG1Gone <- sf.currentSession(guest1.token).either
        custCart1 <- sf.getCart(moveLogin.session.token)

        // 3. Sign out -> fresh guest has empty cart; customer cart stays persisted on customer
        afterOut1 <- sf.logout(moveLogin.session.token)
        guestOutC <- sf.getCart(afterOut1.token)

        // 4. Guest2 adds same-currency (CZK) item -> signs in -> merges into existing customer cart (2 lines)
        _         <- sf.addConfiguredProductToCart(afterOut1.token, flyersCmd(1000), Currency.CZK)
        mergeIn   <- sf.loginWithPassword(afterOut1.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        custCart2 <- sf.getCart(mergeIn.session.token)

        // 5. Guest3 (from logout) adds mismatched-currency (USD) item -> signs in -> customer CZK cart kept, 1 line dropped
        afterOut2 <- sf.logout(mergeIn.session.token)
        _         <- sf.addConfiguredProductToCart(afterOut2.token, flyersCmd(250), Currency.USD)
        dropIn    <- sf.loginWithPassword(afterOut2.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        custCart3 <- sf.getCart(dropIn.session.token)
      yield {
        assert(dupInCart == Left(StorefrontError.OrderFailure(OrderError.ArtworkAlreadyInCart(draft1.id))))
        assert(oldG1Gone == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(moveLogin.droppedCartLines == 0)
        assert(custCart1.exists(c => c.lines.size == 1 && c.lines.head.artworkIds == Map(ComponentKey.Main -> draft1.id)))
        assert(guestOutC.isEmpty)
        assert(mergeIn.droppedCartLines == 0)
        assert(custCart2.exists(_.lines.size == 2))
        assert(dropIn.droppedCartLines == 1)
        assert(custCart3.exists(c => c.currency == Currency.CZK && c.lines.size == 2))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)
  }
