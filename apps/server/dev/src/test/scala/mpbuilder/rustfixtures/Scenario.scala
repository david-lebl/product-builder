package mpbuilder.rustfixtures

import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.*
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.ordering.*
import mpbuilder.ordering.demo.SampleDeliveryCatalog
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import zio.*

import java.nio.charset.StandardCharsets

enum Bff:
  case Storefront, Backoffice

/** Observes the facade calls of a [[Scenario]] (facade fixtures, golden values, time). */
trait Recorder:
  def ok(bff: Bff, method: String, value: Any): UIO[Unit]
  def failed(bff: Bff, method: String, error: Any): UIO[Unit]

object Recorder:
  val none: Recorder = new Recorder:
    def ok(bff: Bff, method: String, value: Any): UIO[Unit]     = ZIO.unit
    def failed(bff: Bff, method: String, error: Any): UIO[Unit] = ZIO.unit

/** Test files (real bytes the content sniffing accepts). */
object ScenarioFiles:
  /** A PDF of three 4 KiB upload parts (see [[ScenarioRun.policy]]). */
  val pdf: Array[Byte]      = ("%PDF-1.7\n" + "x" * 9000 + "\n%%EOF").getBytes(StandardCharsets.US_ASCII)
  val smallPdf: Array[Byte] =
    "%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes(StandardCharsets.US_ASCII)
  val svg: Array[Byte] =
    """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>""".getBytes(StandardCharsets.UTF_8)
  val html: Array[Byte] = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8)

  /** Minimal valid 1x1 PNG. */
  val png: Array[Byte] = Array[Int](
    0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00,
    0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x02, 0x00, 0x00, 0x00, 0x90, 0x77, 0x53, 0xde, 0x00, 0x00, 0x00, 0x0c, 0x49,
    0x44, 0x41, 0x54, 0x08, 0xd7, 0x63, 0xf8, 0xcf, 0xc0, 0x00, 0x00, 0x03, 0x01, 0x01, 0x00, 0x18, 0xdd, 0x8d, 0xb0,
    0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82
  ).map(_.toByte)

/** What the scenario leaves behind for the raw HTTP checks. */
final case class ScenarioResult(
    guestToken: SessionToken,
    customerToken: SessionToken,
    adminToken: SessionToken,
    guestOrderKey: Option[OrderAccessKey],
    artworkFile: Option[StoredFile],
    svgFile: Option[StoredFile],
    designAsset: Option[DesignAssetRecord],
    productionOutput: Option[ProductionOutput]
)

/** One walk through (almost) every storefront & backoffice facade method, happy paths and typed errors alike. It runs
  * the same against the in-process facades and the HTTP client facades.
  */
