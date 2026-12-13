package mpbuilder.sample

import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.identity.memory.InMemoryOtpInbox
import mpbuilder.ordering.*
import mpbuilder.ordering.demo.SampleDeliveryCatalog
import mpbuilder.shared.*
import mpbuilder.storefront.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*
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
class StorefrontFacadeSpec extends CESpec:

  private val validNow = Instant.parse("2025-06-15T12:00:00Z")

  private val pragueAddress = Address(
    street = NonEmptyString.unsafe("Vinohradská 10"),
    city = NonEmptyString.unsafe("Praha"),
    postalCode = NonEmptyString.unsafe("12000"),
    countryCode = NonEmptyString.unsafe("CZ")
  )

  private val guestCustomer = OrderCustomerSnapshot(
    customerId = None,
    segment = CustomerSegment.Individual,
    fullName = NonEmptyString.unsafe("Anna Nová"),
    email = EmailAddress.unsafe("anna@example.com"),
    phone = Some(NonEmptyString.unsafe("+420 600 111 222"))
  )

  private def guestToken =
    Env.get[StorefrontFacade].flatMap(_.startSession).map(_.token)

  /** Signs a fresh guest session in: the storefront always upgrades the caller's existing session. */
  private def signIn(email: EmailAddress, password: NonEmptyString) =
    for
      sf    <- Env.get[StorefrontFacade]
      guest <- sf.startSession
      auth  <- sf.loginWithPassword(guest.token, email, password).ok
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
          inkConfiguration = Some(InkConfiguration.cmyk4_4)
        )
      ),
      specs = ProductSpecs(
        dimensions = ProductDimensions.Flat2D(Dimension2D.A5),
        quantity = Quantity.unsafe(qty),
        orientation = Some(Orientation.Portrait)
      )
    )

  "StorefrontFacadeSpec" - {
    "Agency OTP login via IČO, Customer password login, and Employee password login work seamlessly" in {
      for
        facade   <- Env.get[StorefrontFacade]
        otpInbox <- Env.get[InMemoryOtpInbox]
        // 1) Agency OTP login via Czech Company Registration Number (IČO = 12345601 -> Print Shop Pro)
        ch      <- facade.requestCustomerOtp(LoginIdentifier.CompanyRegNo(NonEmptyString.unsafe("12345601"))).ok
        codeOpt <- otpInbox.codeFor(ch.challengeId)
        guest   <- facade.startSession
        otpAuth <- facade.verifyOtp(guest.token, ch.challengeId, codeOpt.get).map(_.session).ok
        // Signing in replaces the guest session: the old token stops working
        oldGuest <- facade.currentSession(guest.token).either
        // 2) Customer password login
        pwAuth <- signIn(EmailAddress.unsafe("marie@graphicdesign.cz"), SampleIdentity.demoCustomerPassword)
        // 3) Staff credentials are refused on the storefront; the caller keeps their guest session
        guest2  <- facade.startSession
        empAuth <- facade
          .loginWithPassword(
            guest2.token,
            SampleIdentity.adminEmployeePrincipal.email,
            SampleIdentity.demoEmployeePassword
          )
          .either
        kept <- facade.currentSession(guest2.token).ok
        // 4) Suspended customer blocked from OTP login
        suspRes <- facade.requestCustomerOtp(LoginIdentifier.Email(EmailAddress.unsafe("karel@suspendedco.cz"))).either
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
        facade <- Env.get[StorefrontFacade]
        auth   <- signIn(EmailAddress.unsafe("petr@megacorp.cz"), SampleIdentity.demoCustomerPassword)
        // Configure flyers as Platinum customer (MegaCorp) in CZK
        quotedCs <- facade
          .configureAndQuote(
            cmd = flyersCmd(500),
            currency = Currency.CZK,
            speed = ManufacturingSpeed.Standard,
            sessionToken = Some(auth.session.token),
            lang = Language.Cs
          )
          .ok
        quotedEn <- facade
          .configureAndQuote(
            cmd = flyersCmd(500),
            currency = Currency.CZK,
            speed = ManufacturingSpeed.Standard,
            sessionToken = Some(auth.session.token),
            lang = Language.En
          )
          .ok
        // Check finish parameter cap discovery (Scoring max creases on heavy 350gsm board on Digital)
        limits <- facade
          .finishParameterLimits(
            categoryId = SampleCatalog.brochuresId,
            componentKey = ComponentKey.Main,
            materialId = SampleCatalog.coatedGlossy350gsmId,
            printingMethodId = Some(SampleCatalog.digitalId)
          )
          .ok
      yield {
        // MegaCorp Platinum agreement gives meaningful savings over walk-in base price
        assert(quotedCs.pricing.walkInBaseQuote.isDefined)
        assert(quotedCs.pricing.effectiveQuote.netTotal < quotedCs.pricing.walkInBaseQuote.get.netTotal)
        assert(quotedCs.pricing.savingsNet.exists(_.isPositive))
        assert(quotedCs.pricing.savingsPercent.exists(_ > BigDecimal(0)))
        // Speed tier cards populated with surcharge labels
        assert(quotedCs.speedOptions.map(_.speed).toSet == ManufacturingSpeed.values.toSet)
        assert(
          quotedCs.speedOptions.find(_.speed == ManufacturingSpeed.Express).exists(_.surchargePercent > BigDecimal(0))
        )
        assert(
          quotedCs.speedOptions.find(_.speed == ManufacturingSpeed.Economy).exists(_.surchargePercent < BigDecimal(0))
        )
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
        facade <- Env.get[StorefrontFacade]
        guest  <- guestToken
        added  <- facade.addConfiguredProductToCart(guest, flyersCmd(250), Currency.CZK, copies = Quantity.unsafe(1)).ok
        lineId = added.lines.head.lineId
        doubled <- facade.updateCartLineCopies(guest, lineId, Quantity.unsafe(2)).ok
        // Apply FREESHIP promo to cart
        withFree <- facade.applyCartPromo(guest, "FREESHIP").ok
        opts     <- facade.getCheckoutOptions(guest, CheckoutSource.FromCart, Currency.CZK).ok
        preview  <- facade
          .previewCheckout(
            sessionToken = guest,
            source = CheckoutSource.FromCart,
            currency = Currency.CZK,
            deliveryChoice = Some(DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress))
          )
          .ok
        // Guest cannot choose InvoiceOnAccount
        badInv <- facade
          .submitCheckout(
            guest,
            SubmitCheckoutCmd(
              source = CheckoutSource.FromCart,
              customer = guestCustomer,
              billingAddress = pragueAddress,
              deliveryChoice = DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress),
              paymentMethod = PaymentMethod.InvoiceOnAccount
            )
          )
          .either
        // Guest succeeds with BankTransferQR
        confirm <- facade
          .submitCheckout(
            guest,
            SubmitCheckoutCmd(
              source = CheckoutSource.FromCart,
              customer = guestCustomer,
              billingAddress = pragueAddress,
              deliveryChoice = DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress),
              paymentMethod = PaymentMethod.BankTransferQR,
              customerNote = Some("Leave at reception")
            )
          )
          .ok
        afterCart <- facade.getCart(guest).ok
      yield {
        assert(doubled.linesNetTotal == (added.linesNetTotal * BigDecimal(2)).rounded)
        assert(withFree.appliedPromo.exists(_.freeDelivery))
        // Guest options: InvoiceOnAccount unavailable, standard courier fee waived by FREESHIP
        assert(!opts.paymentOptions.find(_.method == PaymentMethod.InvoiceOnAccount).get.available)
        assert(
          opts.deliveryOptions
            .find(_.id == SampleDeliveryCatalog.courierStandardId)
            .exists(d => d.feeNet == Money.zero && d.freeShippingApplied)
        )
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
        facade <- Env.get[StorefrontFacade]
        auth   <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        token    = auth.session.token
        customer = auth.customer.get
        custSnap = StorefrontTranslators.toOrderCustomerSnapshot(customer)

        // Add item to persistent shopping cart
        _ <- facade.addConfiguredProductToCart(token, flyersCmd(500), Currency.CZK).ok

        // Quick single-item checkout with single-use promo code ONEUSE (does NOT clear cart-corp-1!)
        catalog <- facade.getCatalog
        bcCat     = catalog.categories(SampleCatalog.businessCardsId)
        quickItem = QuickOrderItem(
          StorefrontTranslators.presetToConfigureCmd(
            ConfigurationId.unsafe("cfg-quick-1"),
            bcCat.id,
            bcCat.presets.find(_.id == PresetId.unsafe("preset-bc-basic")).get
          ),
          Currency.CZK
        )
        serverQ <- facade
          .configureAndQuote(quickItem.cmd, Currency.CZK, ManufacturingSpeed.Standard, Some(token), None)
          .ok
        opts     <- facade.getCheckoutOptions(token, CheckoutSource.QuickSingleLine(quickItem), Currency.CZK).ok
        confirm1 <- facade
          .submitCheckout(
            token,
            SubmitCheckoutCmd(
              source = CheckoutSource.QuickSingleLine(quickItem),
              customer = custSnap,
              billingAddress = customer.billingAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.InvoiceOnAccount,
              promoCode = Some("ONEUSE")
            )
          )
          .ok
        // Cart is STILL intact after quick checkout!
        cartStillFull <- facade.getCart(token).ok
        // Reusing ONEUSE on cart checkout now fails because redemption incremented currentUses to maxUses (1)!
        reusedPromo <- facade
          .submitCheckout(
            token,
            SubmitCheckoutCmd(
              source = CheckoutSource.FromCart,
              customer = custSnap,
              billingAddress = customer.billingAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.InvoiceOnAccount,
              promoCode = Some("ONEUSE")
            )
          )
          .either
        // Checkout cart without ONEUSE succeeds
        confirm2 <- facade
          .submitCheckout(
            token,
            SubmitCheckoutCmd(
              source = CheckoutSource.FromCart,
              customer = custSnap,
              billingAddress = customer.billingAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.InvoiceOnAccount
            )
          )
          .ok
        history <- facade.listMyOrders(token).ok
      yield {
        assert(opts.prefill.invoiceApproved)
        assert(opts.prefill.invoiceDueDays == Some(14))
        assert(confirm1.order.status == OrderStatus.Confirmed)
        // Quick-order line is priced server-side from the configuration, not taken from the client
        assert(
          confirm1.order.lines.head.price.copy(quoteId = serverQ.pricing.effectiveQuote.quoteId) ==
            StorefrontTranslators.toLinePriceSnapshot(serverQ.pricing.effectiveQuote)
        )
        assert(confirm1.order.totals.promoDiscountNet.isPositive)
        assert(
          confirm1.paymentInstructions == PaymentInstructions.InvoiceScheduled(
            14,
            NonEmptyString.unsafe(confirm1.order.orderNumber.value)
          )
        )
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
        sf   <- Env.get[StorefrontFacade]
        bo   <- Env.get[BackofficeFacade]
        auth <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        tok      = auth.session.token
        customer = auth.customer.get
        empAuth <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).ok
        empTok = empAuth.session.token

        // 1. Upload draft artwork during product configuration (owned by the signed-in customer): begin, stream, claim
        original <- UploadFixtures.stage(sf, tok, fileName = "flyers-draft-press.pdf").ok
        preview  <- UploadFixtures.stage(sf, tok, UploadFixtures.svgPreview, UploadPurpose.Preview, "preview.svg").ok
        draftArt <- sf
          .uploadDraftArtwork(
            sessionToken = tok,
            componentKey = ComponentKey.Main,
            expectedTrimSize = Dimension2D.A5,
            expectedPageCount = Some(2),
            payload = ArtworkUploadPayload(
              file = FileUpload(original, Some(preview)),
              resolutionDpi = 300,
              bleedMm = 3,
              colorSpace = ColorSpace.CMYK,
              pageCount = Some(2)
            )
          )
          .ok

        // 2. Add two items to cart: line 0 with draft artwork, line 1 without artwork yet
        _ <- sf
          .addConfiguredProductToCart(
            sessionToken = tok,
            cmd = flyersCmd(500),
            currency = Currency.CZK,
            speed = ManufacturingSpeed.Standard,
            copies = Quantity.unsafe(1),
            artworkIds = Map(ComponentKey.Main -> draftArt.id)
          )
          .ok
        _ <- sf
          .addConfiguredProductToCart(
            sessionToken = tok,
            cmd = flyersCmd(1000),
            currency = Currency.CZK,
            speed = ManufacturingSpeed.Standard,
            copies = Quantity.unsafe(1),
            artworkIds = Map.empty
          )
          .ok

        // 3. Submit checkout -> draft artwork owner reassigned to OrderLineRef(order.id, 0)
        custSnap = OrderCustomerSnapshot(
          customerId = Some(customer.id),
          segment = customer.segment,
          fullName = NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
          email = customer.contact.email,
          phone = customer.contact.phone,
          companyName = customer.company.map(_.legalName)
        )
        confirm <- sf
          .submitCheckout(
            tok,
            SubmitCheckoutCmd(
              source = CheckoutSource.FromCart,
              customer = custSnap,
              billingAddress = customer.billingAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.InvoiceOnAccount
            )
          )
          .ok
        orderId = confirm.order.id
        arts1 <- sf.listOrderArtworks(tok, OrderAccess.Mine(orderId)).ok

        // 4. Before acceptance (order is Confirmed), customer uploads missing artwork to line 1 -> succeeds
        line1Up  <- UploadFixtures.pdfPayload(sf, tok, "line2-artwork.pdf", pageCount = Some(1)).ok
        line1Art <- sf
          .uploadOrderLineArtwork(
            sessionToken = tok,
            access = OrderAccess.Mine(orderId),
            lineIndex = 1,
            componentKey = ComponentKey.Main,
            payload = line1Up
          )
          .ok

        // 5. Staff accepts the order -> subsequent customer new-upload is blocked with OrderAlreadyAcceptedForArtwork
        _       <- bo.acceptOrder(empTok, orderId, Some(NonEmptyString.unsafe("Accepted for prepress"))).ok
        lateUp  <- UploadFixtures.pdfPayload(sf, tok, "late-upload.pdf").ok
        blocked <- sf.uploadOrderLineArtwork(tok, OrderAccess.Mine(orderId), 1, ComponentKey.Main, lateUp).either

        // 6. Staff requests changes on line1Art -> customer reuploadOrderArtwork succeeds even after acceptance!
        _        <- bo.requestArtworkChanges(empTok, line1Art.id, NonEmptyString.unsafe("Please outline fonts")).ok
        fixedUp  <- UploadFixtures.pdfPayload(sf, tok, "line2-artwork-v2.pdf", pageCount = Some(1)).ok
        fixedArt <- sf.reuploadOrderArtwork(tok, OrderAccess.Mine(orderId), line1Art.id, fixedUp).ok
      yield {
        assert(draftArt.owner == ArtworkOwner.Draft(Shopper.Customer(customer.id)))
        assert(draftArt.latestRevision.file.fileName.value == "flyers-draft-press.pdf")
        assert(draftArt.latestRevision.file.original.format == FileFormat.Pdf)
        assert(draftArt.latestRevision.file.preview.map(_.format).contains(FileFormat.Svg))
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

    "a guest order opens by its e-mailed link from any session: view, pay, upload and revise artwork, nothing else" in {
      import mpbuilder.artwork.*
      import mpbuilder.backoffice.*

      def placeGuestOrder(sf: StorefrontFacade, tok: SessionToken, email: String) =
        sf.submitCheckout(
          tok,
          SubmitCheckoutCmd(
            source = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(500), Currency.CZK)),
            customer = guestCustomer.copy(email = EmailAddress.unsafe(email)),
            billingAddress = pragueAddress,
            deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
            paymentMethod = PaymentMethod.BankTransferQR
          )
        )

      for
        sf     <- Env.get[StorefrontFacade]
        bo     <- Env.get[BackofficeFacade]
        empTok <- bo
          .loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword)
          .map(_.session.token)
          .ok
        checkoutTok <- guestToken
        confirm     <- placeGuestOrder(sf, checkoutTok, "anna@example.com").ok
        other       <- placeGuestOrder(sf, checkoutTok, "someone.else@example.com").ok
        key  = confirm.order.accessKey.get
        link = OrderAccess.Link(key)
        // The e-mail is opened later, in a new browser: a fresh guest session holding only the link.
        tok     <- guestToken
        opened  <- sf.getOrder(tok, link).ok
        instr   <- sf.getOrderPaymentInstructions(tok, link).ok
        payload <- UploadFixtures.pdfPayload(sf, tok, "guest-flyer.pdf").ok
        art     <- sf.uploadOrderLineArtwork(tok, link, 0, ComponentKey.Main, payload).ok
        noted   <- sf.updateOrderLineProductionNote(tok, link, opened.lines.head.lineId, Some("Matte look please")).ok
        arts    <- sf.listOrderArtworks(tok, link).ok
        // Neither a wrong key, nor the id route without an account, nor this link on another order's artwork.
        unknown  <- sf.getOrder(tok, OrderAccess.Link(OrderAccessKey.unsafe("not-the-right-order-key"))).either
        byId     <- sf.getOrder(tok, OrderAccess.Mine(confirm.order.id)).either
        otherUp  <- UploadFixtures.pdfPayload(sf, tok, "other.pdf").ok
        otherArt <- sf
          .uploadOrderLineArtwork(
            tok,
            OrderAccess.Link(other.order.accessKey.get),
            0,
            ComponentKey.Main,
            otherUp
          )
          .ok
        crossUp <- UploadFixtures.pdfPayload(sf, tok, "cross.pdf").ok
        cross   <- sf.reuploadOrderArtwork(tok, link, otherArt.id, crossUp).either
        // Prepress asks for a new file after acceptance: the guest revises it through the link.
        _       <- bo.acceptOrder(empTok, confirm.order.id, None).ok
        lateUp  <- UploadFixtures.pdfPayload(sf, tok, "late.pdf").ok
        late    <- sf.uploadOrderLineArtwork(tok, link, 0, ComponentKey.Main, lateUp).either
        _       <- bo.requestArtworkChanges(empTok, art.id, NonEmptyString.unsafe("Please add 3 mm bleed")).ok
        fixedUp <- UploadFixtures.pdfPayload(sf, tok, "guest-flyer-v2.pdf").ok
        fixed   <- sf.reuploadOrderArtwork(tok, link, art.id, fixedUp).ok
        // A customer signing in with the same e-mail address does not get the guest order into their history.
        signedIn <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        history  <- sf.listMyOrders(signedIn.session.token).ok
        viaLink  <- sf.getOrder(signedIn.session.token, link).ok
      yield {
        assert(opened.id == confirm.order.id && opened.accessKey.contains(key))
        assert(other.order.accessKey.exists(_ != key))
        assert(instr match
          case PaymentInstructions.BankTransferQR(_, _, _, _, amount, _, _) => amount == opened.totals.grandTotalGross
          case _                                                            => false)
        assert(art.owner == ArtworkOwner.OrderLineRef(opened.id, 0))
        assert(noted.lines.head.productionNote.contains("Matte look please"))
        assert(noted.statusHistory.last.actor == OrderActor.Customer(None, guestCustomer.fullName))
        assert(arts.map(_.id) == List(art.id))
        assert(unknown == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
        assert(byId == Left(StorefrontError.NotACustomerSession))
        assert(cross == Left(StorefrontError.OrderNotOwned(opened.id)))
        assert(late == Left(StorefrontError.OrderAlreadyAcceptedForArtwork(opened.id, OrderStatus.Accepted)))
        assert(fixed.revisionCount == 2 && fixed.latestRevision.file.fileName.value == "guest-flyer-v2.pdf")
        assert(!history.exists(_.id == opened.id))
        assert(viaLink.id == opened.id)
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "a signed-in customer can link a guest order to their existing account via its private link" in {
      for
        sf          <- Env.get[StorefrontFacade]
        checkoutTok <- guestToken
        confirm     <- sf
          .submitCheckout(
            checkoutTok,
            SubmitCheckoutCmd(
              source = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(500), Currency.CZK)),
              customer = guestCustomer.copy(email = EmailAddress.unsafe("guest.claim@example.com")),
              billingAddress = pragueAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.BankTransferQR
            )
          )
          .ok
        key = confirm.order.accessKey.get
        // A guest session cannot link an order without signing in first.
        asGuest  <- sf.linkGuestOrderToAccount(checkoutTok, key).either
        signedIn <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        custTok = signedIn.session.token
        custId  = signedIn.customer.get.id
        // An unknown key fails cleanly.
        unknown <- sf.linkGuestOrderToAccount(custTok, OrderAccessKey.unsafe("not-a-real-order-key")).either
        // Linking attaches the order to the signed-in account and revokes the bearer link.
        linked     <- sf.linkGuestOrderToAccount(custTok, key).ok
        myOrders   <- sf.listMyOrders(custTok).ok
        asMine     <- sf.getOrder(custTok, OrderAccess.Mine(confirm.order.id)).ok
        afterLink  <- sf.getOrder(custTok, OrderAccess.Link(key)).either
        claimAgain <- sf.linkGuestOrderToAccount(custTok, key).either
      yield
        assert(asGuest == Left(StorefrontError.NotACustomerSession))
        assert(unknown == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
        assert(linked.id == confirm.order.id)
        assert(linked.customer.customerId.contains(custId))
        assert(linked.accessKey.isEmpty)
        assert(myOrders.exists(_.id == confirm.order.id))
        assert(asMine.id == confirm.order.id)
        assert(afterLink == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
        assert(claimAgain == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "line production instructions flow from cart to order, stay customer-editable until acceptance, then lock" in {
      import mpbuilder.backoffice.*

      for
        sf   <- Env.get[StorefrontFacade]
        bo   <- Env.get[BackofficeFacade]
        auth <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        tok      = auth.session.token
        customer = auth.customer.get
        empAuth <- bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).ok
        empTok = empAuth.session.token
        added <- sf
          .addConfiguredProductToCart(
            sessionToken = tok,
            cmd = flyersCmd(500),
            currency = Currency.CZK,
            productionNote = Some("  Logo side is the front  ")
          )
          .ok
        lineId = added.lines.head.lineId
        blanked <- sf
          .updateCartLineConfiguration(
            tok,
            lineId,
            flyersCmd(500),
            Currency.CZK,
            productionNote = Some("   ")
          )
          .ok
        edited <- sf
          .updateCartLineConfiguration(
            tok,
            lineId,
            flyersCmd(500),
            Currency.CZK,
            productionNote = Some("Match Pantone 286 C")
          )
          .ok

        custSnap = OrderCustomerSnapshot(
          customerId = Some(customer.id),
          segment = customer.segment,
          fullName = NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
          email = customer.contact.email
        )
        confirm <- sf
          .submitCheckout(
            tok,
            SubmitCheckoutCmd(
              source = CheckoutSource.FromCart,
              customer = custSnap,
              billingAddress = customer.billingAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.InvoiceOnAccount
            )
          )
          .ok
        orderId   = confirm.order.id
        orderLine = confirm.order.lines.head.lineId
        updated <- sf
          .updateOrderLineProductionNote(
            tok,
            OrderAccess.Mine(orderId),
            orderLine,
            Some("Match Pantone 286 C, cut tight to trim")
          )
          .ok
        staffSees <- bo.getOrder(empTok, orderId).ok
        _         <- bo.acceptOrder(empTok, orderId, None).ok
        locked <- sf.updateOrderLineProductionNote(tok, OrderAccess.Mine(orderId), orderLine, Some("Too late")).either
      yield {
        assert(added.lines.head.productionNote.contains("Logo side is the front"))
        assert(blanked.lines.head.productionNote.isEmpty)
        assert(edited.lines.head.productionNote.contains("Match Pantone 286 C"))
        assert(confirm.order.lines.head.productionNote.contains("Match Pantone 286 C"))
        assert(updated.lines.head.productionNote.contains("Match Pantone 286 C, cut tight to trim"))
        assert(updated.statusHistory.exists(_.note.exists(_.startsWith("Production instructions updated"))))
        assert(staffSees.lines.head.productionNote == updated.lines.head.productionNote)
        assert(
          locked == Left(StorefrontError.OrderFailure(OrderError.ProductionNoteLocked(orderId, OrderStatus.Accepted)))
        )
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "the full product configuration (orientation, bleed, binding, delivery format, finish sides) is frozen on cart and order lines" in {
      val preset = SampleCatalog.booklets.presets.find(_.id == PresetId.unsafe("preset-booklet-a4-saddle")).get
      val cmd    = StorefrontTranslators.presetToConfigureCmd(
        ConfigurationId.unsafe("cfg-booklet-full-spec"),
        SampleCatalog.bookletsId,
        preset,
        Some(preset.defaultSpecs.copy(orientation = Some(Orientation.Landscape), bleed = Some(NonNegativeMm.unsafe(2))))
      )
      for
        sf        <- Env.get[StorefrontFacade]
        guest     <- guestToken
        other     <- guestToken
        added     <- sf.addConfiguredProductToCart(guest, cmd = cmd, currency = Currency.CZK).ok
        defaulted <- sf.addConfiguredProductToCart(other, cmd = flyersCmd(), currency = Currency.CZK).ok
        confirm   <- sf
          .submitCheckout(
            guest,
            SubmitCheckoutCmd(
              source = CheckoutSource.FromCart,
              customer = OrderCustomerSnapshot(
                customerId = None,
                segment = CustomerSegment.Individual,
                fullName = NonEmptyString.unsafe("Eva Spec"),
                email = EmailAddress.unsafe("eva.spec@email.cz")
              ),
              billingAddress = Address(
                NonEmptyString.unsafe("Korunní 1"),
                NonEmptyString.unsafe("Praha"),
                NonEmptyString.unsafe("12000"),
                NonEmptyString.unsafe("CZ")
              ),
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.BankTransferQR
            )
          )
          .ok
      yield {
        val cartProduct = added.lines.head.product
        val specs       = cartProduct.specs
        assert(specs.dimensions == ProductSpecSnapshot.Dimensions.Flat2D(Dimension2D.A4))
        assert(specs.orientation.contains(ProductSpecSnapshot.Orientation.Landscape))
        assert(specs.bleed == NonNegativeMm.unsafe(2))
        assert(
          specs.binding.contains(
            ProductSpecSnapshot.Binding(ProductSpecSnapshot.BindingMethod.SaddleStitch, 16, selfCover = false)
          )
        )
        assert(specs.deliveryFormat == ProductSpecSnapshot.DeliveryFormat.CutSingles)
        val coverFinish = cartProduct.component(ComponentKey.Cover).finishes
        assert(
          coverFinish.map(f => (f.finishId, f.finishType, f.side)) ==
            List((SampleCatalog.matteLaminationId, "Lamination", Some(FinishSnapshot.Side.Front)))
        )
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
        rateCzkEur  <- facade.getExchangeRate(Currency.CZK, Currency.EUR).ok
        rateEurCzk  <- facade.getExchangeRate(Currency.EUR, Currency.CZK).ok
        unsupported <- facade.getExchangeRate(Currency.CZK, Currency.GBP).either
        czkQuote    <- facade.configureAndQuote(flyersCmd(500), Currency.CZK).ok
        eurQuote    <- facade.configureAndQuote(flyersCmd(500), Currency.EUR).ok
        // Custom adapter test (e.g. future external rate provider returning 1 EUR = 20 CZK)
        customSvc = CurrencyConversionService.make(ExchangeRateProvider.hardcoded(BigDecimal("20.00")))
        customEur <- customSvc.convertQuoteResult(czkQuote, Currency.EUR).ok
      yield {
        assert(rateCzkEur.rate == BigDecimal("0.04"))
        assert(rateEurCzk.rate == BigDecimal("25.00"))
        assert(unsupported == Left(StorefrontError.UnsupportedCurrencyConversion(Currency.CZK, Currency.GBP)))
        assert(czkQuote.pricing.effectiveQuote.currency == Currency.CZK)
        assert(eurQuote.pricing.effectiveQuote.currency == Currency.EUR)
        assert(
          eurQuote.pricing.effectiveQuote.netTotal == (czkQuote.pricing.effectiveQuote.netTotal * rateCzkEur.rate).rounded
        )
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
        assert(
          customEur.pricing.effectiveQuote.netTotal == (czkQuote.pricing.effectiveQuote.netTotal * BigDecimal(
            "0.05"
          )).rounded
        )
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "Quantity & Speed Price Matrix computes volume breaks, savings badges, speed tiers, B2B discounts and EUR conversion" in {
      for
        facade <- Env.get[StorefrontFacade]
        tiers = PriceMatrixTiers.forAnchor(250)
        czkMatrix <- facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.CZK).ok
        eurMatrix <- facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.EUR).ok
        ref500    <- facade.configureAndQuote(flyersCmd(500), Currency.CZK, ManufacturingSpeed.Standard).ok
        auth      <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
        b2bMatrix <- facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.CZK, Some(auth.session.token)).ok
      yield {
        assert(tiers.map(_.value) == List(100, 250, 500, 1000, 2500))
        assert(PriceMatrixTiers.forAnchor(1).map(_.value) == List(1, 2, 5, 10, 25))
        assert(czkMatrix.currency == Currency.CZK)
        assert(
          czkMatrix.speeds == List(ManufacturingSpeed.Economy, ManufacturingSpeed.Standard, ManufacturingSpeed.Express)
        )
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
        val eurStd500 =
          eurMatrix.rows.find(_.quantity.value == 500).get.cells.find(_.speed == ManufacturingSpeed.Standard).get
        assert(eurStd500.netTotal.value < std500.netTotal.value)

        // B2B signed-in customer receives lower prices in the matrix
        val b2bStd500 =
          b2bMatrix.rows.find(_.quantity.value == 500).get.cells.find(_.speed == ManufacturingSpeed.Standard).get
        assert(b2bStd500.netTotal.value < std500.netTotal.value)
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "draft artwork belongs to the session's shopper: other sessions cannot delete, attach or check it out" in {
      import mpbuilder.artwork.*

      def upload(tok: SessionToken): EitherT[IO, StorefrontError, ArtworkSubmissionView] =
        Env
          .get[StorefrontFacade]
          .liftE
          .flatMap(sf =>
            UploadFixtures
              .pdfPayload(sf, tok)
              .flatMap(sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), _))
          )
      def withArt(id: ArtworkId) = Map(ComponentKey.Main -> id)

      for
        sf         <- Env.get[StorefrontFacade]
        owner      <- sf.startSession
        thief      <- guestToken
        art        <- upload(owner.token).ok
        second     <- upload(owner.token).ok
        noSession  <- upload(SessionToken.unsafe("forged-token")).either
        foreignDel <- sf.deleteDraftArtwork(thief, art.id).either
        foreignAdd <- sf
          .addConfiguredProductToCart(thief, flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id))
          .either
        unknownId <- sf
          .addConfiguredProductToCart(
            owner.token,
            flyersCmd(500),
            Currency.CZK,
            artworkIds = withArt(ArtworkId.unsafe("art-999999"))
          )
          .either
        quickItem = QuickOrderItem(flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id))
        foreignBuy <- sf
          .submitCheckout(
            thief,
            SubmitCheckoutCmd(
              source = CheckoutSource.QuickSingleLine(quickItem),
              customer = guestCustomer,
              billingAddress = pragueAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.BankTransferQR
            )
          )
          .either
        stillDraft <- Env.get[ArtworkService].flatMap(_.getById(art.id).ok)
        ownAdd     <- sf
          .addConfiguredProductToCart(owner.token, flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id))
          .ok
        ownDel <- sf.deleteDraftArtwork(owner.token, second.id).either
      yield {
        val ownerShopper = owner.session.subject match
          case SessionSubject.Guest(id) => Shopper.Guest(id)
          case other                    => fail(s"expected a guest session, got $other")
        assert(noSession == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(foreignDel == Left(StorefrontError.DraftArtworkNotOwned(art.id)))
        assert(foreignAdd == Left(StorefrontError.DraftArtworkNotOwned(art.id)))
        assert(unknownId == Left(StorefrontError.DraftArtworkNotOwned(ArtworkId.unsafe("art-999999"))))
        assert(foreignBuy == Left(StorefrontError.DraftArtworkNotOwned(art.id)))
        assert(stillDraft.owner == ArtworkOwner.Draft(ownerShopper))
        assert(ownAdd.lines.exists(_.artworkIds.get(ComponentKey.Main).contains(art.id)))
        assert(ownDel == Right(()))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "staged uploads: bytes stream into storage verified, are claimed once by their owner only, and bad files are refused" in {
      import mpbuilder.artwork.*

      def failure[A](r: Either[StorefrontError, A]): Option[ArtworkError] = r.left.toOption.collect {
        case StorefrontError.ArtworkFailure(e) => e
      }
      def claim(sf: StorefrontFacade, tok: SessionToken, file: FileUpload) =
        sf.uploadDraftArtwork(
          tok,
          ComponentKey.Main,
          Dimension2D.A5,
          Some(2),
          ArtworkUploadPayload(file, pageCount = Some(2))
        )
      val policy = ArtworkStoragePolicy.default
      val name   = NonEmptyString.unsafe("flyer.pdf")

      for
        sf     <- Env.get[StorefrontFacade]
        blobs  <- Env.get[BlobStorage]
        owner  <- sf.startSession
        thief  <- guestToken
        b2b    <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        ticket <- sf
          .beginUpload(owner.token, UploadPurpose.Original, name, UploadFixtures.sizeOf(UploadFixtures.pdf))
          .ok
        // someone else's upload looks missing, both when sending its bytes and when claiming it
        foreignPut <- sf
          .receiveUpload(thief, ticket.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.pdf))
          .either
        unsent   <- claim(sf, owner.token, FileUpload(ticket.id)).either
        received <- UploadFixtures
          .sendParts(ticket, UploadFixtures.pdf)(sf.receiveUpload(owner.token, ticket.id, _, _))
          .ok
        resent <- sf
          .receiveUpload(owner.token, ticket.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.pdf))
          .either
        foreignUse <- claim(sf, thief, FileUpload(ticket.id)).either
        art        <- claim(sf, owner.token, FileUpload(ticket.id)).ok
        twice      <- claim(sf, owner.token, FileUpload(ticket.id)).either
        stored     <- blobs.open(art.latestRevision.file.original.key).ok.flatMap {
          case Some(c) => BlobStorage.collect(c.body).ok.map(Some(_))
          case None    => IO.pure(None)
        }
        // refused bytes: wrong format, fewer bytes than announced; refused announcements: over the tier / preview limit
        htmlUp <- sf
          .beginUpload(owner.token, UploadPurpose.Original, name, UploadFixtures.sizeOf(UploadFixtures.html))
          .ok
        htmlPut <- sf
          .receiveUpload(owner.token, htmlUp.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.html))
          .either
        shortUp <- sf
          .beginUpload(
            owner.token,
            UploadPurpose.Original,
            name,
            ByteSize.fromBytes(UploadFixtures.pdf.length + 10L)
          )
          .ok
        shortPut <- sf
          .receiveUpload(owner.token, shortUp.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.pdf))
          .either
        retried <- sf
          .receiveUpload(owner.token, htmlUp.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.html))
          .either
        overGuest <- sf
          .beginUpload(owner.token, UploadPurpose.Original, name, policy.standard.maxFileBytes + 1.bytes)
          .either
        overB2b <- sf
          .beginUpload(
            b2b.session.token,
            UploadPurpose.Original,
            name,
            policy.standard.maxFileBytes + 1.bytes
          )
          .ok
        bigPreview <- sf.beginUpload(owner.token, UploadPurpose.Preview, name, policy.maxPreviewBytes + 1.bytes).either
        // an original announced as a preview cannot be claimed as the original
        asPreview <- UploadFixtures.stage(sf, owner.token, UploadFixtures.svgPreview, UploadPurpose.Preview, "p.svg").ok
        mismatch  <- claim(sf, owner.token, FileUpload(asPreview)).either
      yield {
        assert(
          ticket.target == UploadTarget.ThroughApi(policy.uploadPartSize) && ticket.size == UploadFixtures.sizeOf(
            UploadFixtures.pdf
          )
        )
        assert(failure(foreignPut).contains(ArtworkError.UploadNotFound(ticket.id)))
        assert(failure(unsent).contains(ArtworkError.UploadNotReceived(ticket.id)))
        assert(received.content.format == FileFormat.Pdf)
        assert(received.content.sha256 == Sha256.digest(UploadFixtures.pdf))
        // the (only, so last) part sent again after completion: the same answer, as if its response had been lost
        assert(resent == Right(UploadProgress.Complete(received)))
        assert(failure(foreignUse).contains(ArtworkError.UploadNotFound(ticket.id)))
        assert(art.latestRevision.file.fileName == name)
        assert(
          art.latestRevision.file.original == StoredFile(
            art.latestRevision.file.original.key,
            FileFormat.Pdf,
            received.content.size,
            received.content.sha256
          )
        )
        assert(failure(twice).contains(ArtworkError.UploadNotFound(ticket.id)))
        assert(stored.exists(_.sameElements(UploadFixtures.pdf)))
        assert(failure(htmlPut).exists {
          case ArtworkError.FileRejected(ContentRejection.UnsupportedFormat(None, _)) => true
          case _                                                                      => false
        })
        assert(failure(retried).exists(_.isInstanceOf[ArtworkError.FileRejected])) // a refused upload may be retried
        assert(failure(shortPut).exists {
          case ArtworkError.FileRejected(ContentRejection.SizeMismatch(_, got)) =>
            got == UploadFixtures.sizeOf(UploadFixtures.pdf)
          case _ => false
        })
        assert(
          failure(overGuest).contains(
            ArtworkError.FileTooLarge(policy.standard.maxFileBytes + 1.bytes, policy.standard.maxFileBytes)
          )
        )
        assert(b2b.customer.exists(_.isActiveB2b) && overB2b.size == policy.standard.maxFileBytes + 1.bytes)
        assert(
          failure(bigPreview).contains(
            ArtworkError.FileTooLarge(policy.maxPreviewBytes + 1.bytes, policy.maxPreviewBytes)
          )
        )
        assert(failure(mismatch).contains(ArtworkError.UploadPurposeMismatch(asPreview, UploadPurpose.Original)))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "a cart line re-opens as its exact configuration and is edited in place; replaced artwork is deleted" in {
      import mpbuilder.artwork.*

      for
        sf      <- Env.get[StorefrontFacade]
        arts    <- Env.get[ArtworkService]
        catalog <- Env.get[CatalogService]
        session <- sf.startSession
        tok = session.token
        payload <- UploadFixtures.pdfPayload(sf, tok).ok
        first   <- sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload).ok
        other   <- sf.addConfiguredProductToCart(tok, flyersCmd(250), Currency.CZK).ok
        added   <- sf
          .addConfiguredProductToCart(
            tok,
            flyersCmd(500),
            Currency.CZK,
            ManufacturingSpeed.Express,
            Quantity.unsafe(2),
            Map(ComponentKey.Main -> first.id),
            Some("logo side first")
          )
          .ok
        line = added.lines.last
        config   <- sf.getCartLineConfiguration(tok, line.lineId).ok
        reopened <- catalog.configure(config.cmd).ok
        // the configurator re-opening the line lets go of its artwork without deleting it
        _        <- sf.deleteDraftArtwork(tok, first.id).ok
        kept     <- arts.getById(first.id).either
        payload2 <- UploadFixtures.pdfPayload(sf, tok).ok
        second   <- sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload2).ok
        edited   <- sf
          .updateCartLineConfiguration(
            tok,
            line.lineId,
            flyersCmd(1000),
            Currency.CZK,
            ManufacturingSpeed.Standard,
            Map(ComponentKey.Main -> second.id),
            Some("new note")
          )
          .ok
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
        assert(
          missing == Left(StorefrontError.OrderFailure(OrderError.CartLineNotFound(OrderLineId.unsafe("line-missing"))))
        )
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "a line copied as an alternative gets its own copy of the artwork, so both lines can be checked out" in {
      import mpbuilder.artwork.*

      for
        sf      <- Env.get[StorefrontFacade]
        arts    <- Env.get[ArtworkService]
        session <- sf.startSession
        tok = session.token
        payload  <- UploadFixtures.pdfPayload(sf, tok).ok
        art      <- sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload).ok
        original <- sf
          .addConfiguredProductToCart(
            tok,
            flyersCmd(500),
            Currency.CZK,
            artworkIds = Map(ComponentKey.Main -> art.id)
          )
          .ok
        config <- sf.getCartLineConfiguration(tok, original.lines.head.lineId).ok
        copied <- sf
          .addConfiguredProductToCart(
            tok,
            config.cmd.copy(specs = config.cmd.specs.copy(quantity = Quantity.unsafe(1000))),
            Currency.CZK,
            artworkIds = config.artworks.view.mapValues(_.id).toMap
          )
          .ok
        copyArt = copied.lines.last.artworkIds(ComponentKey.Main)
        copyView <- arts.getById(copyArt).ok
        placed   <- sf
          .submitCheckout(
            tok,
            SubmitCheckoutCmd(
              source = CheckoutSource.FromCart,
              customer = guestCustomer,
              billingAddress = pragueAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.BankTransferQR
            )
          )
          .ok
        claimedA <- arts.getById(art.id).ok
        claimedB <- arts.getById(copyArt).ok
      yield {
        assert(copied.lines.size == 2)
        assert(copyArt != art.id)
        assert(copyView.componentKey == ComponentKey.Main && copyView.owner == art.owner)
        assert(copied.lines.head.artworkIds(ComponentKey.Main) == art.id)
        assert(claimedA.owner == ArtworkOwner.OrderLineRef(placed.order.id, 0))
        assert(claimedB.owner == ArtworkOwner.OrderLineRef(placed.order.id, 1))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "signing in carries the guest's cart, drafts and unclaimed uploads over to the customer; a failed sign-in keeps the guest session; sign-out starts a new guest" in {
      import mpbuilder.artwork.*

      for
        sf        <- Env.get[StorefrontFacade]
        guest     <- sf.startSession
        payload   <- UploadFixtures.pdfPayload(sf, guest.token).ok
        art       <- sf.uploadDraftArtwork(guest.token, ComponentKey.Main, Dimension2D.A5, Some(2), payload).ok
        guestCart <- sf.addConfiguredProductToCart(guest.token, flyersCmd(250), Currency.CZK).ok
        pending   <- UploadFixtures.stage(sf, guest.token).ok
        badLogin  <- sf
          .loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("wrong"))
          .either
        stillMine <- sf.currentSession(guest.token).ok
        signedIn  <- sf
          .loginWithPassword(
            guest.token,
            EmailAddress.unsafe("jan@printshoppro.cz"),
            SampleIdentity.demoCustomerPassword
          )
          .ok
        auth = signedIn.session
        moved   <- Env.get[ArtworkService].flatMap(_.getById(art.id).ok)
        claimed <- sf
          .uploadDraftArtwork(
            auth.token,
            ComponentKey.Main,
            Dimension2D.A5,
            Some(2),
            ArtworkUploadPayload(FileUpload(pending), pageCount = Some(2))
          )
          .ok
        added <- sf
          .addConfiguredProductToCart(
            auth.token,
            flyersCmd(500),
            Currency.CZK,
            artworkIds = Map(ComponentKey.Main -> art.id)
          )
          .ok
        oldToken  <- sf.uploadDraftArtwork(guest.token, ComponentKey.Main, Dimension2D.A5, Some(2), payload).either
        signedOut <- sf.logout(auth.token)
        afterOut  <- sf.currentSession(auth.token).either
        newGuest  <- sf.getCart(signedOut.token).ok
      yield {
        val customerId = auth.customer.map(_.id).get
        assert(badLogin.isLeft)
        assert(stillMine.session.token == guest.token)
        assert(auth.token != guest.token && auth.isSignedIn)
        assert(moved.owner == ArtworkOwner.Draft(Shopper.Customer(customerId)))
        assert(claimed.owner == ArtworkOwner.Draft(Shopper.Customer(customerId)))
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

    "order-line revisions are capped per customer tier and a capped upload is left staged, unclaimed" in {
      import mpbuilder.artwork.*
      for
        sf   <- Env.get[StorefrontFacade]
        auth <- signIn(EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        tok   = auth.session.token
        isB2b = auth.customer.exists(_.isActiveB2b)
        limit = ArtworkStoragePolicy.default.b2b.maxRevisionsPerArtwork
        confirm <- sf
          .submitCheckout(
            tok,
            SubmitCheckoutCmd(
              source = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(500), Currency.CZK)),
              customer = guestCustomer.copy(customerId = auth.customer.map(_.id)),
              billingAddress = pragueAddress,
              deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
              paymentMethod = PaymentMethod.BankTransferQR
            )
          )
          .ok
        orderId  = confirm.order.id
        revision = UploadFixtures.pdfPayload(sf, tok, "rev.pdf")
        first <- revision.flatMap(sf.uploadOrderLineArtwork(tok, OrderAccess.Mine(orderId), 0, ComponentKey.Main, _)).ok
        _     <- ((2 to limit).toList).traverse_(_ =>
          revision.flatMap(sf.reuploadOrderArtwork(tok, OrderAccess.Mine(orderId), first.id, _)).void.ok
        )
        refused <- revision.ok
        capped  <- sf.reuploadOrderArtwork(tok, OrderAccess.Mine(orderId), first.id, refused).either
        latest  <- Env.get[ArtworkService].flatMap(_.getById(first.id).ok)
        // the refused upload was not consumed: it can still be claimed elsewhere
        reused <- sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), refused).ok
      yield {
        assert(isB2b)
        assert(capped == Left(StorefrontError.ArtworkFailure(ArtworkError.TooManyRevisions(first.id, limit))))
        assert(latest.revisionCount == limit)
        assert(reused.latestRevision.file.fileName.value == "rev.pdf")
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)

    "company registry lookup needs a session, resolves IČO / DIČ, and checkout normalises & validates Czech company ids" in {
      for
        sf        <- Env.get[StorefrontFacade]
        guest     <- guestToken
        byIco     <- sf.lookupCompany(guest, "289 911 25").ok
        byDic     <- sf.lookupCompany(guest, "cz28991125").ok
        missing   <- sf.lookupCompany(guest, "87654334").either
        badDigit  <- sf.lookupCompany(guest, "28991126").either
        noSession <- sf.lookupCompany(SessionToken.unsafe("nope"), "28991125").either
        company = guestCustomer.copy(
          segment = CustomerSegment.Business,
          companyName = Some(NonEmptyString.unsafe("Atelier Nova s.r.o.")),
          companyRegNo = Some(NonEmptyString.unsafe("289 911 26"))
        )
        quick = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(250), Currency.CZK))
        cmd   = SubmitCheckoutCmd(
          source = quick,
          customer = company,
          billingAddress = pragueAddress,
          deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
          paymentMethod = PaymentMethod.BankTransferQR
        )
        rejected <- sf.submitCheckout(guest, cmd).either
        placed   <- sf
          .submitCheckout(
            guest,
            cmd.copy(customer =
              company.copy(
                companyRegNo = Some(NonEmptyString.unsafe("289 911 25")),
                vatId = Some(NonEmptyString.unsafe("cz28991125"))
              )
            )
          )
          .ok
        foreign <- sf
          .submitCheckout(
            guest,
            cmd.copy(
              billingAddress = pragueAddress.copy(countryCode = NonEmptyString.unsafe("DE")),
              customer = company.copy(companyRegNo = Some(NonEmptyString.unsafe("HRB 12345")))
            )
          )
          .ok
      yield {
        assert(byIco.legalName.value == "Atelier Nova s.r.o.")
        assert(byIco.address.map(_.city.value).contains("Praha 10"))
        assert(byDic == byIco)
        assert(missing == Left(StorefrontError.CompanyLookupFailure(CompanyLookupError.NotFound("87654334"))))
        assert(badDigit.left.exists(_.isInstanceOf[StorefrontError.CompanyLookupFailure]))
        assert(noSession.left.exists(_.isInstanceOf[StorefrontError.IdentityFailure]))
        assert(rejected.left.exists {
          case StorefrontError.CustomerFailure(_: CustomerError.InvalidCompanyIdentifier) => true
          case _                                                                          => false
        })
        assert(placed.order.customer.companyRegNo.map(_.value).contains("28991125"))
        assert(placed.order.customer.vatId.map(_.value).contains("CZ28991125"))
        assert(foreign.order.customer.companyRegNo.map(_.value).contains("HRB12345"))
      }
    }.provideRuntime(seedSampleOrders = false).atTime(validNow)
  }
