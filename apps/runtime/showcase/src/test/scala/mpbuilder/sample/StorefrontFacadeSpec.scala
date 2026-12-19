package mpbuilder.sample

import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.ordering.*
import mpbuilder.ordering.demo.SampleDeliveryCatalog
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.testkit.OxSpec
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
class StorefrontFacadeSpec extends OxSpec:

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

  private def guestToken(sf: StorefrontFacade): SessionToken =
    sf.startSession.token

  /** Signs a fresh guest session in: the storefront always upgrades the caller's existing session. */
  private def signIn(sf: StorefrontFacade, email: EmailAddress, password: NonEmptyString): ShopperSession =
    val guest = sf.startSession
    sf.loginWithPassword(guest.token, email, password).orDieAny.session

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
    "Agency OTP login via IČO, Customer password login, and Employee password login work seamlessly" in withShowcase(
      at = Some(validNow)
    ) { rt =>
      val facade   = rt.storefront
      val otpInbox = rt.otpInbox
      // 1) Agency OTP login via Czech Company Registration Number (IČO = 12345601 -> Print Shop Pro)
      val ch      = facade.requestCustomerOtp(LoginIdentifier.CompanyRegNo(NonEmptyString.unsafe("12345601"))).orDieAny
      val codeOpt = otpInbox.codeFor(ch.challengeId)
      val guest   = facade.startSession
      val otpAuth = facade.verifyOtp(guest.token, ch.challengeId, codeOpt.get).orDieAny.session
      // Signing in replaces the guest session: the old token stops working
      val oldGuest = facade.currentSession(guest.token)
      // 2) Customer password login
      val pwAuth = signIn(facade, EmailAddress.unsafe("marie@graphicdesign.cz"), SampleIdentity.demoCustomerPassword)
      // 3) Staff credentials are refused on the storefront; the caller keeps their guest session
      val guest2  = facade.startSession
      val empAuth = facade.loginWithPassword(
        guest2.token,
        SampleIdentity.adminEmployeePrincipal.email,
        SampleIdentity.demoEmployeePassword
      )
      val kept = facade.currentSession(guest2.token).orDieAny
      // 4) Suspended customer blocked from OTP login
      val suspRes = facade.requestCustomerOtp(LoginIdentifier.Email(EmailAddress.unsafe("karel@suspendedco.cz")))

      assert(otpAuth.customer.exists(_.company.exists(_.legalName.value == "Print Shop Pro s.r.o.")))
      assert(pwAuth.customer.exists(_.tier == CustomerTier.Silver))
      assert(empAuth == Left(StorefrontError.NotAShopperSession))
      assert(kept.session.token == guest2.token && !kept.isSignedIn)
      assert(guest.customer.isEmpty && guest.session.subject.isInstanceOf[SessionSubject.Guest])
      assert(oldGuest == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
      assert(suspRes.isLeft)
    }

    "configureAndQuote returns dual base-vs-customer pricing, EN/CS breakdown, speed options, and finish parameter limits" in withShowcase(
      at = Some(validNow)
    ) { rt =>
      val facade = rt.storefront
      val auth   = signIn(facade, EmailAddress.unsafe("petr@megacorp.cz"), SampleIdentity.demoCustomerPassword)
      // Configure flyers as Platinum customer (MegaCorp) in CZK
      val quotedCs = facade
        .configureAndQuote(
          cmd = flyersCmd(500),
          currency = Currency.CZK,
          speed = ManufacturingSpeed.Standard,
          sessionToken = Some(auth.session.token),
          lang = Language.Cs
        )
        .orDieAny
      val quotedEn = facade
        .configureAndQuote(
          cmd = flyersCmd(500),
          currency = Currency.CZK,
          speed = ManufacturingSpeed.Standard,
          sessionToken = Some(auth.session.token),
          lang = Language.En
        )
        .orDieAny
      // Check finish parameter cap discovery (Scoring max creases on heavy 350gsm board on Digital)
      val limits = facade
        .finishParameterLimits(
          categoryId = SampleCatalog.brochuresId,
          componentKey = ComponentKey.Main,
          materialId = SampleCatalog.coatedGlossy350gsmId,
          printingMethodId = Some(SampleCatalog.digitalId)
        )
        .orDieAny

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

    "Guest checkout with cart lifecycle, FREESHIP promo, QR payment instructions, and cart clearing" in withShowcase(
      at = Some(validNow)
    ) { rt =>
      val facade  = rt.storefront
      val guest   = guestToken(facade)
      val added   = facade.addConfiguredProductToCart(guest, flyersCmd(250), Currency.CZK, copies = Quantity.unsafe(1)).orDieAny
      val lineId  = added.lines.head.lineId
      val doubled = facade.updateCartLineCopies(guest, lineId, Quantity.unsafe(2)).orDieAny
      // Apply FREESHIP promo to cart
      val withFree = facade.applyCartPromo(guest, "FREESHIP").orDieAny
      val opts     = facade.getCheckoutOptions(guest, CheckoutSource.FromCart, Currency.CZK).orDieAny
      val preview  = facade
        .previewCheckout(
          sessionToken = guest,
          source = CheckoutSource.FromCart,
          currency = Currency.CZK,
          deliveryChoice = Some(DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress))
        )
        .orDieAny
      // Guest cannot choose InvoiceOnAccount
      val badInv = facade.submitCheckout(
        guest,
        SubmitCheckoutCmd(
          source = CheckoutSource.FromCart,
          customer = guestCustomer,
          billingAddress = pragueAddress,
          deliveryChoice = DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress),
          paymentMethod = PaymentMethod.InvoiceOnAccount
        )
      )
      // Guest succeeds with BankTransferQR
      val confirm = facade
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
        .orDieAny
      val afterCart = facade.getCart(guest).orDieAny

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

    "Corporate InvoiceOnAccount auto-confirms, redeems single-use promo once, quick checkout preserves cart, and listMyOrders shows history" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      val facade   = rt.storefront
      val auth     = signIn(facade, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
      val token    = auth.session.token
      val customer = auth.customer.get
      val custSnap = StorefrontTranslators.toOrderCustomerSnapshot(customer)

      // Add item to persistent shopping cart
      val _ = facade.addConfiguredProductToCart(token, flyersCmd(500), Currency.CZK).orDieAny

      // Quick single-item checkout with single-use promo code ONEUSE (does NOT clear cart-corp-1!)
      val catalog   = facade.getCatalog
      val bcCat     = catalog.categories(SampleCatalog.businessCardsId)
      val quickItem = QuickOrderItem(
        StorefrontTranslators.presetToConfigureCmd(
          ConfigurationId.unsafe("cfg-quick-1"),
          bcCat.id,
          bcCat.presets.find(_.id == PresetId.unsafe("preset-bc-basic")).get
        ),
        Currency.CZK
      )
      val serverQ  = facade.configureAndQuote(quickItem.cmd, Currency.CZK, ManufacturingSpeed.Standard, Some(token), None).orDieAny
      val opts     = facade.getCheckoutOptions(token, CheckoutSource.QuickSingleLine(quickItem), Currency.CZK).orDieAny
      val confirm1 = facade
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
        .orDieAny
      // Cart is STILL intact after quick checkout!
      val cartStillFull = facade.getCart(token).orDieAny
      // Reusing ONEUSE on cart checkout now fails because redemption incremented currentUses to maxUses (1)!
      val reusedPromo = facade.submitCheckout(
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
      // Checkout cart without ONEUSE succeeds
      val confirm2 = facade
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
        .orDieAny
      val history = facade.listMyOrders(token).orDieAny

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

    "draft artwork flows through cart & checkout to order line; post-checkout upload locks once accepted unless changes are requested" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      import mpbuilder.artwork.*

      val sf       = rt.storefront
      val bo       = rt.backoffice
      val auth     = signIn(sf, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
      val tok      = auth.session.token
      val customer = auth.customer.get
      val empAuth  =
        bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).orDieAny
      val empTok = empAuth.session.token

      // 1. Upload draft artwork during product configuration (owned by the signed-in customer): begin, stream, claim
      val original = UploadFixtures.stage(sf, tok, fileName = "flyers-draft-press.pdf").orDieAny
      val preview  = UploadFixtures.stage(sf, tok, UploadFixtures.svgPreview, UploadPurpose.Preview, "preview.svg").orDieAny
      val draftArt = sf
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
        .orDieAny

      // 2. Add two items to cart: line 0 with draft artwork, line 1 without artwork yet
      val _ = sf
        .addConfiguredProductToCart(
          sessionToken = tok,
          cmd = flyersCmd(500),
          currency = Currency.CZK,
          speed = ManufacturingSpeed.Standard,
          copies = Quantity.unsafe(1),
          artworkIds = Map(ComponentKey.Main -> draftArt.id)
        )
        .orDieAny
      val _ = sf
        .addConfiguredProductToCart(
          sessionToken = tok,
          cmd = flyersCmd(1000),
          currency = Currency.CZK,
          speed = ManufacturingSpeed.Standard,
          copies = Quantity.unsafe(1),
          artworkIds = Map.empty
        )
        .orDieAny

      // 3. Submit checkout -> draft artwork owner reassigned to OrderLineRef(order.id, 0)
      val custSnap = OrderCustomerSnapshot(
        customerId = Some(customer.id),
        segment = customer.segment,
        fullName = NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
        email = customer.contact.email,
        phone = customer.contact.phone,
        companyName = customer.company.map(_.legalName)
      )
      val confirm = sf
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
        .orDieAny
      val orderId = confirm.order.id
      val arts1   = sf.listOrderArtworks(tok, OrderAccess.Mine(orderId)).orDieAny

      // 4. Before acceptance (order is Confirmed), customer uploads missing artwork to line 1 -> succeeds
      val line1Up  = UploadFixtures.pdfPayload(sf, tok, "line2-artwork.pdf", pageCount = Some(1)).orDieAny
      val line1Art = sf
        .uploadOrderLineArtwork(
          sessionToken = tok,
          access = OrderAccess.Mine(orderId),
          lineIndex = 1,
          componentKey = ComponentKey.Main,
          payload = line1Up
        )
        .orDieAny

      // 5. Staff accepts the order -> subsequent customer new-upload is blocked with OrderAlreadyAcceptedForArtwork
      val _       = bo.acceptOrder(empTok, orderId, Some(NonEmptyString.unsafe("Accepted for prepress"))).orDieAny
      val lateUp  = UploadFixtures.pdfPayload(sf, tok, "late-upload.pdf").orDieAny
      val blocked = sf.uploadOrderLineArtwork(tok, OrderAccess.Mine(orderId), 1, ComponentKey.Main, lateUp)

      // 6. Staff requests changes on line1Art -> customer reuploadOrderArtwork succeeds even after acceptance!
      val _        = bo.requestArtworkChanges(empTok, line1Art.id, NonEmptyString.unsafe("Please outline fonts")).orDieAny
      val fixedUp  = UploadFixtures.pdfPayload(sf, tok, "line2-artwork-v2.pdf", pageCount = Some(1)).orDieAny
      val fixedArt = sf.reuploadOrderArtwork(tok, OrderAccess.Mine(orderId), line1Art.id, fixedUp).orDieAny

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

    "a guest order opens by its e-mailed link from any session: view, pay, upload and revise artwork, nothing else" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      import mpbuilder.artwork.*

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
        ).orDieAny

      val sf     = rt.storefront
      val bo     = rt.backoffice
      val empTok =
        bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).orDieAny.session.token
      val checkoutTok = guestToken(sf)
      val confirm     = placeGuestOrder(sf, checkoutTok, "anna@example.com")
      val other       = placeGuestOrder(sf, checkoutTok, "someone.else@example.com")
      val key         = confirm.order.accessKey.get
      val link        = OrderAccess.Link(key)
      // The e-mail is opened later, in a new browser: a fresh guest session holding only the link.
      val tok     = guestToken(sf)
      val opened  = sf.getOrder(tok, link).orDieAny
      val instr   = sf.getOrderPaymentInstructions(tok, link).orDieAny
      val payload = UploadFixtures.pdfPayload(sf, tok, "guest-flyer.pdf").orDieAny
      val art     = sf.uploadOrderLineArtwork(tok, link, 0, ComponentKey.Main, payload).orDieAny
      val noted   = sf.updateOrderLineProductionNote(tok, link, opened.lines.head.lineId, Some("Matte look please")).orDieAny
      val arts    = sf.listOrderArtworks(tok, link).orDieAny
      // Neither a wrong key, nor the id route without an account, nor this link on another order's artwork.
      val unknown  = sf.getOrder(tok, OrderAccess.Link(OrderAccessKey.unsafe("not-the-right-order-key")))
      val byId     = sf.getOrder(tok, OrderAccess.Mine(confirm.order.id))
      val otherUp  = UploadFixtures.pdfPayload(sf, tok, "other.pdf").orDieAny
      val otherArt = sf
        .uploadOrderLineArtwork(
          tok,
          OrderAccess.Link(other.order.accessKey.get),
          0,
          ComponentKey.Main,
          otherUp
        )
        .orDieAny
      val crossUp = UploadFixtures.pdfPayload(sf, tok, "cross.pdf").orDieAny
      val cross   = sf.reuploadOrderArtwork(tok, link, otherArt.id, crossUp)
      // Prepress asks for a new file after acceptance: the guest revises it through the link.
      val _       = bo.acceptOrder(empTok, confirm.order.id, None).orDieAny
      val lateUp  = UploadFixtures.pdfPayload(sf, tok, "late.pdf").orDieAny
      val late    = sf.uploadOrderLineArtwork(tok, link, 0, ComponentKey.Main, lateUp)
      val _       = bo.requestArtworkChanges(empTok, art.id, NonEmptyString.unsafe("Please add 3 mm bleed")).orDieAny
      val fixedUp = UploadFixtures.pdfPayload(sf, tok, "guest-flyer-v2.pdf").orDieAny
      val fixed   = sf.reuploadOrderArtwork(tok, link, art.id, fixedUp).orDieAny
      // A customer signing in with the same e-mail address does not get the guest order into their history.
      val signedIn = signIn(sf, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
      val history  = sf.listMyOrders(signedIn.session.token).orDieAny
      val viaLink  = sf.getOrder(signedIn.session.token, link).orDieAny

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

    "a signed-in customer can link a guest order to their existing account via its private link" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      val sf          = rt.storefront
      val checkoutTok = guestToken(sf)
      val confirm     = sf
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
        .orDieAny
      val key = confirm.order.accessKey.get
      // A guest session cannot link an order without signing in first.
      val asGuest  = sf.linkGuestOrderToAccount(checkoutTok, key)
      val signedIn = signIn(sf, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
      val custTok  = signedIn.session.token
      val custId   = signedIn.customer.get.id
      // An unknown key fails cleanly.
      val unknown = sf.linkGuestOrderToAccount(custTok, OrderAccessKey.unsafe("not-a-real-order-key"))
      // Linking attaches the order to the signed-in account and revokes the bearer link.
      val linked     = sf.linkGuestOrderToAccount(custTok, key).orDieAny
      val myOrders   = sf.listMyOrders(custTok).orDieAny
      val asMine     = sf.getOrder(custTok, OrderAccess.Mine(confirm.order.id)).orDieAny
      val afterLink  = sf.getOrder(custTok, OrderAccess.Link(key))
      val claimAgain = sf.linkGuestOrderToAccount(custTok, key)

      assert(asGuest == Left(StorefrontError.NotACustomerSession))
      assert(unknown == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
      assert(linked.id == confirm.order.id)
      assert(linked.customer.customerId.contains(custId))
      assert(linked.accessKey.isEmpty)
      assert(myOrders.exists(_.id == confirm.order.id))
      assert(asMine.id == confirm.order.id)
      assert(afterLink == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
      assert(claimAgain == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
    }

    "line production instructions flow from cart to order, stay customer-editable until acceptance, then lock" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      val sf       = rt.storefront
      val bo       = rt.backoffice
      val auth     = signIn(sf, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
      val tok      = auth.session.token
      val customer = auth.customer.get
      val empAuth  =
        bo.loginStaff(SampleIdentity.adminEmployeePrincipal.email, SampleIdentity.demoEmployeePassword).orDieAny
      val empTok = empAuth.session.token
      val added  = sf
        .addConfiguredProductToCart(
          sessionToken = tok,
          cmd = flyersCmd(500),
          currency = Currency.CZK,
          productionNote = Some("  Logo side is the front  ")
        )
        .orDieAny
      val lineId  = added.lines.head.lineId
      val blanked = sf
        .updateCartLineConfiguration(
          tok,
          lineId,
          flyersCmd(500),
          Currency.CZK,
          productionNote = Some("   ")
        )
        .orDieAny
      val edited = sf
        .updateCartLineConfiguration(
          tok,
          lineId,
          flyersCmd(500),
          Currency.CZK,
          productionNote = Some("Match Pantone 286 C")
        )
        .orDieAny

      val custSnap = OrderCustomerSnapshot(
        customerId = Some(customer.id),
        segment = customer.segment,
        fullName = NonEmptyString.unsafe(s"${customer.contact.firstName.value} ${customer.contact.lastName.value}"),
        email = customer.contact.email
      )
      val confirm = sf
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
        .orDieAny
      val orderId   = confirm.order.id
      val orderLine = confirm.order.lines.head.lineId
      val updated   = sf
        .updateOrderLineProductionNote(
          tok,
          OrderAccess.Mine(orderId),
          orderLine,
          Some("Match Pantone 286 C, cut tight to trim")
        )
        .orDieAny
      val staffSees = bo.getOrder(empTok, orderId).orDieAny
      val _         = bo.acceptOrder(empTok, orderId, None).orDieAny
      val locked    = sf.updateOrderLineProductionNote(tok, OrderAccess.Mine(orderId), orderLine, Some("Too late"))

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

    "the full product configuration (orientation, bleed, binding, delivery format, finish sides) is frozen on cart and order lines" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      val preset = SampleCatalog.booklets.presets.find(_.id == PresetId.unsafe("preset-booklet-a4-saddle")).get
      val cmd    = StorefrontTranslators.presetToConfigureCmd(
        ConfigurationId.unsafe("cfg-booklet-full-spec"),
        SampleCatalog.bookletsId,
        preset,
        Some(preset.defaultSpecs.copy(orientation = Some(Orientation.Landscape), bleed = Some(NonNegativeMm.unsafe(2))))
      )
      val sf        = rt.storefront
      val guest     = guestToken(sf)
      val other     = guestToken(sf)
      val added     = sf.addConfiguredProductToCart(guest, cmd = cmd, currency = Currency.CZK).orDieAny
      val defaulted = sf.addConfiguredProductToCart(other, cmd = flyersCmd(), currency = Currency.CZK).orDieAny
      val confirm   = sf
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
        .orDieAny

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

    "Storefront currency conversion computes EUR quotes from CZK pricelist via ExchangeRateProvider adapter" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      val facade      = rt.storefront
      val rateCzkEur  = facade.getExchangeRate(Currency.CZK, Currency.EUR).orDieAny
      val rateEurCzk  = facade.getExchangeRate(Currency.EUR, Currency.CZK).orDieAny
      val unsupported = facade.getExchangeRate(Currency.CZK, Currency.GBP)
      val czkQuote    = facade.configureAndQuote(flyersCmd(500), Currency.CZK).orDieAny
      val eurQuote    = facade.configureAndQuote(flyersCmd(500), Currency.EUR).orDieAny
      // Custom adapter test (e.g. future external rate provider returning 1 EUR = 20 CZK)
      val customSvc = CurrencyConversionService.make(ExchangeRateProvider.hardcoded(BigDecimal("20.00")))
      val customEur = customSvc.convertQuoteResult(czkQuote, Currency.EUR).orDieAny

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

    "Quantity & Speed Price Matrix computes volume breaks, savings badges, speed tiers, B2B discounts and EUR conversion" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      val facade    = rt.storefront
      val tiers     = PriceMatrixTiers.forAnchor(250)
      val czkMatrix = facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.CZK).orDieAny
      val eurMatrix = facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.EUR).orDieAny
      val ref500    = facade.configureAndQuote(flyersCmd(500), Currency.CZK, ManufacturingSpeed.Standard).orDieAny
      val auth      = signIn(facade, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
      val b2bMatrix = facade.quotePriceMatrix(flyersCmd(250), tiers, Currency.CZK, Some(auth.session.token)).orDieAny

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

    "draft artwork belongs to the session's shopper: other sessions cannot delete, attach or check it out" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      import mpbuilder.artwork.*

      val sf = rt.storefront
      def upload(tok: SessionToken) =
        UploadFixtures
          .pdfPayload(sf, tok)
          .flatMap(sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), _))
      def withArt(id: ArtworkId) = Map(ComponentKey.Main -> id)

      val owner      = sf.startSession
      val thief      = guestToken(sf)
      val art        = upload(owner.token).orDieAny
      val second     = upload(owner.token).orDieAny
      val noSession  = upload(SessionToken.unsafe("forged-token"))
      val foreignDel = sf.deleteDraftArtwork(thief, art.id)
      val foreignAdd = sf.addConfiguredProductToCart(thief, flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id))
      val unknownId  = sf.addConfiguredProductToCart(
        owner.token,
        flyersCmd(500),
        Currency.CZK,
        artworkIds = withArt(ArtworkId.unsafe("art-999999"))
      )
      val quickItem  = QuickOrderItem(flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id))
      val foreignBuy = sf.submitCheckout(
        thief,
        SubmitCheckoutCmd(
          source = CheckoutSource.QuickSingleLine(quickItem),
          customer = guestCustomer,
          billingAddress = pragueAddress,
          deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
          paymentMethod = PaymentMethod.BankTransferQR
        )
      )
      val stillDraft = rt.artwork.getById(art.id).orDieAny
      val ownAdd     =
        sf.addConfiguredProductToCart(owner.token, flyersCmd(500), Currency.CZK, artworkIds = withArt(art.id)).orDieAny
      val ownDel = sf.deleteDraftArtwork(owner.token, second.id)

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

    "staged uploads: bytes stream into storage verified, are claimed once by their owner only, and bad files are refused" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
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

      val sf     = rt.storefront
      val blobs  = rt.blobs
      val owner  = sf.startSession
      val thief  = guestToken(sf)
      val b2b    = signIn(sf, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
      val ticket = sf.beginUpload(owner.token, UploadPurpose.Original, name, UploadFixtures.sizeOf(UploadFixtures.pdf)).orDieAny
      // someone else's upload looks missing, both when sending its bytes and when claiming it
      val foreignPut =
        sf.receiveUpload(thief, ticket.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.pdf))
      val unsent   = claim(sf, owner.token, FileUpload(ticket.id))
      val received =
        UploadFixtures.sendParts(ticket, UploadFixtures.pdf)(sf.receiveUpload(owner.token, ticket.id, _, _)).orDieAny
      val resent =
        sf.receiveUpload(owner.token, ticket.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.pdf))
      val foreignUse = claim(sf, thief, FileUpload(ticket.id))
      val art        = claim(sf, owner.token, FileUpload(ticket.id)).orDieAny
      val twice      = claim(sf, owner.token, FileUpload(ticket.id))
      val stored     =
        blobs.open(art.latestRevision.file.original.key).orDieAny.map(c => BlobStorage.collect(c.body).orDieAny)
      // refused bytes: wrong format, fewer bytes than announced; refused announcements: over the tier / preview limit
      val htmlUp  = sf.beginUpload(owner.token, UploadPurpose.Original, name, UploadFixtures.sizeOf(UploadFixtures.html)).orDieAny
      val htmlPut =
        sf.receiveUpload(owner.token, htmlUp.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.html))
      val shortUp = sf
        .beginUpload(
          owner.token,
          UploadPurpose.Original,
          name,
          ByteSize.fromBytes(UploadFixtures.pdf.length + 10L)
        )
        .orDieAny
      val shortPut =
        sf.receiveUpload(owner.token, shortUp.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.pdf))
      val retried =
        sf.receiveUpload(owner.token, htmlUp.id, PartNumber.First, BlobStorage.streamOf(UploadFixtures.html))
      val overGuest =
        sf.beginUpload(owner.token, UploadPurpose.Original, name, policy.standard.maxFileBytes + 1.bytes)
      val overB2b = sf
        .beginUpload(
          b2b.session.token,
          UploadPurpose.Original,
          name,
          policy.standard.maxFileBytes + 1.bytes
        )
        .orDieAny
      val bigPreview = sf.beginUpload(owner.token, UploadPurpose.Preview, name, policy.maxPreviewBytes + 1.bytes)
      // an original announced as a preview cannot be claimed as the original
      val asPreview =
        UploadFixtures.stage(sf, owner.token, UploadFixtures.svgPreview, UploadPurpose.Preview, "p.svg").orDieAny
      val mismatch = claim(sf, owner.token, FileUpload(asPreview))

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

    "a cart line re-opens as its exact configuration and is edited in place; replaced artwork is deleted" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      val sf      = rt.storefront
      val arts    = rt.artwork
      val catalog = rt.catalog
      val session = sf.startSession
      val tok     = session.token
      val payload = UploadFixtures.pdfPayload(sf, tok).orDieAny
      val first   = sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload).orDieAny
      val other   = sf.addConfiguredProductToCart(tok, flyersCmd(250), Currency.CZK).orDieAny
      val added   = sf
        .addConfiguredProductToCart(
          tok,
          flyersCmd(500),
          Currency.CZK,
          ManufacturingSpeed.Express,
          Quantity.unsafe(2),
          Map(ComponentKey.Main -> first.id),
          Some("logo side first")
        )
        .orDieAny
      val line     = added.lines.last
      val config   = sf.getCartLineConfiguration(tok, line.lineId).orDieAny
      val reopened = catalog.configure(config.cmd).orDieAny
      // the configurator re-opening the line lets go of its artwork without deleting it
      val _        = sf.deleteDraftArtwork(tok, first.id).orDieAny
      val kept     = arts.getById(first.id)
      val payload2 = UploadFixtures.pdfPayload(sf, tok).orDieAny
      val second   = sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload2).orDieAny
      val edited   = sf
        .updateCartLineConfiguration(
          tok,
          line.lineId,
          flyersCmd(1000),
          Currency.CZK,
          ManufacturingSpeed.Standard,
          Map(ComponentKey.Main -> second.id),
          Some("new note")
        )
        .orDieAny
      val replaced = arts.getById(first.id)
      val missing  = sf.getCartLineConfiguration(tok, OrderLineId.unsafe("line-missing"))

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

    "a line copied as an alternative gets its own copy of the artwork, so both lines can be checked out" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      import mpbuilder.artwork.*

      val sf       = rt.storefront
      val arts     = rt.artwork
      val session  = sf.startSession
      val tok      = session.token
      val payload  = UploadFixtures.pdfPayload(sf, tok).orDieAny
      val art      = sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), payload).orDieAny
      val original = sf
        .addConfiguredProductToCart(
          tok,
          flyersCmd(500),
          Currency.CZK,
          artworkIds = Map(ComponentKey.Main -> art.id)
        )
        .orDieAny
      val config = sf.getCartLineConfiguration(tok, original.lines.head.lineId).orDieAny
      val copied = sf
        .addConfiguredProductToCart(
          tok,
          config.cmd.copy(specs = config.cmd.specs.copy(quantity = Quantity.unsafe(1000))),
          Currency.CZK,
          artworkIds = config.artworks.view.mapValues(_.id).toMap
        )
        .orDieAny
      val copyArt  = copied.lines.last.artworkIds(ComponentKey.Main)
      val copyView = arts.getById(copyArt).orDieAny
      val placed   = sf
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
        .orDieAny
      val claimedA = arts.getById(art.id).orDieAny
      val claimedB = arts.getById(copyArt).orDieAny

      assert(copied.lines.size == 2)
      assert(copyArt != art.id)
      assert(copyView.componentKey == ComponentKey.Main && copyView.owner == art.owner)
      assert(copied.lines.head.artworkIds(ComponentKey.Main) == art.id)
      assert(claimedA.owner == ArtworkOwner.OrderLineRef(placed.order.id, 0))
      assert(claimedB.owner == ArtworkOwner.OrderLineRef(placed.order.id, 1))
    }

    "signing in carries the guest's cart, drafts and unclaimed uploads over to the customer; a failed sign-in keeps the guest session; sign-out starts a new guest" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      import mpbuilder.artwork.*

      val sf        = rt.storefront
      val guest     = sf.startSession
      val payload   = UploadFixtures.pdfPayload(sf, guest.token).orDieAny
      val art       = sf.uploadDraftArtwork(guest.token, ComponentKey.Main, Dimension2D.A5, Some(2), payload).orDieAny
      val guestCart = sf.addConfiguredProductToCart(guest.token, flyersCmd(250), Currency.CZK).orDieAny
      val pending   = UploadFixtures.stage(sf, guest.token).orDieAny
      val badLogin  =
        sf.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("wrong"))
      val stillMine = sf.currentSession(guest.token).orDieAny
      val signedIn  = sf
        .loginWithPassword(
          guest.token,
          EmailAddress.unsafe("jan@printshoppro.cz"),
          SampleIdentity.demoCustomerPassword
        )
        .orDieAny
      val auth    = signedIn.session
      val moved   = rt.artwork.getById(art.id).orDieAny
      val claimed = sf
        .uploadDraftArtwork(
          auth.token,
          ComponentKey.Main,
          Dimension2D.A5,
          Some(2),
          ArtworkUploadPayload(FileUpload(pending), pageCount = Some(2))
        )
        .orDieAny
      val added = sf
        .addConfiguredProductToCart(
          auth.token,
          flyersCmd(500),
          Currency.CZK,
          artworkIds = Map(ComponentKey.Main -> art.id)
        )
        .orDieAny
      val oldToken  = sf.uploadDraftArtwork(guest.token, ComponentKey.Main, Dimension2D.A5, Some(2), payload)
      val signedOut = sf.logout(auth.token)
      val afterOut  = sf.currentSession(auth.token)
      val newGuest  = sf.getCart(signedOut.token).orDieAny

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

    "order-line revisions are capped per customer tier and a capped upload is left staged, unclaimed" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      import mpbuilder.artwork.*

      val sf      = rt.storefront
      val auth    = signIn(sf, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
      val tok     = auth.session.token
      val isB2b   = auth.customer.exists(_.isActiveB2b)
      val limit   = ArtworkStoragePolicy.default.b2b.maxRevisionsPerArtwork
      val confirm = sf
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
        .orDieAny
      val orderId    = confirm.order.id
      def revision() = UploadFixtures.pdfPayload(sf, tok, "rev.pdf").orDieAny
      val first      = sf.uploadOrderLineArtwork(tok, OrderAccess.Mine(orderId), 0, ComponentKey.Main, revision()).orDieAny
      (2 to limit).foreach { _ =>
        val _ = sf.reuploadOrderArtwork(tok, OrderAccess.Mine(orderId), first.id, revision()).orDieAny
      }
      val refused = revision()
      val capped  = sf.reuploadOrderArtwork(tok, OrderAccess.Mine(orderId), first.id, refused)
      val latest  = rt.artwork.getById(first.id).orDieAny
      // the refused upload was not consumed: it can still be claimed elsewhere
      val reused = sf.uploadDraftArtwork(tok, ComponentKey.Main, Dimension2D.A5, Some(2), refused).orDieAny

      assert(isB2b)
      assert(capped == Left(StorefrontError.ArtworkFailure(ArtworkError.TooManyRevisions(first.id, limit))))
      assert(latest.revisionCount == limit)
      assert(reused.latestRevision.file.fileName.value == "rev.pdf")
    }

    "company registry lookup needs a session, resolves IČO / DIČ, and checkout normalises & validates Czech company ids" in withShowcase(
      seedSampleOrders = false,
      at = Some(validNow)
    ) { rt =>
      val sf        = rt.storefront
      val guest     = guestToken(sf)
      val byIco     = sf.lookupCompany(guest, "289 911 25").orDieAny
      val byDic     = sf.lookupCompany(guest, "cz28991125").orDieAny
      val missing   = sf.lookupCompany(guest, "87654334")
      val badDigit  = sf.lookupCompany(guest, "28991126")
      val noSession = sf.lookupCompany(SessionToken.unsafe("nope"), "28991125")
      val company   = guestCustomer.copy(
        segment = CustomerSegment.Business,
        companyName = Some(NonEmptyString.unsafe("Atelier Nova s.r.o.")),
        companyRegNo = Some(NonEmptyString.unsafe("289 911 26"))
      )
      val quick = CheckoutSource.QuickSingleLine(QuickOrderItem(flyersCmd(250), Currency.CZK))
      val cmd   = SubmitCheckoutCmd(
        source = quick,
        customer = company,
        billingAddress = pragueAddress,
        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
        paymentMethod = PaymentMethod.BankTransferQR
      )
      val rejected = sf.submitCheckout(guest, cmd)
      val placed   = sf
        .submitCheckout(
          guest,
          cmd.copy(customer =
            company.copy(
              companyRegNo = Some(NonEmptyString.unsafe("289 911 25")),
              vatId = Some(NonEmptyString.unsafe("cz28991125"))
            )
          )
        )
        .orDieAny
      val foreign = sf
        .submitCheckout(
          guest,
          cmd.copy(
            billingAddress = pragueAddress.copy(countryCode = NonEmptyString.unsafe("DE")),
            customer = company.copy(companyRegNo = Some(NonEmptyString.unsafe("HRB 12345")))
          )
        )
        .orDieAny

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
  }