final class Scenario(
    sf: StorefrontFacade,
    bo: BackofficeFacade,
    otpCode: OtpChallengeId => UIO[Option[OtpCode]],
    processQueued: UIO[Unit],
    rec: Recorder
):
  private def nes(s: String) = NonEmptyString.unsafe(s)

  // ── Recording helpers ──────────────────────────────────────────────────────

  private def s[A](method: String)(eff: IO[StorefrontError, A]): IO[StorefrontError, A] =
    eff.tapBoth(e => rec.failed(Bff.Storefront, method, e), a => rec.ok(Bff.Storefront, method, a))
  private def sE[A](method: String)(eff: IO[StorefrontError, A]): UIO[Either[StorefrontError, A]] =
    s(method)(eff).either
  private def sU[A](method: String)(eff: UIO[A]): UIO[A] = eff.tap(a => rec.ok(Bff.Storefront, method, a))

  private def b[A](method: String)(eff: IO[BackofficeError, A]): IO[BackofficeError, A] =
    eff.tapBoth(e => rec.failed(Bff.Backoffice, method, e), a => rec.ok(Bff.Backoffice, method, a))
  private def bE[A](method: String)(eff: IO[BackofficeError, A]): UIO[Either[BackofficeError, A]] =
    b(method)(eff).either

  // ── Fixtures ───────────────────────────────────────────────────────────────

  private val pragueAddress = Address(nes("Vinohradská 10"), nes("Praha"), nes("12000"), nes("CZ"))

  private val guestCustomer = OrderCustomerSnapshot(
    customerId = None,
    segment = CustomerSegment.Individual,
    fullName = nes("Anna Nová"),
    email = EmailAddress.unsafe("anna@example.com"),
    phone = Some(nes("+420 600 111 222"))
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
          inkConfiguration = Some(InkConfiguration.cmyk4_4)
        )
      ),
      specs = ProductSpecs(
        dimensions = ProductDimensions.Flat2D(Dimension2D.A5),
        quantity = Quantity.unsafe(qty),
        orientation = Some(Orientation.Portrait)
      )
    )

  private def quickCheckout(item: QuickOrderItem, customer: OrderCustomerSnapshot = guestCustomer) =
    SubmitCheckoutCmd(
      source = CheckoutSource.QuickSingleLine(item),
      customer = customer,
      billingAddress = pragueAddress,
      deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
      paymentMethod = PaymentMethod.BankTransferQR
    )

  private val adminEmail   = SampleIdentity.adminEmployeePrincipal.email
  private val managerEmail = SampleIdentity.managerEmployeePrincipal.email
  private val prepEmail    = SampleIdentity.prepressEmployeePrincipal.email
  private val staffPass    = SampleIdentity.demoEmployeePassword
  private val janEmail     = EmailAddress.unsafe("jan@printshoppro.cz")
  private val custPass     = SampleIdentity.demoCustomerPassword

  // ── Uploads (begin → parts) ────────────────────────────────────────────────

  private def parts(ticket: UploadTicket, bytes: Array[Byte]): List[(PartNumber, Array[Byte])] =
    ticket.target match
      case UploadTarget.ThroughApi(partSize) =>
        val ps = UploadParts(ticket.size, partSize)
        ps.all.map { part =>
          val offset = ps.offsetOf(part).toInt
          part -> bytes.slice(offset, offset + partSize.toBytes.toInt)
        }
      case UploadTarget.Direct(_) => throw new IllegalStateException("not a through-API upload")

  private def size(bytes: Array[Byte]) = ByteSize.fromBytes(bytes.length.toLong)

  private def sfStage(
      tok: SessionToken,
      bytes: Array[Byte] = ScenarioFiles.pdf,
      purpose: UploadPurpose = UploadPurpose.Original,
      name: String = "flyer.pdf"
  ): IO[StorefrontError, UploadId] =
    for
      ticket <- s("beginUpload")(sf.beginUpload(tok, purpose, nes(name), size(bytes)))
      _      <- ZIO.foreachDiscard(parts(ticket, bytes)) { (part, chunk) =>
        s("receiveUpload")(sf.receiveUpload(tok, ticket.id, part, BlobStorage.streamOf(chunk)))
      }
    yield ticket.id

  private def boStage(
      tok: SessionToken,
      bytes: Array[Byte] = ScenarioFiles.pdf,
      purpose: UploadPurpose = UploadPurpose.Original,
      name: String = "prepress.pdf"
  ): IO[BackofficeError, UploadId] =
    for
      ticket <- b("beginUpload")(bo.beginUpload(tok, purpose, nes(name), size(bytes)))
      _      <- ZIO.foreachDiscard(parts(ticket, bytes)) { (part, chunk) =>
        b("receiveUpload")(bo.receiveUpload(tok, ticket.id, part, BlobStorage.streamOf(chunk)))
      }
    yield ticket.id

  private def pdfPayload(tok: SessionToken, name: String, pageCount: Option[Int] = Some(2)) =
    sfStage(tok, name = name).map(id => ArtworkUploadPayload(FileUpload(id), pageCount = pageCount))

  // ── The walk ───────────────────────────────────────────────────────────────

  def run: ZIO[Any, Any, ScenarioResult] =
    for
      _       <- catalogAndQuotes
      session <- sessions
      (guestTok, custTok, customer) = session
      _        <- companyLookups(guestTok)
      checkout <- guestCartAndCheckout
      _        <- customerOrders(custTok, customer)
      uploads  <- uploadsAndDrafts
      admin    <- b("loginStaff")(bo.loginStaff(adminEmail, staffPass))
      adminTok = admin.session.token
      link   <- guestOrderLink(adminTok)
      design <- designsAndProduction(adminTok)
      _      <- staffAuth(custTok)
      _      <- orderIntake(adminTok)
      _      <- artworkReview(adminTok)
      _      <- catalogAdmin
      _      <- pricingAdmin
      _      <- customerAdmin
      _      <- staffAndSettings
      _      <- signOut
    yield ScenarioResult(
      guestToken = guestTok,
      customerToken = custTok,
      adminToken = adminTok,
      guestOrderKey = link,
      artworkFile = uploads._1,
      svgFile = uploads._2,
      designAsset = design._1,
      productionOutput = design._2
    )

  private def catalogAndQuotes: ZIO[Any, Any, Unit] =
    for
      catalog <- sU("getCatalog")(sf.getCatalog)
      _       <- sU("listShowcaseListings")(sf.listShowcaseListings)
      _       <- s("getExchangeRate")(sf.getExchangeRate(Currency.CZK, Currency.EUR))
      _       <- s("getExchangeRate")(sf.getExchangeRate(Currency.EUR, Currency.CZK))
      _       <- sE("getExchangeRate")(sf.getExchangeRate(Currency.CZK, Currency.GBP))
      _       <- s("compatibleFinishes")(
        sf.compatibleFinishes(
          SampleCatalog.flyersId,
          ComponentKey.Main,
          SampleCatalog.coatedGlossy170gsmId,
          Some(SampleCatalog.digitalId)
        )
      )
      _ <- s("finishParameterLimits")(
        sf.finishParameterLimits(
          SampleCatalog.brochuresId,
          ComponentKey.Main,
          SampleCatalog.coatedGlossy350gsmId,
          Some(SampleCatalog.digitalId)
        )
      )
      _ <- s("configureAndQuote")(sf.configureAndQuote(flyersCmd(500), Currency.CZK))
      _ <- s("configureAndQuote")(
        sf.configureAndQuote(flyersCmd(250), Currency.EUR, ManufacturingSpeed.Express, lang = Language.Cs)
      )
      // An invalid configuration: a material the category does not allow
      _ <- sE("configureAndQuote")(
        sf.configureAndQuote(
          flyersCmd(500).copy(components =
            NonEmptyChunk.single(
              ComponentSelection(ComponentKey.Main, MaterialId.unsafe("mat-unknown"), Some(SampleCatalog.digitalId))
            )
          ),
          Currency.CZK
        )
      )
      bcCat = catalog.categories(SampleCatalog.businessCardsId)
      _ <- s("pricePreset")(sf.pricePreset(bcCat.id, bcCat.presets.head.id, Currency.CZK))
      _ <- sE("pricePreset")(sf.pricePreset(bcCat.id, PresetId.unsafe("preset-missing"), Currency.CZK))
      // A booklet with the full spec (binding, bleed, landscape)
      booklet = SampleCatalog.booklets.presets.find(_.id == PresetId.unsafe("preset-booklet-a4-saddle")).get
      _ <- s("pricePreset")(
        sf.pricePreset(
          SampleCatalog.bookletsId,
          booklet.id,
          Currency.CZK,
          ManufacturingSpeed.Economy,
          Some(
            booklet.defaultSpecs.copy(orientation = Some(Orientation.Landscape), bleed = Some(NonNegativeMm.unsafe(2)))
          )
        )
      )
      _ <- s("quotePriceMatrix")(sf.quotePriceMatrix(flyersCmd(250), PriceMatrixTiers.forAnchor(250), Currency.CZK))
    yield ()

  /** Guest session, OTP & password sign-in, refused sign-ins. Returns (a guest token, Jan's token, Jan). */
  private def sessions: ZIO[Any, Any, (SessionToken, SessionToken, CustomerView)] =
    for
      guest <- sU("startSession")(sf.startSession)
      _     <- s("currentSession")(sf.currentSession(guest.token))
      _     <- sE("currentSession")(sf.currentSession(SessionToken.unsafe("no-such-session-token")))
      // OTP by IČO (Print Shop Pro)
      ch   <- s("requestCustomerOtp")(sf.requestCustomerOtp(LoginIdentifier.CompanyRegNo(nes("12345601"))))
      code <- otpCode(ch.challengeId).someOrFail(new IllegalStateException("no OTP code recorded"))
      g2   <- sU("startSession")(sf.startSession)
      _    <- sE("verifyOtp")(sf.verifyOtp(g2.token, ch.challengeId, OtpCode.unsafe("000000")))
      _    <- s("verifyOtp")(sf.verifyOtp(g2.token, ch.challengeId, code))
      _    <- sE("currentSession")(sf.currentSession(g2.token)) // replaced by the signed-in session
      _    <- s("requestCustomerOtp")(
        sf.requestCustomerOtp(LoginIdentifier.Email(EmailAddress.unsafe("marie@graphicdesign.cz")), Language.Cs)
      )
      _ <- sE("requestCustomerOtp")(
        sf.requestCustomerOtp(LoginIdentifier.Email(EmailAddress.unsafe("karel@suspendedco.cz")))
      )
      // Password sign-in: wrong password, staff account, then Jan
      g3     <- sU("startSession")(sf.startSession)
      _      <- sE("loginWithPassword")(sf.loginWithPassword(g3.token, janEmail, nes("wrong-password")))
      _      <- sE("loginWithPassword")(sf.loginWithPassword(g3.token, adminEmail, staffPass))
      jan    <- s("loginWithPassword")(sf.loginWithPassword(g3.token, janEmail, custPass))
      _      <- s("currentSession")(sf.currentSession(jan.session.token))
      guest4 <- sU("startSession")(sf.startSession)
    yield (guest4.token, jan.session.token, jan.session.customer.get)

  private def companyLookups(tok: SessionToken): ZIO[Any, Any, Unit] =
    for
      _ <- s("lookupCompany")(sf.lookupCompany(tok, "28991125"))
      _ <- s("lookupCompany")(sf.lookupCompany(tok, "cz28991125"))
      _ <- sE("lookupCompany")(sf.lookupCompany(tok, "87654334"))
      _ <- sE("lookupCompany")(sf.lookupCompany(tok, "28991126"))
      _ <- sE("lookupCompany")(sf.lookupCompany(SessionToken.unsafe("nope"), "28991125"))
    yield ()

  /** Guest cart lifecycle → courier checkout with FREESHIP & QR payment. */
  private def guestCartAndCheckout: ZIO[Any, Any, CheckoutConfirmation] =
    for
      guest <- sU("startSession")(sf.startSession).map(_.token)
      _     <- s("getCart")(sf.getCart(guest))
      added <- s("addConfiguredProductToCart")(
        sf.addConfiguredProductToCart(guest, flyersCmd(250), Currency.CZK, productionNote = Some("  Logo front  "))
      )
      lineId = added.lines.head.lineId
      _ <- s("addConfiguredProductToCart")(
        sf.addConfiguredProductToCart(
          guest,
          flyersCmd(1000),
          Currency.CZK,
          ManufacturingSpeed.Express,
          Quantity.unsafe(2)
        )
      )
      _      <- s("getCart")(sf.getCart(guest))
      config <- s("getCartLineConfiguration")(sf.getCartLineConfiguration(guest, lineId))
      _      <- sE("getCartLineConfiguration")(sf.getCartLineConfiguration(guest, OrderLineId.unsafe("line-missing")))
      _      <- s("updateCartLineConfiguration")(
        sf.updateCartLineConfiguration(
          guest,
          lineId,
          config.cmd.copy(specs = config.cmd.specs.copy(quantity = Quantity.unsafe(500))),
          Currency.CZK,
          config.speed,
          productionNote = Some("Match Pantone 286 C")
        )
      )
      _    <- s("updateCartLineCopies")(sf.updateCartLineCopies(guest, lineId, Quantity.unsafe(2)))
      _    <- sE("applyCartPromo")(sf.applyCartPromo(guest, "NO-SUCH-CODE"))
      _    <- s("applyCartPromo")(sf.applyCartPromo(guest, "SAVE10"))
      _    <- s("removeCartPromo")(sf.removeCartPromo(guest))
      cart <- s("applyCartPromo")(sf.applyCartPromo(guest, "FREESHIP"))
      _    <- s("removeCartLine")(sf.removeCartLine(guest, cart.lines.last.lineId))
      _    <- s("getCheckoutOptions")(sf.getCheckoutOptions(guest, CheckoutSource.FromCart, Currency.CZK))
      courier = DeliveryOptionChoice.Courier(SampleDeliveryCatalog.courierStandardId, pragueAddress)
      _ <- s("previewCheckout")(sf.previewCheckout(guest, CheckoutSource.FromCart, Currency.CZK, Some(courier)))
      _ <- s("previewCheckout")(sf.previewCheckout(guest, CheckoutSource.FromCart, Currency.CZK, None, Some("SAVE5")))
      cmd = SubmitCheckoutCmd(
        source = CheckoutSource.FromCart,
        customer = guestCustomer,
        billingAddress = pragueAddress,
        deliveryChoice = courier,
        paymentMethod = PaymentMethod.InvoiceOnAccount
      )
      _       <- sE("submitCheckout")(sf.submitCheckout(guest, cmd))
      confirm <- s("submitCheckout")(
        sf.submitCheckout(
          guest,
          cmd.copy(paymentMethod = PaymentMethod.BankTransferQR, customerNote = Some("Leave at reception"))
        )
      )
      _ <- s("getCart")(sf.getCart(guest))
      // A second cart, cleared
      _ <- s("addConfiguredProductToCart")(sf.addConfiguredProductToCart(guest, flyersCmd(250), Currency.CZK))
      _ <- s("clearCart")(sf.clearCart(guest))
      _ <- sE("removeCartLine")(sf.removeCartLine(guest, OrderLineId.unsafe("line-gone")))
    yield confirm

  /** Signed-in B2B customer: invoice checkout with a single-use promo, history, addresses, seeded orders. */
  private def customerOrders(tok: SessionToken, customer: CustomerView): ZIO[Any, Any, Unit] =
    val snap = StorefrontTranslators.toOrderCustomerSnapshot(customer)
    for
      _       <- s("addConfiguredProductToCart")(sf.addConfiguredProductToCart(tok, flyersCmd(500), Currency.CZK))
      catalog <- sU("getCatalog")(sf.getCatalog)
      bcCat = catalog.categories(SampleCatalog.businessCardsId)
      quick = QuickOrderItem(
        StorefrontTranslators.presetToConfigureCmd(
          ConfigurationId.unsafe("cfg-quick-1"),
          bcCat.id,
          bcCat.presets.find(_.id == PresetId.unsafe("preset-bc-basic")).getOrElse(bcCat.presets.head)
        ),
        Currency.CZK
      )
      _ <- s("configureAndQuote")(sf.configureAndQuote(quick.cmd, Currency.CZK, sessionToken = Some(tok)))
      _ <- s("quotePriceMatrix")(
        sf.quotePriceMatrix(flyersCmd(250), PriceMatrixTiers.forAnchor(250), Currency.EUR, Some(tok))
      )
      _ <- s("getCheckoutOptions")(sf.getCheckoutOptions(tok, CheckoutSource.QuickSingleLine(quick), Currency.CZK))
      pickup = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId)
      _ <- s("submitCheckout")(
        sf.submitCheckout(
          tok,
          SubmitCheckoutCmd(
            source = CheckoutSource.QuickSingleLine(quick),
            customer = snap,
            billingAddress = customer.billingAddress,
            deliveryChoice = pickup,
            paymentMethod = PaymentMethod.InvoiceOnAccount,
            promoCode = Some("ONEUSE")
          )
        )
      )
      fromCart = SubmitCheckoutCmd(
        source = CheckoutSource.FromCart,
        customer = snap,
        billingAddress = customer.billingAddress,
        deliveryChoice = pickup,
        paymentMethod = PaymentMethod.InvoiceOnAccount,
        promoCode = Some("ONEUSE")
      )
      _      <- sE("submitCheckout")(sf.submitCheckout(tok, fromCart))
      placed <- s("submitCheckout")(sf.submitCheckout(tok, fromCart.copy(promoCode = None)))
      _      <- s("listMyOrders")(sf.listMyOrders(tok))
      deliv1 = Address(nes("Křižíkova 10"), nes("Praha"), nes("18600"), nes("CZ"))
      deliv2 = Address(nes("Masarykova 5"), nes("Brno"), nes("60200"), nes("CZ"))
      _ <- s("updateMyAddresses")(
        sf.updateMyAddresses(
          tok,
          customer.billingAddress.copy(street = nes("Na Příkopě 22")),
          List(deliv1, deliv2),
          Some(1)
        )
      )
      mine = OrderAccess.Mine(placed.order.id)
      _ <- s("getOrder")(sf.getOrder(tok, mine))
      _ <- s("getOrderPaymentInstructions")(sf.getOrderPaymentInstructions(tok, mine))
      seeded = OrderAccess.Mine(OrderId.unsafe("ord-seed-0902"))
      _    <- s("getOrder")(sf.getOrder(tok, seeded))
      _    <- s("getOrderPaymentInstructions")(sf.getOrderPaymentInstructions(tok, seeded))
      arts <- s("listOrderArtworks")(sf.listOrderArtworks(tok, seeded))
      _    <- ZIO.foreachDiscard(arts.headOption) { art =>
        pdfPayload(tok, "printshoppro-a5-flyers-cmyk-v2.pdf", None).flatMap(p =>
          sE("reuploadOrderArtwork")(sf.reuploadOrderArtwork(tok, seeded, art.id, p))
        )
      }
      _ <- s("updateOrderLineProductionNote")(
        sf.updateOrderLineProductionNote(tok, mine, placed.order.lines.head.lineId, Some("Cut tight to trim"))
      )
      linePayload <- pdfPayload(tok, "line1-artwork.pdf", Some(1))
      _ <- s("uploadOrderLineArtwork")(sf.uploadOrderLineArtwork(tok, mine, 0, ComponentKey.Main, linePayload))
      _ <- sE("getOrder")(sf.getOrder(tok, OrderAccess.Mine(OrderId.unsafe("ord-seed-0901"))))
      _ <- sE("updateMyAddresses")(
        sf.updateMyAddresses(SessionToken.unsafe("no-such-session-token"), pragueAddress, Nil, None)
      )
    yield ()

  /** Staged uploads, drafts, ownership and refused files. Returns the draft's PDF and SVG stored files. */
  private def uploadsAndDrafts: ZIO[Any, Any, (Option[StoredFile], Option[StoredFile])] =
    for
      owner    <- sU("startSession")(sf.startSession).map(_.token)
      thief    <- sU("startSession")(sf.startSession).map(_.token)
      original <- sfStage(owner, name = "flyers-draft-press.pdf")
      preview  <- sfStage(owner, ScenarioFiles.svg, UploadPurpose.Preview, "preview.svg")
      draft    <- s("uploadDraftArtwork")(
        sf.uploadDraftArtwork(
          owner,
          ComponentKey.Main,
          Dimension2D.A5,
          Some(2),
          ArtworkUploadPayload(
            FileUpload(original, Some(preview)),
            colorSpace = ColorSpace.CMYK,
            pageCount = Some(2),
            trimSizeOverride = Some(Dimension2D.A5)
          )
        )
      )
      svgOnly <- sfStage(owner, ScenarioFiles.svg, UploadPurpose.Original, "proof.svg")
      proof   <- s("uploadDraftArtwork")(
        sf.uploadDraftArtwork(
          owner,
          ComponentKey.Main,
          Dimension2D.A5,
          Some(2),
          ArtworkUploadPayload(FileUpload(svgOnly))
        )
      )
      _ <- sE("uploadDraftArtwork")(
        sf.uploadDraftArtwork(
          thief,
          ComponentKey.Main,
          Dimension2D.A5,
          Some(2),
          ArtworkUploadPayload(FileUpload(svgOnly))
        )
      )
      _ <- sE("deleteDraftArtwork")(sf.deleteDraftArtwork(thief, draft.id))
      _ <- sE("addConfiguredProductToCart")(
        sf.addConfiguredProductToCart(
          thief,
          flyersCmd(500),
          Currency.CZK,
          artworkIds = Map(ComponentKey.Main -> draft.id)
        )
      )
      _ <- s("addConfiguredProductToCart")(
        sf.addConfiguredProductToCart(
          owner,
          flyersCmd(500),
          Currency.CZK,
          artworkIds = Map(ComponentKey.Main -> draft.id)
        )
      )
      // refused uploads: wrong format, fewer bytes than announced, over the limit, part of someone else's upload
      htmlTicket <- s("beginUpload")(
        sf.beginUpload(owner, UploadPurpose.Original, nes("page.pdf"), size(ScenarioFiles.html))
      )
      _ <- sE("receiveUpload")(
        sf.receiveUpload(owner, htmlTicket.id, PartNumber.First, BlobStorage.streamOf(ScenarioFiles.html))
      )
      shortTicket <- s("beginUpload")(
        sf.beginUpload(
          owner,
          UploadPurpose.Original,
          nes("short.pdf"),
          ByteSize.fromBytes(ScenarioFiles.smallPdf.length + 10L)
        )
      )
      _ <- sE("receiveUpload")(
        sf.receiveUpload(owner, shortTicket.id, PartNumber.First, BlobStorage.streamOf(ScenarioFiles.smallPdf))
      )
      _ <- sE("receiveUpload")(
        sf.receiveUpload(thief, shortTicket.id, PartNumber.First, BlobStorage.streamOf(ScenarioFiles.smallPdf))
      )
      _ <- sE("beginUpload")(
        sf.beginUpload(
          owner,
          UploadPurpose.Original,
          nes("huge.pdf"),
          ArtworkStoragePolicy.default.standard.maxFileBytes + 1.bytes
        )
      )
      _ <- sE("beginUpload")(
        sf.beginUpload(
          owner,
          UploadPurpose.Preview,
          nes("huge.png"),
          ArtworkStoragePolicy.default.maxPreviewBytes + 1.bytes
        )
      )
      _ <- sE("uploadDraftArtwork")(
        sf.uploadDraftArtwork(
          owner,
          ComponentKey.Main,
          Dimension2D.A5,
          Some(2),
          ArtworkUploadPayload(FileUpload(htmlTicket.id))
        )
      )
      _ <- s("deleteDraftArtwork")(sf.deleteDraftArtwork(owner, proof.id))
    yield (Some(draft.latestRevision.file.original), draft.latestRevision.file.preview)

  /** A guest order opened by its link from another session; revisions after prepress asked; linking to an account. */
  private def guestOrderLink(adminTok: SessionToken): ZIO[Any, Any, Option[OrderAccessKey]] =
    for
      checkoutTok <- sU("startSession")(sf.startSession).map(_.token)
      confirm     <- s("submitCheckout")(
        sf.submitCheckout(
          checkoutTok,
          quickCheckout(
            QuickOrderItem(flyersCmd(500), Currency.CZK, productionNote = Some("Matte look")),
            guestCustomer.copy(email = EmailAddress.unsafe("guest.link@example.com"))
          )
        )
      )
      key  = confirm.order.accessKey.get
      link = OrderAccess.Link(key)
      tok     <- sU("startSession")(sf.startSession).map(_.token)
      opened  <- s("getOrder")(sf.getOrder(tok, link))
      _       <- s("getOrderPaymentInstructions")(sf.getOrderPaymentInstructions(tok, link))
      payload <- pdfPayload(tok, "guest-flyer.pdf")
      art     <- s("uploadOrderLineArtwork")(sf.uploadOrderLineArtwork(tok, link, 0, ComponentKey.Main, payload))
      _       <- s("updateOrderLineProductionNote")(
        sf.updateOrderLineProductionNote(tok, link, opened.lines.head.lineId, Some("Matte look please"))
      )
      _    <- s("listOrderArtworks")(sf.listOrderArtworks(tok, link))
      _    <- sE("getOrder")(sf.getOrder(tok, OrderAccess.Link(OrderAccessKey.unsafe("not-the-right-order-key"))))
      _    <- sE("getOrder")(sf.getOrder(tok, OrderAccess.Mine(confirm.order.id)))
      _    <- b("acceptOrder")(bo.acceptOrder(adminTok, confirm.order.id, None))
      late <- pdfPayload(tok, "late.pdf")
      _    <- sE("uploadOrderLineArtwork")(sf.uploadOrderLineArtwork(tok, link, 0, ComponentKey.Main, late))
      _    <- sE("updateOrderLineProductionNote")(
        sf.updateOrderLineProductionNote(tok, link, opened.lines.head.lineId, Some("Too late"))
      )
      _     <- b("requestArtworkChanges")(bo.requestArtworkChanges(adminTok, art.id, nes("Please add 3 mm bleed")))
      fixed <- pdfPayload(tok, "guest-flyer-v2.pdf")
      _     <- s("reuploadOrderArtwork")(sf.reuploadOrderArtwork(tok, link, art.id, fixed))
      // A second guest order, linked to Jan's account
      other <- s("submitCheckout")(
        sf.submitCheckout(
          checkoutTok,
          quickCheckout(
            QuickOrderItem(flyersCmd(250), Currency.CZK),
            guestCustomer.copy(email = EmailAddress.unsafe("guest.claim@example.com"))
          )
        )
      )
      otherKey = other.order.accessKey.get
      _      <- sE("linkGuestOrderToAccount")(sf.linkGuestOrderToAccount(checkoutTok, otherKey))
      g      <- sU("startSession")(sf.startSession).map(_.token)
      signed <- s("loginWithPassword")(sf.loginWithPassword(g, janEmail, custPass))
      _      <- s("linkGuestOrderToAccount")(sf.linkGuestOrderToAccount(signed.session.token, otherKey))
      _      <- sE("linkGuestOrderToAccount")(sf.linkGuestOrderToAccount(signed.session.token, otherKey))
    yield Some(key)

  /** Design Studio sync, private photo assets, checkout snapshot, manufacturing PDFs. */
  private def designsAndProduction(
      adminTok: SessionToken
  ): ZIO[Any, Any, (Option[DesignAssetRecord], Option[ProductionOutput])] =
    val sha        = Sha256.digest(ScenarioFiles.png)
    val assetId    = DesignAssetRecord.idForSha256(sha)
    val stickerDoc = DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.Sticker)
    val imgLocal   = ImageAsset(
      assetId,
      "logo.png",
      "image/png",
      1000,
      1000,
      ScenarioFiles.png.length.toLong,
      Some(sha.value),
      AssetStorage.DeviceOnly
    )
    val elId     = DesignIds.freshElementId(stickerDoc)
    val docLocal = DesignOps.addElement(
      DesignOps.addAsset(stickerDoc, imgLocal),
      stickerDoc.pages.head.id,
      DesignElement(elId, Placement(10, 10, 60, 60), ElementContent.Image(Some(assetId)))
    )
    val designId = DesignId.unsafe("design-e2e-sticker")
    for
      guest   <- sU("startSession")(sf.startSession).map(_.token)
      created <- s("createDesign")(sf.createDesign(guest, designId, "Die-Cut Logo Sticker", docLocal))
      _       <- s("createDesign")(
        sf.createDesign(
          guest,
          DesignId.unsafe("design-e2e-calendar"),
          "Wall calendar",
          DesignTemplates.blank(TemplateContext(Language.Cs, 2027), DesignProductKind.values.last)
        )
      )
      upload <- sfStage(guest, ScenarioFiles.png, UploadPurpose.DesignAsset, "logo.png")
      asset  <- s("registerDesignAsset")(sf.registerDesignAsset(guest, upload, 1000, 1000))
      _      <- s("checkDesignAssets")(sf.checkDesignAssets(guest, List(sha, Sha256.digest(ScenarioFiles.svg))))
      _      <- s("listMyDesigns")(sf.listMyDesigns(guest))
      // sign in: the guest's designs & assets move to the customer
      signed <- s("loginWithPassword")(sf.loginWithPassword(guest, janEmail, custPass))
      tok = signed.session.token
      _ <- s("listMyDesigns")(sf.listMyDesigns(tok))
      _ <- s("getDesign")(sf.getDesign(tok, designId))
      _ <- sE("getDesign")(sf.getDesign(tok, DesignId.unsafe("design-missing")))
      _ <- s("openDesignAsset")(sf.openDesignAsset(tok, asset.id))
      _ <- s("renameDesign")(sf.renameDesign(tok, DesignId.unsafe("design-e2e-calendar"), "Calendar 2027"))
      _ <- s("duplicateDesign")(sf.duplicateDesign(tok, DesignId.unsafe("design-e2e-calendar"), "Calendar copy"))
      _ <- s("deleteDesign")(sf.deleteDesign(tok, DesignId.unsafe("design-e2e-calendar")))
      _ <- sE("saveDesign")(sf.saveDesign(tok, designId, created.revision + 7, "Stale", docLocal))
      // the Design Studio preview as the draft artwork
      proofUpload <- sfStage(tok, ScenarioFiles.png, UploadPurpose.Original, "sticker-preview.png")
      draft       <- s("uploadDraftArtwork")(
        sf.uploadDraftArtwork(
          tok,
          ComponentKey.Main,
          Dimension2D(PositiveMm.unsafe(80), PositiveMm.unsafe(80)),
          None,
          ArtworkUploadPayload(
            FileUpload(proofUpload, None),
            bleedMm = 2,
            colorSpace = ColorSpace.RGB,
            pageCount = Some(1),
            designId = Some(designId)
          )
        )
      )
      catalog <- sU("getCatalog")(sf.getCatalog)
      stickers = catalog.categories(SampleCatalog.stickersId)
      preset   = stickers.presets.head
      item     = QuickOrderItem(
        StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-e2e-stk"), stickers.id, preset),
        Currency.CZK,
        artworkIds = Map(ComponentKey.Main -> draft.id)
      )
      checkout = SubmitCheckoutCmd(
        source = CheckoutSource.QuickSingleLine(item),
        customer = StorefrontTranslators.toOrderCustomerSnapshot(signed.session.customer.get),
        billingAddress = pragueAddress,
        deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
        paymentMethod = PaymentMethod.BankTransferQR
      )
      _      <- sE("submitCheckout")(sf.submitCheckout(tok, checkout)) // photo still only on the device
      latest <- s("getDesign")(sf.getDesign(tok, designId))
      _      <- s("saveDesign")(
        sf.saveDesign(
          tok,
          designId,
          latest.revision,
          "Die-Cut Logo Sticker",
          docLocal.copy(assets = Vector(imgLocal.copy(storage = AssetStorage.Uploaded(asset.storageKey.value))))
        )
      )
      placed <- s("submitCheckout")(sf.submitCheckout(tok, checkout))
      orderId = placed.order.id
      // backoffice: snapshot, queued default output, processing, generation, downloads
      _     <- b("listProductionProfiles")(bo.listProductionProfiles(adminTok))
      snaps <- b("listOrderDesignSnapshots")(bo.listOrderDesignSnapshots(adminTok, orderId))
      _     <- b("listOrderProductionOutputs")(bo.listOrderProductionOutputs(adminTok, orderId))
      _     <- processQueued
      _     <- b("listOrderProductionOutputs")(bo.listOrderProductionOutputs(adminTok, orderId))
      out   <- ZIO.foreach(snaps.headOption)(snap =>
        b("generateProductionPdf")(
          bo.generateProductionPdf(adminTok, orderId, snap.id, ProductionProfiles.SummaGoSignSplit.id)
        )
      )
      _ <- ZIO.foreachDiscard(out)(o =>
        b("downloadProductionFile")(bo.downloadProductionFile(adminTok, o.id, ProductionFileRole.Print))
      )
      _ <- ZIO.foreachDiscard(out)(o =>
        bE("downloadProductionFile")(bo.downloadProductionFile(adminTok, o.id, ProductionFileRole.Combined))
      )
      _ <- ZIO.foreachDiscard(snaps.headOption)(snap =>
        bE("generateProductionPdf")(
          bo.generateProductionPdf(adminTok, orderId, snap.id, ProductionProfileId.unsafe("no-such-profile"))
        )
      )
      _ <- s("deleteDesign")(sf.deleteDesign(tok, designId)) // submitted: archived, not deleted
    yield (Some(asset), out)

  private def staffAuth(custTok: SessionToken): ZIO[Any, Any, Unit] =
    for
      _    <- bE("getDashboardSummary")(bo.getDashboardSummary(custTok))
      _    <- bE("loginStaff")(bo.loginStaff(janEmail, custPass))
      _    <- bE("loginStaff")(bo.loginStaff(adminEmail, nes("wrong-password")))
      _    <- bE("getDashboardSummary")(bo.getDashboardSummary(SessionToken.unsafe("non-existent-token")))
      prep <- b("loginStaff")(bo.loginStaff(prepEmail, staffPass))
      _    <- b("validateStaffSession")(bo.validateStaffSession(prep.session.token))
      _    <- b("getDashboardSummary")(bo.getDashboardSummary(prep.session.token))
      _    <- bE("acceptOrder")(bo.acceptOrder(prep.session.token, OrderId.unsafe("ord-seed-0901"), None))
      _    <- bE("deleteMaterial")(bo.deleteMaterial(prep.session.token, MaterialId.unsafe("non-existent")))
      _    <- b("addOrderInternalNote")(
        bo.addOrderInternalNote(prep.session.token, OrderId.unsafe("ord-seed-0901"), nes("Checked fonts"))
      )
      _ <- b("logoutStaff")(bo.logoutStaff(prep.session.token))
      _ <- bE("validateStaffSession")(bo.validateStaffSession(prep.session.token))
    yield ()

  /** A fresh guest order through the whole manual lifecycle; another one cancelled; seeded-order edits. */
  private def orderIntake(tok: SessionToken): ZIO[Any, Any, Unit] =
    for
      catalog <- sU("getCatalog")(sf.getCatalog)
      bcCat = catalog.categories(SampleCatalog.businessCardsId)
      item  = QuickOrderItem(
        StorefrontTranslators
          .presetToConfigureCmd(ConfigurationId.unsafe("cfg-e2e-intake"), bcCat.id, bcCat.presets.head),
        Currency.CZK
      )
      guest <- sU("startSession")(sf.startSession).map(_.token)
      tereza = guestCustomer.copy(fullName = nes("Tereza Horáková"), email = EmailAddress.unsafe("tereza@example.cz"))
      confirm <- s("submitCheckout")(
        sf.submitCheckout(guest, quickCheckout(item, tereza).copy(customerNote = Some("Call when ready")))
      )
      orderId = confirm.order.id
      _ <- b("getDashboardSummary")(bo.getDashboardSummary(tok))
      _ <- b("listOrders")(bo.listOrders(tok))
      _ <- b("listOrders")(bo.listOrders(tok, OrderFilter(query = Some("Tereza"))))
      _ <- b("listOrders")(
        bo.listOrders(
          tok,
          OrderFilter(
            statuses = Set(OrderStatusKind.AwaitingPayment, OrderStatusKind.Confirmed),
            paymentStatus = Some(PaymentStatus.Pending)
          )
        )
      )
      _ <- b("listOrders")(bo.listOrders(tok, OrderFilter(customerId = Some(SampleCustomers.printShopProId))))
      _ <- b("getOrder")(bo.getOrder(tok, orderId))
      _ <- bE("getOrder")(bo.getOrder(tok, OrderId.unsafe("ord-does-not-exist")))
      _ <- b("acceptOrder")(bo.acceptOrder(tok, orderId, Some(nes("Artwork OK"))))
      _ <- b("confirmOrderPayment")(bo.confirmOrderPayment(tok, orderId, Some(nes("TX-5501"))))
      _ <- b("putOrderOnHold")(bo.putOrderOnHold(tok, orderId, nes("Confirming paper finish")))
      _ <- b("resumeOrderFromHold")(bo.resumeOrderFromHold(tok, orderId, Some(nes("Customer confirmed silk"))))
      _ <- b("advanceOrderStage")(bo.advanceOrderStage(tok, orderId, OrderStatus.InProduction, None))
      _ <- b("advanceOrderStage")(bo.advanceOrderStage(tok, orderId, OrderStatus.ReadyForDispatch, None))
      _ <- b("advanceOrderStage")(bo.advanceOrderStage(tok, orderId, OrderStatus.Dispatched, None))
      _ <- b("advanceOrderStage")(bo.advanceOrderStage(tok, orderId, OrderStatus.Completed, Some(nes("Picked up"))))
      _ <- bE("advanceOrderStage")(bo.advanceOrderStage(tok, orderId, OrderStatus.InProduction, None))
      _ <- b("addOrderInternalNote")(bo.addOrderInternalNote(tok, orderId, nes("Customer happy")))
      // another order, cancelled
      other <- s("submitCheckout")(sf.submitCheckout(guest, quickCheckout(item, tereza)))
      _     <- b("cancelOrder")(bo.cancelOrder(tok, other.order.id, nes("Duplicate order")))
      _     <- bE("acceptOrder")(bo.acceptOrder(tok, other.order.id, None))
      // seeded order: payment toggles, line edit
      seeded = OrderId.unsafe("ord-seed-0902")
      ord2 <- b("getOrder")(bo.getOrder(tok, seeded))
      _    <- b("markOrderPaymentStatus")(
        bo.markOrderPaymentStatus(tok, seeded, PaymentStatus.Confirmed, Some(nes("Manual bank match")))
      )
      _ <- b("markOrderPaymentStatus")(
        bo.markOrderPaymentStatus(tok, seeded, PaymentStatus.Pending, Some(nes("Reverted")))
      )
      _ <- b("editOrderLine")(
        bo.editOrderLine(
          tok,
          EditOrderLineCmd(
            orderId = seeded,
            lineId = ord2.lines.head.lineId,
            copies = Some(Quantity.unsafe(2)),
            speed = Some(ManufacturingSpeed.Economy),
            specNote = Some(Some("Use Pantone 286C match"))
          )
        )
      )
      _ <- b("editOrderLine")(
        bo.editOrderLine(
          tok,
          EditOrderLineCmd(orderId = seeded, lineId = ord2.lines.head.lineId, specNote = Some(None))
        )
      )
      _ <- bE("editOrderLine")(
        bo.editOrderLine(tok, EditOrderLineCmd(orderId = seeded, lineId = OrderLineId.unsafe("line-missing")))
      )
    yield ()

  private def artworkReview(tok: SessionToken): ZIO[Any, Any, Unit] =
    val ord1 = OrderId.unsafe("ord-seed-0901")
    val ord2 = OrderId.unsafe("ord-seed-0902")
    val ord3 = OrderId.unsafe("ord-seed-0903")
    for
      arts1 <- b("listOrderArtwork")(bo.listOrderArtwork(tok, ord1))
      arts2 <- b("listOrderArtwork")(bo.listOrderArtwork(tok, ord2))
      arts3 <- b("listOrderArtwork")(bo.listOrderArtwork(tok, ord3))
      _     <- ZIO.foreachDiscard(arts1.headOption)(a => bE("approveArtwork")(bo.approveArtwork(tok, a.id)))
      _     <- ZIO.foreachDiscard(arts1.headOption)(a =>
        b("approveArtwork")(bo.approveArtwork(tok, a.id, overrideFailures = true))
      )
      _ <- ZIO.foreachDiscard(arts3.headOption)(a =>
        bE("rejectArtwork")(bo.rejectArtwork(tok, a.id, nes("Corrupted PDF")))
      )
      _ <- ZIO.foreachDiscard(arts2.headOption) { a =>
        for
          _        <- b("requestArtworkChanges")(bo.requestArtworkChanges(tok, a.id, nes("Please outline fonts")))
          fixedPdf <- boStage(tok, name = "prepress-fixed-v3.pdf")
          fixedSvg <- boStage(tok, ScenarioFiles.svg, UploadPurpose.Preview, "preview.svg")
          _        <- b("uploadStaffArtworkRevision")(
            bo.uploadStaffArtworkRevision(
              tok,
              ord2,
              a.id,
              StaffArtworkUploadPayload(
                FileUpload(fixedPdf, Some(fixedSvg)),
                pageCount = Some(a.latestRevision.extractedSpecs.pageCount)
              )
            )
          )
          _     <- b("rerunArtworkPreflight")(bo.rerunArtworkPreflight(tok, ord2, a.id))
          cover <- boStage(tok, name = "cover-spot-uv.pdf")
          _     <- b("uploadStaffOrderLineArtwork")(
            bo.uploadStaffOrderLineArtwork(
              tok,
              ord2,
              0,
              ComponentKey.Cover,
              StaffArtworkUploadPayload(FileUpload(cover), pageCount = Some(2))
            )
          )
          other   <- b("loginStaff")(bo.loginStaff(prepEmail, staffPass))
          foreign <- boStage(other.session.token)
          _       <- bE("uploadStaffArtworkRevision")(
            bo.uploadStaffArtworkRevision(tok, ord2, a.id, StaffArtworkUploadPayload(FileUpload(foreign)))
          )
          rejected <- boStage(tok, name = "to-reject.pdf")
          _        <- b("uploadStaffOrderLineArtwork")(
            bo.uploadStaffOrderLineArtwork(
              tok,
              ord1,
              0,
              ComponentKey.Cover,
              StaffArtworkUploadPayload(FileUpload(rejected))
            )
          ).either.flatMap {
            case Right(view) => b("rejectArtwork")(bo.rejectArtwork(tok, view.id, nes("Wrong file"))).either.unit
            case Left(_)     => ZIO.unit
          }
        yield ()
      }
      _ <- bE("approveArtwork")(bo.approveArtwork(tok, ArtworkId.unsafe("art-missing")))
    yield ()

  private def catalogAdmin: ZIO[Any, Any, Unit] =
    for
      mgr <- b("loginStaff")(bo.loginStaff(managerEmail, staffPass))
      tok = mgr.session.token
      catalog <- b("getCatalog")(bo.getCatalog(tok))
      ruleset <- b("getRuleset")(bo.getRuleset(tok))
      inUse = catalog.categories(SampleCatalog.flyersId).components.head.allowedMaterialIds.head
      _ <- bE("deleteMaterial")(bo.deleteMaterial(tok, inUse))
      newMat = catalog
        .materials(SampleCatalog.coatedGlossy170gsmId)
        .copy(
          id = MaterialId.unsafe("mat-bamboo-300"),
          name = LocalizedString("Bamboo Paper 300g", "Bambusový papír 300g")
        )
      _ <- b("upsertMaterial")(bo.upsertMaterial(tok, newMat))
      _ <- b("deleteMaterial")(bo.deleteMaterial(tok, newMat.id))
      newCat = catalog
        .categories(SampleCatalog.flyersId)
        .copy(
          id = CategoryId.unsafe("cat-flyers-copy"),
          name = LocalizedString("Flyers (copy)", "Letáky (kopie)")
        )
      _ <- b("upsertCategory")(bo.upsertCategory(tok, newCat))
      listing = catalog.showcases.get(SampleCatalog.flyersId).orElse(catalog.showcases.values.headOption)
      _ <- ZIO.foreachDiscard(listing)(l =>
        b("upsertShowcaseListing")(bo.upsertShowcaseListing(tok, l.copy(categoryId = newCat.id, sortOrder = 99)))
      )
      _ <- b("deleteShowcaseListing")(bo.deleteShowcaseListing(tok, newCat.id))
      _ <- b("deleteCategory")(bo.deleteCategory(tok, newCat.id))
      _ <- bE("deleteCategory")(bo.deleteCategory(tok, newCat.id))
      newFinish = catalog.finishes(SampleCatalog.matteLaminationId).copy(id = FinishId.unsafe("fin-test-copy"))
      _ <- b("upsertFinish")(bo.upsertFinish(tok, newFinish))
      _ <- b("deleteFinish")(bo.deleteFinish(tok, newFinish.id))
      newMethod = catalog.printingMethods(SampleCatalog.digitalId).copy(id = PrintingMethodId.unsafe("pm-test-copy"))
      _ <- b("upsertPrintingMethod")(bo.upsertPrintingMethod(tok, newMethod))
      _ <- b("deletePrintingMethod")(bo.deletePrintingMethod(tok, newMethod.id))
      newRule = ruleset.rules.head.copy(id = RuleId.unsafe("rule-test-copy"))
      _ <- b("upsertRule")(bo.upsertRule(tok, newRule))
      _ <- b("deleteRule")(bo.deleteRule(tok, newRule.id))
      _ <- bE("deleteRule")(bo.deleteRule(tok, newRule.id))
    yield ()

  private def pricingAdmin: ZIO[Any, Any, Unit] =
    for
      mgr <- b("loginStaff")(bo.loginStaff(managerEmail, staffPass))
      tok = mgr.session.token
      pricelists <- b("listPricelists")(bo.listPricelists(tok))
      _          <- ZIO.foreachDiscard(pricelists.headOption)(p => b("savePricelist")(bo.savePricelist(tok, p)))
      _          <- b("listAgreements")(bo.listAgreements(tok))
      agreement = CustomerPriceAgreement(
        target = AgreementTarget.SpecificCustomer(SampleCustomers.localPrintId),
        currency = Currency.CZK,
        globalDiscount = Some(Percentage.unsafe(BigDecimal("7.5"))),
        categoryDiscounts = Map(SampleCatalog.flyersId -> Percentage.unsafe(BigDecimal(10)))
      )
      _ <- b("saveAgreement")(bo.saveAgreement(tok, agreement))
      _ <- b("deleteAgreement")(bo.deleteAgreement(tok, agreement.target, agreement.currency))
      _ <- bE("deleteAgreement")(bo.deleteAgreement(tok, agreement.target, Currency.GBP))
      _ <- b("listPromoCodes")(bo.listPromoCodes(tok))
      promo = PromoCode(
        id = DiscountCodeId.unsafe("promo-summer-26"),
        code = nes("SUMMER26"),
        benefit = PromoBenefit.PercentageOff(Percentage.unsafe(BigDecimal(15))),
        constraints = PromoConstraints(maxUses = Some(100), allowedSegments = Set(CustomerSegment.Business)),
        isActive = true
      )
      _       <- b("savePromoCode")(bo.savePromoCode(tok, promo))
      _       <- b("setPromoCodeActive")(bo.setPromoCodeActive(tok, promo.id, active = false))
      _       <- b("deletePromoCode")(bo.deletePromoCode(tok, promo.id))
      _       <- bE("setPromoCodeActive")(bo.setPromoCodeActive(tok, promo.id, active = true))
      sheets  <- b("listCostSheets")(bo.listCostSheets(tok))
      _       <- ZIO.foreachDiscard(sheets.headOption)(sh => b("saveCostSheet")(bo.saveCostSheet(tok, sh)))
      catalog <- b("getCatalog")(bo.getCatalog(tok))
      bcCat = catalog.categories(SampleCatalog.businessCardsId)
      _ <- b("simulateMargin")(
        bo.simulateMargin(tok, MarginSimulationCmd(bcCat.id, bcCat.presets.head.id, Quantity.unsafe(500), Currency.CZK))
      )
      _ <- b("simulateMargin")(
        bo.simulateMargin(
          tok,
          MarginSimulationCmd(
            bcCat.id,
            bcCat.presets.head.id,
            Quantity.unsafe(1000),
            Currency.CZK,
            ManufacturingSpeed.Express,
            customerTier = Some(CustomerTier.Gold),
            promoCode = Some("SAVE10")
          )
        )
      )
      _ <- bE("simulateMargin")(
        bo.simulateMargin(
          tok,
          MarginSimulationCmd(bcCat.id, PresetId.unsafe("preset-missing"), Quantity.unsafe(10), Currency.CZK)
        )
      )
    yield ()

  private def customerAdmin: ZIO[Any, Any, Unit] =
    for
      mgr <- b("loginStaff")(bo.loginStaff(managerEmail, staffPass))
      tok = mgr.session.token
      _ <- b("listCustomers")(bo.listCustomers(tok))
      _ <- b("listCustomers")(bo.listCustomers(tok, CustomerFilter(status = Some(CustomerStatus.PendingApproval))))
      _ <- b("listCustomers")(
        bo.listCustomers(tok, CustomerFilter(segment = Some(CustomerSegment.Agency), query = Some("design")))
      )
      detail <- b("getCustomerDetail")(bo.getCustomerDetail(tok, SampleCustomers.printShopProId))
      _      <- bE("getCustomerDetail")(bo.getCustomerDetail(tok, CustomerId.unsafe("cust-missing")))
      pend = SampleCustomers.pendingCoId
      _ <- b("approveCustomer")(bo.approveCustomer(tok, pend))
      _ <- bE("approveCustomer")(bo.approveCustomer(tok, pend))
      _ <- b("changeCustomerTier")(bo.changeCustomerTier(tok, pend, CustomerTier.Gold))
      _ <- b("grantCustomerPaymentTerms")(
        bo.grantCustomerPaymentTerms(tok, pend, PaymentTerms.NetInvoice(14, Price(Money("50000"), Currency.CZK)))
      )
      _ <- b("addCustomerNote")(bo.addCustomerNote(tok, pend, nes("Verified VAT registration")))
      psp   = detail.customer
      extra = ContactPerson(
        nes("Eva"),
        nes("Nováková"),
        EmailAddress.unsafe("eva@printshoppro.cz"),
        Some(nes("+420 777 111 222")),
        Some(nes("Billing Lead"))
      )
      _ <- b("updateCustomerProfile")(
        bo.updateCustomerProfile(
          tok,
          UpdateCustomerProfileCmd(
            id = psp.id,
            company = psp.company,
            contact = psp.contact,
            billingAddress = psp.billingAddress,
            tags = psp.tags + "reviewed",
            additionalContacts = Some(psp.additionalContacts :+ extra)
          )
        )
      )
      indiv <- b("registerCustomer")(
        bo.registerCustomer(
          tok,
          RegisterCustomerCmd(
            id = CustomerId.unsafe("cust-indiv-test"),
            segment = CustomerSegment.Individual,
            company = None,
            contact = ContactPerson(nes("Anna"), nes("Svobodová"), EmailAddress.unsafe("anna.indiv@example.cz")),
            billingAddress = pragueAddress
          )
        )
      )
      _ <- bE("registerCustomer")(
        bo.registerCustomer(
          tok,
          RegisterCustomerCmd(
            id = CustomerId.unsafe("cust-indiv-test"),
            segment = CustomerSegment.Individual,
            company = None,
            contact = ContactPerson(nes("Anna"), nes("Svobodová"), EmailAddress.unsafe("anna.indiv@example.cz")),
            billingAddress = pragueAddress
          )
        )
      )
      _ <- bE("updateCustomerProfile")(
        bo.updateCustomerProfile(
          tok,
          UpdateCustomerProfileCmd(
            id = indiv.id,
            company = None,
            contact = indiv.contact,
            billingAddress = indiv.billingAddress,
            tags = indiv.tags,
            additionalContacts = Some(List(extra))
          )
        )
      )
      _ <- bE("grantCustomerPaymentTerms")(
        bo.grantCustomerPaymentTerms(tok, indiv.id, PaymentTerms.NetInvoice(30, Price(Money("1000"), Currency.CZK)))
      )
      _ <- b("suspendCustomer")(bo.suspendCustomer(tok, SampleCustomers.startupHubId, nes("Unpaid invoices")))
      _ <- b("deactivateCustomer")(bo.deactivateCustomer(tok, SampleCustomers.adStudioId, nes("Closed business")))
      _ <- bE("suspendCustomer")(bo.suspendCustomer(tok, SampleCustomers.startupHubId, nes("Again")))
      _ <- b("lookupCompany")(bo.lookupCompany(tok, "28991125"))
      _ <- bE("lookupCompany")(bo.lookupCompany(tok, "87654334"))
    yield ()

  private def staffAndSettings: ZIO[Any, Any, Unit] =
    for
      admin <- b("loginStaff")(bo.loginStaff(adminEmail, staffPass))
      mgr   <- b("loginStaff")(bo.loginStaff(managerEmail, staffPass))
      tok = admin.session.token
      _ <- b("listStaffMembers")(bo.listStaffMembers(mgr.session.token))
      cmd = CreateStaffCmd(
        EmployeeId.unsafe("emp-10"),
        nes("Jana Novotná"),
        EmailAddress.unsafe("jana@printshop.cz"),
        Set(EmployeeRole.Operator),
        nes("newpass123")
      )
      _       <- bE("createStaffMember")(bo.createStaffMember(mgr.session.token, cmd))
      created <- b("createStaffMember")(bo.createStaffMember(tok, cmd))
      _       <- bE("createStaffMember")(bo.createStaffMember(tok, cmd))
      _       <- b("loginStaff")(bo.loginStaff(cmd.email, cmd.initialPassword))
      _       <- b("updateStaffRoles")(
        bo.updateStaffRoles(tok, created.employeeId, Set(EmployeeRole.Operator, EmployeeRole.Prepress))
      )
      _ <- b("resetStaffPassword")(bo.resetStaffPassword(tok, cmd.email, nes("changed123")))
      _ <- b("setStaffActive")(bo.setStaffActive(tok, created.employeeId, isActive = false))
      _ <- bE("loginStaff")(bo.loginStaff(cmd.email, nes("changed123")))
      _ <- b("setStaffActive")(bo.setStaffActive(tok, created.employeeId, isActive = true))
      _ <- bE("updateStaffRoles")(bo.updateStaffRoles(tok, EmployeeId.unsafe("emp-missing"), Set(EmployeeRole.Admin)))
      _ <- b("listStaffMembers")(bo.listStaffMembers(tok))
      // store delivery & bank settings
      settings <- b("getStoreDeliverySettings")(bo.getStoreDeliverySettings(tok))
      shop = ShopPickupLocation(
        id = DeliveryOptionId.unsafe("shop-plzen"),
        name = LocalizedString("Plzeň — Republic Square 2", "Plzeň — náměstí Republiky 2"),
        address = LocalizedString("Republic Square 2, 301 00 Plzeň", "náměstí Republiky 2, 301 00 Plzeň"),
        openingHours = Some(LocalizedString("Mon–Fri 9–17", "Po–Pá 9–17"))
      )
      _ <- b("upsertPickupLocation")(bo.upsertPickupLocation(tok, shop))
      _ <- b("deletePickupLocation")(bo.deletePickupLocation(tok, shop.id))
      _ <- bE("deletePickupLocation")(bo.deletePickupLocation(tok, shop.id))
      courier = settings.couriersByCurrency
        .get(Currency.CZK)
        .flatMap(_.headOption)
        .map(_.copy(id = DeliveryOptionId.unsafe("courier-test"), freeShippingThresholdNet = Some(Money("2500"))))
      _ <- ZIO.foreachDiscard(courier)(c => b("upsertCourierOption")(bo.upsertCourierOption(tok, c)))
      _ <- ZIO.foreachDiscard(courier)(c => b("deleteCourierOption")(bo.deleteCourierOption(tok, c.currency, c.id)))
      _ <- bE("deleteCourierOption")(bo.deleteCourierOption(tok, Currency.CZK, DeliveryOptionId.unsafe("courier-test")))
      _ <- b("upsertBankAccount")(
        bo.upsertBankAccount(
          tok,
          Currency.EUR,
          BankAccountConfig(nes("DE89370400440532013000"), Some(nes("COBADEFFXXX")), nes("MP PrintShop s.r.o."))
        )
      )
      _ <- b("getStoreDeliverySettings")(bo.getStoreDeliverySettings(tok))
    yield ()

  private def signOut: ZIO[Any, Any, Unit] =
    for
      g    <- sU("startSession")(sf.startSession).map(_.token)
      auth <- s("loginWithPassword")(sf.loginWithPassword(g, janEmail, custPass))
      out  <- sU("logout")(sf.logout(auth.session.token))
      _    <- sE("currentSession")(sf.currentSession(auth.session.token))
      _    <- s("getCart")(sf.getCart(out.token))
    yield ()
