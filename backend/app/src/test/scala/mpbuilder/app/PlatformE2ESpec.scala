package mpbuilder.app

import kyo.*
import kyo.test.*
import mpbuilder.app.http.{ApiHttpServer, HttpConfig}
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.httpclient.{HttpBackofficeFacade, HttpStorefrontFacade, HttpTransport}
import mpbuilder.identity.*
import mpbuilder.identity.sample.SampleIdentity
import mpbuilder.ordering.*
import mpbuilder.ordering.sample.SampleDeliveryCatalog
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.platform.db.DbConfig
import mpbuilder.shared.*
import mpbuilder.storefront.*

import java.net.URI
import java.net.http.{HttpClient as JHttpClient, HttpRequest as JHttpRequest, HttpResponse as JHttpResponse}
import java.nio.file.Files

/** End-to-end: Storefront → HTTP → Backoffice intake, exercised ONLY through the HTTP client adapters
  * against the real composition root (kyo-http server), in both `--storage=memory` and `--storage=postgres` modes.
  */
class PlatformE2ESpec extends Test[Any]:

  final case class Clients(sf: HttpStorefrontFacade, bo: HttpBackofficeFacade, baseUrl: String)

  final case class RawHttpResponse(status: Int, body: Array[Byte], headers: Map[String, String]):
    def header(name: String): Option[String] = headers.get(name.toLowerCase)

  /** Plain JDK client, independent of the code under test. */
  private def httpGetResponse(url: String)(using Frame): RawHttpResponse < Sync =
    Sync.defer {
      val res = JHttpClient
        .newHttpClient()
        .send(JHttpRequest.newBuilder(URI.create(url)).GET().build(), JHttpResponse.BodyHandlers.ofByteArray())
      val hdrs = res
        .headers()
        .map()
        .entrySet()
        .stream()
        .collect(
          java.util.stream.Collectors.toMap[java.util.Map.Entry[String, java.util.List[String]], String, String](
            _.getKey.toLowerCase,
            e => String.join(", ", e.getValue)
          )
        )
      import scala.jdk.CollectionConverters.*
      RawHttpResponse(res.statusCode(), res.body(), hdrs.asScala.toMap)
    }

  private def httpGet(url: String)(using Frame): (Int, Array[Byte], String) < Sync =
    httpGetResponse(url).map(r => (r.status, r.body, r.header("Content-Type").getOrElse("")))

  private def httpDeleteStatus(url: String, token: Option[SessionToken] = None)(using Frame): Int < Sync =
    Sync.defer {
      val b = JHttpRequest.newBuilder(URI.create(url)).DELETE()
      token.foreach(t => b.header("Authorization", s"Bearer ${t.value}"))
      JHttpClient
        .newHttpClient()
        .send(b.build(), JHttpResponse.BodyHandlers.discarding())
        .statusCode()
    }

  private def httpPostJsonStatus(url: String, token: SessionToken, jsonBody: String)(using Frame): Int < Sync =
    Sync.defer {
      val req = JHttpRequest
        .newBuilder(URI.create(url))
        .header("Authorization", s"Bearer ${token.value}")
        .header("Content-Type", "application/json")
        .POST(JHttpRequest.BodyPublishers.ofString(jsonBody))
        .build()
      JHttpClient.newHttpClient().send(req, JHttpResponse.BodyHandlers.discarding()).statusCode()
    }

  /** What a browser on another origin sends before a JSON POST carrying a bearer token. */
  private def corsPreflight(url: String)(using Frame): (Int, Option[String], Option[String]) < Sync =
    Sync.defer {
      val req = JHttpRequest
        .newBuilder(URI.create(url))
        .method("OPTIONS", JHttpRequest.BodyPublishers.noBody())
        .header("Origin", "http://localhost:3000")
        .header("Access-Control-Request-Method", "POST")
        .header("Access-Control-Request-Headers", "content-type,authorization")
        .build()
      val res             = JHttpClient.newHttpClient().send(req, JHttpResponse.BodyHandlers.discarding())
      def h(name: String) = Option(res.headers().firstValue(name).orElse(null))
      (res.statusCode(), h("Access-Control-Allow-Origin"), h("Access-Control-Allow-Headers"))
    }

  /** Boots the kyo-http server for a runtime on a random port (closed with the scope) and returns HTTP-backed facades. */
  def serve(rt: AppRuntime)(using Frame): Clients < (Async & Scope & Abort[Any]) =
    val handlers = ApiHttpServer.handlers(rt.storefront, rt.backoffice, rt.blobs, rt.storageLabel, rt.readiness())
    ApiHttpServer.start(handlers, HttpConfig(host = "127.0.0.1", port = 0)).map { server =>
      val base = s"http://127.0.0.1:${server.port}"
      Clients(
        new HttpStorefrontFacade(HttpTransport.default, base),
        new HttpBackofficeFacade(HttpTransport.default, base),
        base
      )
    }

  private val tinyPdf: Chunk[Byte] = Chunk.from("%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes("UTF-8"))
  private val adminEmail           = SampleIdentity.adminEmployeePrincipal.email
  private val prepressEmail        = SampleIdentity.prepressEmployeePrincipal.email
  private val staffPass            = SampleIdentity.demoEmployeePassword

  final case class Placed(orderId: OrderId, artworkKey: String, history: List[OrderStatusEvent])

  /** Full customer → staff flow over HTTP. */
  def storefrontToIntake(c: Clients, tag: String)(using AssertScope): Placed < (Async & Abort[Any]) =
    for
      // ── Storefront: catalog, quote, login, draft artwork with a real file payload
      cat <- c.sf.getCatalog
      bcCat = cat.categories(SampleCatalog.businessCardsId)
      cmd   = StorefrontTranslators.presetToConfigureCmd(
        ConfigurationId.unsafe(s"cfg-$tag"),
        bcCat.id,
        bcCat.presets.head
      )
      guest    <- c.sf.startSession
      quote    <- c.sf.configureAndQuote(cmd, Currency.CZK, ManufacturingSpeed.Standard, None, None, Language.En)
      badLogin <- c.sf
        .loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("wrong"))
        .either
      auth  <- c.sf.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
      me    <- c.sf.currentCustomer(auth.session.token)
      guest2 <- c.sf.startSession
      draft <- c.sf.uploadDraftArtwork(
        sessionToken = guest2.token,
        componentKey = cmd.components.head.key,
        expectedTrimSize = Dimension2D.unsafeMm(90, 50),
        expectedPageCount = Some(2),
        payload = ArtworkUploadPayload(
          fileName = NonEmptyString.unsafe("card front.pdf"),
          downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("application/pdf", tinyPdf))),
          pageCount = Some(2),
          trimSizeOverride = Some(Dimension2D.unsafeMm(90, 50))
        )
      )
      dlUrl = draft.latestRevision.file.downloadUrl.map(_.value).getOrElse("")
      blob <- httpGetResponse(c.baseUrl + dlUrl)
      // ── Checkout as guest
      item = QuickOrderItem(cmd, Currency.CZK, artworkIds = Map(cmd.components.head.key -> draft.id))
      confirm <- c.sf.submitCheckout(
        guest2.token,
        SubmitCheckoutCmd(
          source = CheckoutSource.QuickSingleLine(item),
          customer = OrderCustomerSnapshot(
            customerId = None,
            segment = CustomerSegment.Individual,
            fullName = NonEmptyString.unsafe(s"Tereza $tag"),
            email = EmailAddress.unsafe("tereza@example.cz")
          ),
          billingAddress = Address(
            NonEmptyString.unsafe("Spálená 12"),
            NonEmptyString.unsafe("Praha"),
            NonEmptyString.unsafe("11000"),
            NonEmptyString.unsafe("CZ")
          ),
          deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
          paymentMethod = PaymentMethod.BankTransferQR,
          customerNote = Some("Call when ready")
        )
      )
      orderId = confirm.order.id
      // ── Backoffice over HTTP: RBAC, intake, lifecycle, audit trail
      custAsStaff <- c.bo.getDashboardSummary(auth.session.token).either
      prepress    <- c.bo.loginStaff(prepressEmail, staffPass)
      denied      <- c.bo.acceptOrder(prepress.session.token, orderId, None).either
      admin       <- c.bo.loginStaff(adminEmail, staffPass)
      intake      <- c.bo.listOrders(admin.session.token, OrderFilter(query = Some(s"Tereza $tag")))
      accepted    <- c.bo.acceptOrder(admin.session.token, orderId, Some(NonEmptyString.unsafe("Artwork OK")))
      inProd      <- c.bo.advanceOrderStage(admin.session.token, orderId, OrderStatus.InProduction, None)
      noted       <- c.bo.addOrderInternalNote(admin.session.token, orderId, NonEmptyString.unsafe(s"note-$tag"))
      missing     <- c.bo.getOrder(admin.session.token, OrderId.unsafe("ord-does-not-exist")).either
    yield
      assert(quote.pricing.effectiveQuote.netTotal.value > BigDecimal(0))
      assert(badLogin.isLeft)
      assert(me.contact.email == EmailAddress.unsafe("jan@printshoppro.cz"))
      assert(dlUrl.startsWith("/api/v1/blobs/artwork/"))
      assert(draft.latestRevision.file.checksumSha256.map(_.value).contains(Sha256.hex(tinyPdf.toArray)))
      assert(draft.latestRevision.file.sizeBytes == tinyPdf.size.toLong)
      assert(blob.status == 200)
      assert(blob.body.toSeq == tinyPdf.toSeq)
      assert(blob.header("Content-Type").contains("application/pdf"))
      assert(blob.header("Content-Disposition").contains("inline"))
      assert(blob.header("X-Content-Type-Options").contains("nosniff"))
      assert(blob.header("Content-Security-Policy").isEmpty)
      assert(custAsStaff.left.exists(_.isInstanceOf[BackofficeError.NotAnEmployeeSession.type]))
      assert(denied.left.exists(_.isInstanceOf[BackofficeError.Forbidden]))
      assert(intake.exists(_.id == orderId))
      assert(accepted.status == OrderStatus.Accepted)
      assert(inProd.status == OrderStatus.InProduction)
      assert(noted.internalNotes.exists(_.text.value == s"note-$tag"))
      assert(missing.left.exists {
        case BackofficeError.OrderFailure(_: OrderError.OrderNotFound) => true
        case _                                                         => false
      })
      Placed(orderId, draft.latestRevision.file.storageKey.value, noted.statusHistory)

  private def tmpBlobDir = Files.createTempDirectory("e2e-blobs-")

  private def appCfg(storage: StorageMode, db: Option[DbConfig]) =
    AppConfig(storage, HttpConfig(), db, tmpBlobDir, "/api/v1/blobs", seed = true)

  "Platform E2E over HTTP" - {
    "memory mode: storefront checkout lands in backoffice intake (typed errors, RBAC, blobs)".timeout(5.minutes) in {
      for
        rt      <- AppRuntime.memory(appCfg(StorageMode.Memory, None))
        c       <- serve(rt)
        _       <- storefrontToIntake(c, "mem")
        openapi <- httpGet(s"${c.baseUrl}/openapi.json")
        docs    <- httpGet(s"${c.baseUrl}/docs")
        sfPre   <- corsPreflight(s"${c.baseUrl}/api/v1/storefront/builder/quote")
        boPre   <- corsPreflight(s"${c.baseUrl}/api/v1/admin/orders/search")
      yield
        assert(openapi._1 == 200)
        assert(new String(openapi._2).contains("/api/v1/admin/orders/search"))
        assert(docs._1 == 200)
        // browsers on another origin (static SPA on :3000) must get a 2xx preflight
        assert(sfPre._1 / 100 == 2)
        assert(sfPre._2.contains("*"))
        assert(sfPre._3.exists(_.toLowerCase.contains("authorization")))
        assert(boPre._1 / 100 == 2)
        assert(boPre._2.contains("*"))
    }

    "postgres mode: seeded DB serves the flow, and state survives a full server restart".timeout(5.minutes) in {
      for
        dbCfg <- PostgresTestSupport.freshDatabaseConfig
        cfg = appCfg(StorageMode.Postgres, Some(dbCfg))
        placed <- Scope.run {
          for
            rt     <- AppRuntime.postgres(cfg, dbCfg)
            c      <- serve(rt)
            placed <- storefrontToIntake(c, "pg")
          yield placed
        }
        // ── second boot against the same database & blob directory
        _ <- Scope.run {
          for
            rt    <- AppRuntime.postgres(cfg, dbCfg)
            c     <- serve(rt)
            admin <- c.bo.loginStaff(adminEmail, staffPass)
            order <- c.bo.getOrder(admin.session.token, placed.orderId)
            all   <- c.bo.listOrders(admin.session.token, OrderFilter())
            blob  <- httpGet(s"${c.baseUrl}/api/v1/blobs/${placed.artworkKey}")
            ready <- httpGet(s"${c.baseUrl}/readyz")
          yield
            assert(order.status == OrderStatus.InProduction)
            assert(order.statusHistory == placed.history) // immutable audit trail restored exactly
            assert(
              placed.history.map(_.to.kind).takeRight(2) == List(OrderStatusKind.Accepted, OrderStatusKind.InProduction)
            )
            assert(order.internalNotes.exists(_.text.value == "note-pg"))
            assert(all.size == 5) // 4 seeded demo orders + the new one (seeder did not run twice)
            assert(blob._1 == 200)
            assert(ready._1 == 200)
        }
      yield ()
    }

    "blob route re-detects format and serves PDF, PNG, and SVG with safe security headers".timeout(2.minutes) in {
      val tinyPng = Chunk.from(
        java.util.Base64.getDecoder
          .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=")
      )
      val tinySvg = Chunk.from(
        """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10"/></svg>"""
          .getBytes("UTF-8")
      )
      for
        rt  <- AppRuntime.memory(appCfg(StorageMode.Memory, None))
        c   <- serve(rt)
        cat <- c.sf.getCatalog
        guest <- c.sf.startSession
        bcCat   = cat.categories(SampleCatalog.businessCardsId)
        compKey = StorefrontTranslators
          .presetToConfigureCmd(ConfigurationId.unsafe("cfg-hdr"), bcCat.id, bcCat.presets.head)
          .components
          .head
          .key
        pdfDraft <- c.sf.uploadDraftArtwork(
          guest.token,
          compKey,
          Dimension2D.unsafeMm(90, 50),
          None,
          ArtworkUploadPayload(
            fileName = NonEmptyString.unsafe("safe.pdf"),
            downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("application/pdf", tinyPdf)))
          )
        )
        pngDraft <- c.sf.uploadDraftArtwork(
          guest.token,
          compKey,
          Dimension2D.unsafeMm(90, 50),
          None,
          ArtworkUploadPayload(
            fileName = NonEmptyString.unsafe("preview.png"),
            downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("image/png", tinyPng)))
          )
        )
        svgDraft <- c.sf.uploadDraftArtwork(
          guest.token,
          compKey,
          Dimension2D.unsafeMm(90, 50),
          None,
          ArtworkUploadPayload(
            fileName = NonEmptyString.unsafe("logo.svg"),
            downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("image/svg+xml", tinySvg)))
          )
        )
        pdfResp <- httpGetResponse(c.baseUrl + pdfDraft.latestRevision.file.downloadUrl.get.value)
        pngResp <- httpGetResponse(c.baseUrl + pngDraft.latestRevision.file.downloadUrl.get.value)
        svgResp <- httpGetResponse(c.baseUrl + svgDraft.latestRevision.file.downloadUrl.get.value)
        _       <- rt.blobs.put("custom/spoofed.html", tinyPng, "text/html")
        spoof   <- httpGetResponse(s"${c.baseUrl}/api/v1/blobs/custom/spoofed.html")
      yield {
        assert(pdfResp.status == 200)
        assert(pdfResp.header("Content-Type").contains("application/pdf"))
        assert(pdfResp.header("Content-Disposition").contains("inline"))
        assert(pdfResp.header("X-Content-Type-Options").contains("nosniff"))
        assert(pdfResp.header("Content-Security-Policy").isEmpty)

        assert(pngResp.status == 200)
        assert(pngResp.header("Content-Type").contains("image/png"))
        assert(pngResp.header("Content-Disposition").contains("inline"))
        assert(pngResp.header("X-Content-Type-Options").contains("nosniff"))
        assert(pngResp.header("Content-Security-Policy").contains("default-src 'none'; sandbox"))

        assert(svgResp.status == 200)
        assert(svgResp.header("Content-Type").contains("image/svg+xml"))
        assert(svgResp.header("Content-Disposition").exists(_.startsWith("attachment; filename=\"r1-logo.svg\"")))
        assert(svgResp.header("X-Content-Type-Options").contains("nosniff"))
        assert(svgResp.header("Content-Security-Policy").contains("default-src 'none'; sandbox"))

        assert(spoof.status == 200)
        assert(spoof.header("Content-Type").contains("image/png"))
        assert(spoof.header("Content-Disposition").contains("inline"))
        assert(spoof.header("X-Content-Type-Options").contains("nosniff"))
        assert(spoof.header("Content-Security-Policy").contains("default-src 'none'; sandbox"))
      }
    }

    "storefront session lifecycle over HTTP: guest -> unauth/staff guards -> customer upgrade carries draft -> logout issues fresh guest".timeout(2.minutes) in {
      for
        rt     <- AppRuntime.memory(appCfg(StorageMode.Memory, None))
        c      <- serve(rt)
        cat    <- c.sf.getCatalog
        bcCat   = cat.categories(SampleCatalog.businessCardsId)
        cmd     = StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-http-sess"), bcCat.id, bcCat.presets.head)
        guest  <- c.sf.startSession
        gSess  <- c.sf.currentSession(guest.token)
        draft  <- c.sf.uploadDraftArtwork(
                    guest.token,
                    cmd.components.head.key,
                    Dimension2D.unsafeMm(90, 50),
                    Some(2),
                    ArtworkUploadPayload(
                      fileName = NonEmptyString.unsafe("guest-http.pdf"),
                      downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("application/pdf", tinyPdf))),
                      pageCount = Some(2),
                    ),
                  )
        // Unauthenticated draft delete is 401
        unauthDel <- httpDeleteStatus(s"${c.baseUrl}/api/v1/storefront/artwork/drafts/${draft.id.value}")
        // Staff sign-in returns 403 NotAShopperSession, leaving guest + draft intact
        staffTry  <- c.sf.loginWithPassword(guest.token, adminEmail, staffPass).either
        stillG    <- c.sf.currentSession(guest.token)
        // Customer sign-in upgrades session, carries draft, and revokes old guest token (401)
        signedIn  <- c.sf.loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        oldGone   <- c.sf.currentSession(guest.token).either
        cust       = signedIn.session.customer.get
        confirm   <- c.sf.submitCheckout(
                       signedIn.session.token,
                       SubmitCheckoutCmd(
                         source = CheckoutSource.QuickSingleLine(
                           QuickOrderItem(cmd, Currency.CZK, artworkIds = Map(cmd.components.head.key -> draft.id))
                         ),
                         customer = StorefrontTranslators.toOrderCustomerSnapshot(cust),
                         billingAddress = cust.billingAddress,
                         deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                         paymentMethod = PaymentMethod.InvoiceOnAccount,
                       ),
                     )
        // Logout revokes old customer token (401) and returns a fresh active guest session
        freshGuest <- c.sf.logout(signedIn.session.token)
        custGone   <- c.sf.currentSession(signedIn.session.token).either
        freshView  <- c.sf.currentSession(freshGuest.token)
      yield {
        assert(guest.isGuest && gSess.isGuest && gSess.token == guest.token)
        assert(unauthDel == 401)
        assert(staffTry == Left(StorefrontError.NotAShopperSession))
        assert(stillG.isGuest && stillG.token == guest.token)
        assert(signedIn.session.isAuthenticated)
        assert(oldGone == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(confirm.order.lines.head.artworkIds == Map(cmd.components.head.key -> draft.id))
        assert(freshGuest.isGuest && freshGuest.token != signedIn.session.token)
        assert(custGone == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
        assert(freshView.isGuest && freshView.token == freshGuest.token)
      }
    }

    "single shopper /cart HTTP endpoints enforce 409 unique artwork, merge/drop on login, and return 204 on DELETE /cart/lines".timeout(2.minutes) in {
      import mpbuilder.storefront.http.api.AddToCartRequest
      import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
      import mpbuilder.json.JsonSupport

      for
        rt    <- AppRuntime.memory(appCfg(StorageMode.Memory, None))
        c     <- serve(rt)
        cat   <- c.sf.getCatalog
        bcCat  = cat.categories(SampleCatalog.businessCardsId)
        cmd1   = StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-http-c1"), bcCat.id, bcCat.presets.head)
        cmd2   = StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-http-c2"), bcCat.id, bcCat.presets.last)

        // 1. Guest uploads draft, adds line with draft, duplicate draft in 2nd line returns 409 ArtworkAlreadyInCart
        g1    <- c.sf.startSession
        draft <- c.sf.uploadDraftArtwork(
                   g1.token,
                   cmd1.components.head.key,
                   Dimension2D.unsafeMm(90, 50),
                   Some(2),
                   ArtworkUploadPayload(
                     fileName = NonEmptyString.unsafe("http-cart.pdf"),
                     downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("application/pdf", tinyPdf))),
                     pageCount = Some(2),
                   ),
                 )
        added <- c.sf.addConfiguredProductToCart(g1.token, cmd1, Currency.CZK, artworkIds = Map(cmd1.components.head.key -> draft.id))
        dupTyped <- c.sf
                      .addConfiguredProductToCart(g1.token, cmd2, Currency.CZK, artworkIds = Map(cmd2.components.head.key -> draft.id))
                      .either
        dupStatus <- httpPostJsonStatus(
                       s"${c.baseUrl}/api/v1/storefront/cart/lines",
                       g1.token,
                       JsonSupport.toJson(AddToCartRequest(cmd2, Currency.CZK, artworkIds = Map(cmd2.components.head.key -> draft.id))),
                     )

        // 2. Guest1 signs in -> cart moves to customer; sign out -> fresh guest gets None; Guest2 merges same-currency CZK line
        s1     <- c.sf.loginWithPassword(g1.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        g2Tok  <- c.sf.logout(s1.session.token)
        emptyG <- c.sf.getCart(g2Tok.token)
        _      <- c.sf.addConfiguredProductToCart(g2Tok.token, cmd2, Currency.CZK)
        s2     <- c.sf.loginWithPassword(g2Tok.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        merged <- c.sf.getCart(s2.session.token)

        // 3. Guest3 (USD) signs in -> customer CZK cart kept, droppedCartLines == 1
        g3Tok <- c.sf.logout(s2.session.token)
        _     <- c.sf.addConfiguredProductToCart(g3Tok.token, cmd1, Currency.USD)
        s3    <- c.sf.loginWithPassword(g3Tok.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        kept  <- c.sf.getCart(s3.session.token)

        // 4. DELETE /api/v1/storefront/cart/lines returns 204 and GET /cart returns None
        delStatus <- httpDeleteStatus(s"${c.baseUrl}/api/v1/storefront/cart/lines", Some(s3.session.token))
        afterDel  <- c.sf.getCart(s3.session.token)
      yield {
        assert(added.lines.size == 1)
        assert(dupTyped == Left(StorefrontError.OrderFailure(OrderError.ArtworkAlreadyInCart(draft.id))))
        assert(dupStatus == 409)
        assert(s1.droppedCartLines == 0)
        assert(emptyG.isEmpty)
        assert(s2.droppedCartLines == 0)
        assert(merged.exists(_.lines.size == 2))
        assert(s3.droppedCartLines == 1)
        assert(kept.exists(v => v.currency == Currency.CZK && v.lines.size == 2))
        assert(delStatus == 204)
        assert(afterDel.isEmpty)
      }
    }
  }
