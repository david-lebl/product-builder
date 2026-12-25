package mpbuilder.app
package dev

import zio.*
import mpbuilder.testkit.ZSpec
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.CompanyLookupError
import mpbuilder.httpclient.{HttpBackofficeFacade, HttpClients, HttpStorefrontFacade, HttpTransport}
import mpbuilder.identity.*
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.ordering.*
import mpbuilder.ordering.demo.SampleDeliveryCatalog
import mpbuilder.platform.db.{DbConfig, PostgresTestSupport}
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.backoffice.http.api.BackofficeApi
import mpbuilder.storefront.http.api.StorefrontApi
import mpbuilder.api.{BeginUploadRequest, BlobPaths}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.server.RateLimit
import mpbuilder.json.JsonSupport
import mpbuilder.ui.files.{BlobLinks, BrowserPickedFile, FileSlicer, TransferProgress, UploadIssue, UploadTransport}

import java.net.URI
import java.net.http.{HttpClient as JHttpClient, HttpRequest as JHttpRequest, HttpResponse as JHttpResponse}
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** End-to-end: Storefront → HTTP → Backoffice intake, exercised ONLY through the HTTP client adapters
  * against the real composition root (zio-http server), in both `--storage=memory` and `--storage=postgres` modes.
  */
object PlatformE2ESpec extends ZSpec:

  /** The HTTP facades plus the HTTP upload transports and blob links the SPAs use (`HttpClients`). */
  final case class Clients(
      sf: HttpStorefrontFacade,
      bo: HttpBackofficeFacade,
      sfUploads: UploadTransport,
      boUploads: UploadTransport,
      links: BlobLinks,
      baseUrl: String
  ):
    def link(file: StoredFile): String = links.url(file.key).getOrElse("")

  /** Plain JDK client, independent of the code under test. */
  private def httpGet(url: String): UIO[(Int, Array[Byte], String)] =
    httpGetHeaders(url).map((status, body, headers) => (status, body, headers.getOrElse("content-type", "")))

  private def httpGetHeaders(url: String): UIO[(Int, Array[Byte], Map[String, String])] =
    ZIO.succeedBlocking {
      val res = JHttpClient
        .newHttpClient()
        .send(JHttpRequest.newBuilder(URI.create(url)).GET().build(), JHttpResponse.BodyHandlers.ofByteArray())
      val headers = Map.from(
        scala.jdk.CollectionConverters
          .MapHasAsScala(res.headers().map())
          .asScala
          .map((k, v) => k.toLowerCase -> v.get(0))
      )
      (res.statusCode(), res.body(), headers)
    }

  private def httpPostJson(url: String, json: String): UIO[Int] =
    ZIO.succeedBlocking {
      val req = JHttpRequest
        .newBuilder(URI.create(url))
        .header("Content-Type", "application/json")
        .POST(JHttpRequest.BodyPublishers.ofString(json))
        .build()
      JHttpClient.newHttpClient().send(req, JHttpResponse.BodyHandlers.discarding()).statusCode()
    }

  /** What a browser on another origin sends before a JSON POST carrying a bearer token. */
  private def corsPreflight(url: String): UIO[(Int, Option[String], Option[String])] =
    ZIO.succeedBlocking {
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

  /** The HTTP facades, upload transports and blob links of a server at `base`. */
  private def clientsAt(base: String): Clients =
    Clients(
      new HttpStorefrontFacade(HttpTransport.default, base),
      new HttpBackofficeFacade(HttpTransport.default, base),
      HttpClients.storefrontUploads(base, FileSlicer.inMemory),
      HttpClients.backofficeUploads(base, FileSlicer.inMemory),
      HttpClients.blobLinks(base),
      base
    )

  /** Opt-in wire-parity mode: with `RUST_SERVER_BIN` set to the Rust `mp-server` binary, every scenario runs against
    * that server (spawned per scenario on a free port, killed when the scope closes) instead of the in-process
    * zio-http server — the same assertions, driven only through the Scala HTTP clients.
    */
  private val rustServerBin: Option[String] = sys.env.get("RUST_SERVER_BIN").map(_.trim).filter(_.nonEmpty)

  /** Upload & guest-session budgets of a scenario (`None` = `Throttles.off`). */
  type Limits = Option[(RateLimit, RateLimit)]

  private def throttlesOf(limits: Limits): Throttles = limits.fold(Throttles.off)((u, s) => Throttles(u, s))

  /** The in-memory dev runtime behind HTTP (`MemoryMain`; Rust: `mp-server dev-memory`). */
  def serveMemory(limits: Limits = None): ZIO[Scope, Any, Clients] =
    rustServerBin match
      case None      => DevRuntime.memory(memoryCfg).flatMap(serve(_, throttlesOf(limits)))
      case Some(bin) => RustServer.spawn(bin, "dev-memory", Map("COMPANY_REGISTRY" -> "sample"), limits)

  /** The dev PostgreSQL runtime behind HTTP (`DevPostgresMain`; Rust: `mp-server dev-postgres` with the same
    * database, blob directory and settings).
    */
  def servePostgres(cfg: DevPostgresConfig): ZIO[Scope, Any, Clients] =
    rustServerBin match
      case None      => DevRuntime.postgres(cfg).flatMap(serve(_))
      case Some(bin) =>
        val blobDir = cfg.blobs.mode match
          case BlobStorageMode.File(dir) => dir.toAbsolutePath.toString
          case other                     => throw new IllegalArgumentException(s"unsupported blob mode $other")
        RustServer.spawn(
          bin,
          "dev-postgres",
          Map(
            "DATABASE_URL"       -> cfg.db.url,
            "DATABASE_USER"      -> cfg.db.user,
            "DATABASE_PASSWORD"  -> cfg.db.password,
            "DATABASE_POOL_SIZE" -> cfg.db.maxPoolSize.toString,
            "BLOB_STORAGE"       -> "file",
            "BLOB_DIR"           -> blobDir,
            "SEED_DEMO_DATA"     -> cfg.seedDemoData.toString,
            "COMPANY_REGISTRY"   -> (if cfg.companyRegistry == CompanyRegistryMode.Sample then "sample" else "ares")
          ),
          None
        )

  /** Spawns the Rust server binary on 127.0.0.1, port 0, and waits for its `Listening on <url>` line. */
  private object RustServer:
    private val ConfigVars = List(
      "HOST",
      "PORT",
      "CORS_ORIGINS",
      "DATABASE_URL",
      "DATABASE_USER",
      "DATABASE_PASSWORD",
      "DATABASE_POOL_SIZE",
      "BLOB_STORAGE",
      "BLOB_DIR",
      "SEED_DEMO_DATA",
      "COMPANY_REGISTRY",
      "MAIL",
      "STOREFRONT_URL",
      "PDF_RENDERER"
    )

    private def flag(l: RateLimit): String =
      s"${l.perClientMaxRequests},${l.globalMaxRequests},${l.windowSeconds},${l.trustProxyHeaders}"

    def spawn(bin: String, command: String, env: Map[String, String], limits: Limits): ZIO[Scope, Any, Clients] =
      val args = List(bin, command, "--host", "127.0.0.1", "--port", "0") ++
        limits.fold(List("--no-throttle"))((u, s) => List("--upload-limit", flag(u), "--session-limit", flag(s)))
      ZIO
        .acquireRelease(ZIO.attemptBlocking {
          val pb = new ProcessBuilder(args*)
          ConfigVars.foreach(pb.environment().remove)
          env.foreach((k, v) => pb.environment().put(k, v))
          pb.redirectError(ProcessBuilder.Redirect.INHERIT)
          pb.start()
        })(p =>
          ZIO.succeedBlocking {
            p.destroy() // SIGTERM: graceful shutdown
            if !p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS) then p.destroyForcibly().waitFor()
          }.unit
        )
        .flatMap { p =>
          ZIO
            .attemptBlocking {
              val out =
                new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream, StandardCharsets.UTF_8))
              val Line = "Listening on (http://\\S+)".r.unanchored
              @scala.annotation.tailrec
              def awaitUrl(): String = out.readLine() match
                case null => throw new IllegalStateException(s"$bin $command exited before listening (${p.waitFor()})")
                case Line(u) => u
                case _       => awaitUrl()
              val url   = awaitUrl()
              val drain = new Thread(() => Iterator.continually(out.readLine()).takeWhile(_ != null).foreach(println))
              drain.setDaemon(true)
              drain.start()
              url
            }
            .timeoutFail(new IllegalStateException(s"$bin $command did not start within 120 s"))(120.seconds)
            .map(clientsAt)
        }

  /** Boots the zio-http server for a runtime on a random port (closed with the scope) and returns HTTP-backed facades. */
  def serve(rt: AppRuntime, throttles: Throttles = Throttles.off): ZIO[Scope, Any, Clients] =
    val routes =
      ApiHttpServer.routes(rt.storefront, rt.backoffice, rt.blobs, rt.storageLabel, rt.readiness(), throttles)
    ApiHttpServer.start(routes, HttpConfig(host = "127.0.0.1", port = 0), ArtworkStoragePolicy.default).map { port =>
      clientsAt(s"http://127.0.0.1:$port")
    }

  /** Uploads `file` as an original through an [[UploadTransport]], the way the SPAs do. */
  private def send(
      transport: UploadTransport,
      token: SessionToken,
      file: BrowserPickedFile,
      onProgress: TransferProgress => UIO[Unit] = _ => ZIO.unit
  ): IO[UploadIssue, UploadId] =
    transport.upload(token, UploadPurpose.Original, file, onProgress)

  private val partSize = ArtworkStoragePolicy.default.uploadPartSize.toBytes

  /** A PDF of three upload parts (two full ones and the rest). */
  private val bigPdf: Array[Byte] =
    ("%PDF-1.7\n" + "x" * (2 * partSize.toInt + 1000) + "\n%%EOF").getBytes(StandardCharsets.US_ASCII)
  private val tinyPdf: Array[Byte] =
    "%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes(StandardCharsets.US_ASCII)
  private val svg: Array[Byte]  = "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8)
  private val html: Array[Byte] = "<html><script>alert(1)</script>".getBytes(StandardCharsets.UTF_8)
  private val adminEmail        = SampleIdentity.adminEmployeePrincipal.email
  private val prepressEmail     = SampleIdentity.prepressEmployeePrincipal.email
  private val staffPass         = SampleIdentity.demoEmployeePassword

  final case class Placed(orderId: OrderId, artworkKey: BlobKey, history: List[OrderStatusEvent])

  /** Full customer → staff flow over HTTP. */
  def storefrontToIntake(c: Clients, tag: String): IO[Any, Placed] =
    for
      // ── Storefront: catalog, quote, then a three-part file through the HTTP upload transport → draft → download
      cat <- c.sf.getCatalog
      bcCat = cat.categories(SampleCatalog.businessCardsId)
      cmd   = StorefrontTranslators.presetToConfigureCmd(
        ConfigurationId.unsafe(s"cfg-$tag"),
        bcCat.id,
        bcCat.presets.head
      )
      key = cmd.components.head.key
      quote <- c.sf.configureAndQuote(cmd, Currency.CZK, ManufacturingSpeed.Standard, None, None, Language.En)
      guest <- c.sf.startSession
      progress = new java.util.concurrent.ConcurrentLinkedQueue[TransferProgress]
      upload <- send(
        c.sfUploads,
        guest.token,
        BrowserPickedFile.inMemory("card front.pdf", bigPdf),
        p => ZIO.succeed(progress.add(p)).unit
      )
      reported = scala.jdk.CollectionConverters.IteratorHasAsScala(progress.iterator).asScala.toList
      draft <- c.sf.uploadDraftArtwork(
        sessionToken = guest.token,
        componentKey = key,
        expectedTrimSize = Dimension2D.unsafeMm(90, 50),
        expectedPageCount = Some(2),
        payload = ArtworkUploadPayload(
          FileUpload(upload),
          pageCount = Some(2),
          trimSizeOverride = Some(Dimension2D.unsafeMm(90, 50))
        )
      )
      original = draft.latestRevision.file.original
      dlUrl    = c.link(original)
      blob <- httpGet(dlUrl)
      // ── Abuse guards over HTTP: content sniffing, ownership by session, safe serving
      noSess <- c.sf
        .uploadDraftArtwork(
          SessionToken.unsafe(s"forged-$tag"),
          key,
          Dimension2D.unsafeMm(90, 50),
          Some(2),
          ArtworkUploadPayload(FileUpload(upload))
        )
        .either
      htmlUp <- send(c.sfUploads, guest.token, BrowserPickedFile.inMemory("page.pdf", html)).either
      // ── The facade's own staged-upload calls over HTTP (begin → binary part → claim)
      svgTicket <- c.sf.beginUpload(
        guest.token,
        UploadPurpose.Original,
        NonEmptyString.unsafe("proof.svg"),
        ByteSize.fromBytes(svg.length.toLong)
      )
      svgDone <- c.sf.receiveUpload(guest.token, svgTicket.id, PartNumber.First, BlobStorage.streamOf(svg))
      proof   <- c.sf.uploadDraftArtwork(
        guest.token,
        key,
        Dimension2D.unsafeMm(90, 50),
        Some(2),
        ArtworkUploadPayload(FileUpload(svgTicket.id))
      )
      svgBlob  <- httpGetHeaders(c.link(proof.latestRevision.file.original))
      pdfBlob  <- httpGetHeaders(dlUrl)
      stranger <- c.sf.startSession
      foreign  <- c.sf.deleteDraftArtwork(stranger.token, proof.id).either
      ownDel   <- c.sf.deleteDraftArtwork(guest.token, proof.id).either
      // ── Sign-in upgrades the guest session: its drafts now belong to the customer
      badLogin <- c.sf
        .loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("wrong"))
        .either
      auth <- c.sf
        .loginWithPassword(guest.token, EmailAddress.unsafe("jan@printshoppro.cz"), SampleIdentity.demoCustomerPassword)
        .map(_.session)
      me       <- c.sf.currentSession(auth.token)
      oldGuest <- c.sf.currentSession(guest.token).either
      carried  <- c.sf.addConfiguredProductToCart(
        auth.token,
        cmd,
        Currency.CZK,
        artworkIds = Map(cmd.components.head.key -> draft.id)
      )
      // ── Cart line edit & copy as alternative over HTTP (configuration + artworks round-trip the wire and JSONB)
      lineCfg <- c.sf.getCartLineConfiguration(auth.token, carried.lines.last.lineId)
      altCart <- c.sf.addConfiguredProductToCart(
        auth.token,
        lineCfg.cmd,
        Currency.CZK,
        artworkIds = lineCfg.artworks.view.mapValues(_.id).toMap
      )
      editCart <- c.sf.updateCartLineConfiguration(
        auth.token,
        carried.lines.last.lineId,
        lineCfg.cmd
          .copy(specs = lineCfg.cmd.specs.copy(quantity = Quantity.unsafe(lineCfg.cmd.specs.quantity.value * 2))),
        Currency.CZK,
        lineCfg.speed,
        lineCfg.artworks.view.mapValues(_.id).toMap,
        Some("edited")
      )
      // ── Checkout as another guest
      buyer <- c.sf.startSession
      item = QuickOrderItem(cmd, Currency.CZK)
      confirm <- c.sf.submitCheckout(
        buyer.token,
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
      custUp      <- send(c.boUploads, auth.session.token, BrowserPickedFile.inMemory("x.pdf", tinyPdf)).either
      staffUp     <- send(c.boUploads, admin.session.token, BrowserPickedFile.inMemory("prepress.pdf", tinyPdf))
      intake      <- c.bo.listOrders(admin.session.token, OrderFilter(query = Some(s"Tereza $tag")))
      accepted    <- c.bo.acceptOrder(admin.session.token, orderId, Some(NonEmptyString.unsafe("Artwork OK")))
      inProd      <- c.bo.advanceOrderStage(admin.session.token, orderId, OrderStatus.InProduction, None)
      noted       <- c.bo.addOrderInternalNote(admin.session.token, orderId, NonEmptyString.unsafe(s"note-$tag"))
      missing     <- c.bo.getOrder(admin.session.token, OrderId.unsafe("ord-does-not-exist")).either
    yield
      assert(quote.pricing.effectiveQuote.netTotal.value > BigDecimal(0))
      assert(badLogin.isLeft)
      assert(me.customer.map(_.contact.email).contains(EmailAddress.unsafe("jan@printshoppro.cz")))
      assert(oldGuest == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
      assert(noSess == Left(StorefrontError.IdentityFailure(IdentityError.SessionNotFound)))
      assert(carried.lines.exists(_.artworkIds.values.toList.contains(draft.id)))
      assert(lineCfg.artworks.values.map(_.id).toList == List(draft.id))
      assert(altCart.lines.last.product == carried.lines.last.product)
      assert(altCart.lines.last.artworkIds.values.forall(_ != draft.id)) // the alternative got its own artwork copy
      assert(
        editCart.lines
          .find(_.lineId == carried.lines.last.lineId)
          .exists(l =>
            l.runQuantity.value == lineCfg.cmd.specs.quantity.value * 2 && l.productionNote.contains("edited")
          )
      )
      // JVM progress: once per part, as each part is out
      assert(reported.map(_.sent.toBytes) == List(partSize, 2 * partSize, bigPdf.length.toLong))
      assert(reported.forall(_.total.toBytes == bigPdf.length.toLong))
      assert(dlUrl == c.baseUrl + BlobPaths.download(original.key))
      assert(dlUrl.startsWith(s"${c.baseUrl}/api/v1/blobs/artwork/${draft.id.value}/r1-"))
      assert(draft.latestRevision.file.fileName.value == "card front.pdf")
      assert(draft.latestRevision.file.previewOrOriginal == original)
      assert(original.sha256 == Sha256.digest(bigPdf))
      assert(original.size.toBytes == bigPdf.length.toLong)
      assert(original.format == FileFormat.Pdf)
      assert(blob._1 == 200)
      assert(blob._2.sameElements(bigPdf))
      assert(blob._3 == "application/pdf")
      assert(htmlUp.left.exists {
        case UploadIssue.UnsupportedFormat(allowed) => allowed.contains(FileFormat.Pdf)
        case _                                      => false
      })
      assert(svgTicket.target == UploadTarget.ThroughApi(ArtworkStoragePolicy.default.uploadPartSize))
      assert(svgDone match
        case UploadProgress.Complete(received) =>
          received.id == svgTicket.id && received.fileName.value == "proof.svg" && received.content.format == FileFormat.Svg
        case _ => false)
      assert(svgBlob._3.get("content-type").contains("image/svg+xml")) // detected type, not the declared text/html
      assert(svgBlob._3.get("content-disposition").exists(_.startsWith("attachment")))
      assert(svgBlob._3.get("content-security-policy").exists(_.contains("sandbox")))
      assert(svgBlob._3.get("x-content-type-options").contains("nosniff"))
      assert(pdfBlob._3.get("content-disposition").exists(_.startsWith("inline")))
      assert(foreign == Left(StorefrontError.DraftArtworkNotOwned(proof.id)))
      assert(ownDel == Right(()))
      assert(custAsStaff.left.exists(_.isInstanceOf[BackofficeError.NotAnEmployeeSession.type]))
      assert(custUp == Left(UploadIssue.SignInRequired))
      assert(staffUp.value.nonEmpty)
      assert(denied.left.exists(_.isInstanceOf[BackofficeError.Forbidden]))
      assert(intake.exists(_.id == orderId))
      assert(accepted.status == OrderStatus.Accepted)
      assert(inProd.status == OrderStatus.InProduction)
      assert(noted.internalNotes.exists(_.text.value == s"note-$tag"))
      assert(missing.left.exists {
        case BackofficeError.OrderFailure(_: OrderError.OrderNotFound) => true
        case _                                                         => false
      })
      Placed(orderId, original.key, noted.statusHistory)

  private def tmpBlobDir = Files.createTempDirectory("e2e-blobs-")

  private val memoryCfg = MemoryConfig(companyRegistry = CompanyRegistryMode.Sample)

  private def pgCfg(db: DbConfig) =
    DevPostgresConfig(
      db = db,
      blobs = BlobConfig(mode = BlobStorageMode.File(tmpBlobDir)),
      seedDemoData = true,
      companyRegistry = CompanyRegistryMode.Sample
    )

  "Platform E2E over HTTP" - {
    "memory mode: storefront checkout lands in backoffice intake (typed errors, RBAC, blobs)".timeout(5.minutes) in {
      for
        c       <- serveMemory()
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

    "a guest order opens over HTTP by its link secret in the X-Order-Key header".timeout(2.minutes) in {
      def nes(v: String)                                                  = NonEmptyString.unsafe(v)
      def rawStatus(c: Clients, token: SessionToken, key: Option[String]) = ZIO.succeedBlocking {
        val base = JHttpRequest
          .newBuilder(URI.create(c.baseUrl + StorefrontApi.path("order-link")))
          .header("Authorization", s"Bearer ${token.value}")
        val req = key.fold(base)(k => base.header(StorefrontApi.OrderKeyHeader, k)).GET().build()
        JHttpClient.newHttpClient().send(req, JHttpResponse.BodyHandlers.discarding()).statusCode()
      }
      def preflight(c: Clients) = ZIO.succeedBlocking {
        val req = JHttpRequest
          .newBuilder(URI.create(c.baseUrl + StorefrontApi.path("order-link")))
          .method("OPTIONS", JHttpRequest.BodyPublishers.noBody())
          .header("Origin", "http://localhost:3000")
          .header("Access-Control-Request-Method", "GET")
          .header("Access-Control-Request-Headers", "authorization,x-order-key")
          .build()
        val res = JHttpClient.newHttpClient().send(req, JHttpResponse.BodyHandlers.discarding())
        (res.statusCode(), Option(res.headers().firstValue("Access-Control-Allow-Headers").orElse(null)))
      }
      for
        c     <- serveMemory()
        cat   <- c.sf.getCatalog
        guest <- c.sf.startSession.map(_.token)
        bc   = cat.categories(SampleCatalog.businessCardsId)
        item = QuickOrderItem(
          StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-link"), bc.id, bc.presets.head),
          Currency.CZK
        )
        confirm <- c.sf.submitCheckout(
          guest,
          SubmitCheckoutCmd(
            source = CheckoutSource.QuickSingleLine(item),
            customer = OrderCustomerSnapshot(
              customerId = None,
              segment = CustomerSegment.Individual,
              fullName = nes("Eva Link"),
              email = EmailAddress.unsafe("eva@example.com")
            ),
            billingAddress = Address(nes("Spálená 12"), nes("Praha"), nes("11000"), nes("CZ")),
            deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
            paymentMethod = PaymentMethod.BankTransferQR
          )
        )
        key = confirm.order.accessKey.get
        // Opened later from the e-mail, in another browser: a new guest session.
        other   <- c.sf.startSession.map(_.token)
        opened  <- c.sf.getOrder(other, OrderAccess.Link(key))
        instr   <- c.sf.getOrderPaymentInstructions(other, OrderAccess.Link(key))
        arts    <- c.sf.listOrderArtworks(other, OrderAccess.Link(key))
        unknown <- c.sf.getOrder(other, OrderAccess.Link(OrderAccessKey.unsafe("not-the-right-order-key"))).either
        noKey   <- rawStatus(c, other, None)
        badKey  <- rawStatus(c, other, Some("short"))
        okKey   <- rawStatus(c, other, Some(key.value))
        pre     <- preflight(c)
        // Linking requires a customer session; once linked, the order moves to My Orders and the link stops working.
        asGuest <- c.sf.linkGuestOrderToAccount(other, key).either
        auth    <- c.sf.loginWithPassword(
          other,
          EmailAddress.unsafe("jan@printshoppro.cz"),
          SampleIdentity.demoCustomerPassword
        )
        linked    <- c.sf.linkGuestOrderToAccount(auth.session.token, key)
        myOrders  <- c.sf.listMyOrders(auth.session.token)
        afterLink <- c.sf.getOrder(auth.session.token, OrderAccess.Link(key)).either
      yield
        assert(opened.id == confirm.order.id)
        assert(instr.isInstanceOf[PaymentInstructions.BankTransferQR])
        assert(arts.isEmpty)
        assert(unknown == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
        assert(noKey == 404 && badKey == 404 && okKey == 200)
        assert(pre._1 / 100 == 2 && pre._2.exists(_.toLowerCase.contains("x-order-key")))
        assert(asGuest == Left(StorefrontError.NotACustomerSession))
        assert(linked.id == confirm.order.id && linked.accessKey.isEmpty)
        assert(linked.customer.customerId == auth.session.customer.map(_.id))
        assert(myOrders.exists(_.id == confirm.order.id))
        assert(afterLink == Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)))
    }

    "company registry lookups round-trip over HTTP with typed errors (offline registry)".timeout(2.minutes) in {
      def status(c: Clients, path: String, token: SessionToken) = ZIO.succeedBlocking {
        val req = JHttpRequest
          .newBuilder(URI.create(c.baseUrl + path))
          .header("Authorization", s"Bearer ${token.value}")
          .GET()
          .build()
        JHttpClient.newHttpClient().send(req, JHttpResponse.BodyHandlers.discarding()).statusCode()
      }
      for
        c        <- serveMemory()
        guest    <- c.sf.startSession.map(_.token)
        found    <- c.sf.lookupCompany(guest, "CZ28991125")
        missing  <- c.sf.lookupCompany(guest, "87654334").either
        invalid  <- status(c, StorefrontApi.path("company-registry", "28991126"), guest)
        notFound <- status(c, StorefrontApi.path("company-registry", "87654334"), guest)
        admin    <- c.bo.loginStaff(adminEmail, staffPass)
        staff    <- c.bo.lookupCompany(admin.session.token, "28991125")
        anon     <- c.bo.lookupCompany(guest, "28991125").either
      yield
        assert(found.legalName.value == "Atelier Nova s.r.o.")
        assert(missing == Left(StorefrontError.CompanyLookupFailure(CompanyLookupError.NotFound("87654334"))))
        assert(invalid == 400)
        assert(notFound == 404)
        assert(staff == found)
        assert(anon.left.exists(_.isInstanceOf[BackofficeError.NotAnEmployeeSession.type]))
    }

    "plain download routes answer 400 (not 500) for a malformed path segment".timeout(2.minutes) in {
      for
        c     <- serveMemory()
        role  <- httpGet(c.baseUrl + BackofficeApi.path("production-outputs", "out-1", "files", "NoSuchRole"))
        asset <- httpGet(c.baseUrl + StorefrontApi.path("designs", "assets", "%20"))
      yield
        assert(role._1 == 400)
        assert(new String(role._2, StandardCharsets.UTF_8).contains("NoSuchRole"))
        assert(asset._1 == 400)
    }

    "upload routes answer 429 once the upload budget is spent".timeout(2.minutes) in {
      val tinyLimit =
        RateLimit(perClientMaxRequests = 1, globalMaxRequests = 2, windowSeconds = 600, trustProxyHeaders = true)
      val body = JsonSupport.toJson(
        BeginUploadRequest(
          UploadPurpose.Original,
          NonEmptyString.unsafe("a.pdf"),
          ByteSize.fromBytes(tinyPdf.length.toLong)
        )
      )
      def upload(c: Clients, session: SessionToken, ip: String) = ZIO.succeedBlocking {
        val req = JHttpRequest
          .newBuilder(URI.create(c.baseUrl + StorefrontApi.path("uploads")))
          .header("Content-Type", "application/json")
          .header("Authorization", s"Bearer ${session.value}")
          .header("X-Real-IP", ip)
          .POST(JHttpRequest.BodyPublishers.ofString(body))
          .build()
        JHttpClient.newHttpClient().send(req, JHttpResponse.BodyHandlers.discarding()).statusCode()
      }
      for
        c     <- serveMemory(Some((tinyLimit, RateLimit.guestSessions)))
        tok   <- c.sf.startSession.map(_.token)
        first <- upload(c, tok, "10.0.0.1")
        again <- upload(c, tok, "10.0.0.1") // per-client budget (1) spent
        other <- upload(c, tok, "10.0.0.2")
        third <- upload(c, tok, "10.0.0.3") // global budget (2) spent
        quote <- httpPostJson(
          c.baseUrl + StorefrontApi.path("builder", "quote"),
          "{}"
        ) // non-upload routes are not throttled
      yield
        assert(first == 201)
        assert(again == 429)
        assert(other == 201)
        assert(third == 429)
        assert(quote != 429)
    }

    "guest-session creation answers 429 once its budget is spent".timeout(2.minutes) in {
      val tinyLimit =
        RateLimit(perClientMaxRequests = 2, globalMaxRequests = 100, windowSeconds = 600, trustProxyHeaders = true)
      def startSession(c: Clients, ip: String) = ZIO.succeedBlocking {
        val req = JHttpRequest
          .newBuilder(URI.create(c.baseUrl + StorefrontApi.path("session")))
          .header("X-Real-IP", ip)
          .POST(JHttpRequest.BodyPublishers.noBody())
          .build()
        JHttpClient.newHttpClient().send(req, JHttpResponse.BodyHandlers.discarding()).statusCode()
      }
      for
        c      <- serveMemory(Some((RateLimit.uploads, tinyLimit)))
        first  <- startSession(c, "10.0.0.1")
        second <- startSession(c, "10.0.0.1")
        third  <- startSession(c, "10.0.0.1")
        other  <- startSession(c, "10.0.0.2")
      yield
        assert(first == 200 && second == 200)
        assert(third == 429)
        assert(other == 200)
    }

    "postgres mode: seeded DB serves the flow, and state survives a full server restart".timeout(5.minutes) in {
      for
        dbCfg <- PostgresTestSupport.freshDatabaseConfig
        cfg = pgCfg(dbCfg)
        placed <- ZIO.scoped {
          for
            c      <- servePostgres(cfg)
            placed <- storefrontToIntake(c, "pg")
          yield placed
        }
        // ── second boot against the same database & blob directory
        _ <- ZIO.scoped {
          for
            c     <- servePostgres(cfg)
            admin <- c.bo.loginStaff(adminEmail, staffPass)
            order <- c.bo.getOrder(admin.session.token, placed.orderId)
            all   <- c.bo.listOrders(admin.session.token, OrderFilter())
            blob  <- httpGet(c.links.url(placed.artworkKey).getOrElse(""))
            ready <- httpGet(s"${c.baseUrl}/readyz")
          yield
            assert(order.status == OrderStatus.InProduction)
            assert(order.statusHistory == placed.history) // immutable audit trail restored exactly
            assert(
              placed.history.map(_.to.kind).takeRight(2) == List(OrderStatusKind.Accepted, OrderStatusKind.InProduction)
            )
            assert(order.internalNotes.exists(_.text.value == "note-pg"))
            assert(all.size == 5) // 4 seeded demo orders + the new one (seeder did not run twice)
            assert(blob._1 == 200 && blob._2.sameElements(bigPdf)) // blobs survive the restart too
            assert(ready._1 == 200)
        }
      yield ()
    }
  }
