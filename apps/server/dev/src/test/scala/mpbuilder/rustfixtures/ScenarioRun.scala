package mpbuilder.rustfixtures

import com.github.plokhotnyuk.jsoniter_scala.core.writeToString
import mpbuilder.api.{ApiConventions, ApiError, BlobPaths}
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.backoffice.http.api.BackofficeApi
import mpbuilder.design.ProductionFileRole
import mpbuilder.httpclient.{HttpBackofficeFacade, HttpStorefrontFacade, RequestBody}
import mpbuilder.sample.{SampleShowcaseRuntime, ShowcaseRuntime}
import mpbuilder.shared.*
import mpbuilder.storefront.http.api.StorefrontApi
import mpbuilder.testkit.ManualClock
import zio.*

import java.nio.file.Path
import java.time.Instant
import scala.collection.mutable

/** Runs the [[Scenario]] in-process (facade fixtures + golden values) and over HTTP (transcripts). */
object ScenarioRun:

  /** The scenario's wall clock (the facade specs' `validNow`; seeded promo codes are valid then). */
  val start: Instant = Instant.parse("2025-06-15T12:00:00Z")

  /** The default policy with 4 KiB upload parts, so uploads take several parts (`PartStored` receipts). */
  val policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default.copy(uploadPartSize = 4.kib)

  private def runtime: UIO[ShowcaseRuntime] = SampleShowcaseRuntime.make(storagePolicy = policy)

  // ── In-process ─────────────────────────────────────────────────────────────

  /** Records facade results as their wire JSON (+ golden values), and moves the clock 1 s per call. */
  final class FacadeRecorder(golden: Golden, clock: ManualClock) extends Recorder:
    val results = mutable.LinkedHashMap.empty[(Bff, String), mutable.LinkedHashSet[String]]
    val errors  = mutable.Map.empty[Bff, mutable.ListBuffer[String]]

    private def table(bff: Bff) = bff match
      case Bff.Storefront => StorefrontWire.byMethod
      case Bff.Backoffice => BackofficeWire.byMethod

    def ok(bff: Bff, method: String, value: Any): UIO[Unit] =
      ZIO.succeed {
        table(bff).get(method).foreach { w =>
          val wire = w.toWire(value)
          golden.addByCodec(wire, s"facade:$method")(using w.codec)
          if w.onWire then
            results.getOrElseUpdate((bff, method), mutable.LinkedHashSet.empty) += writeToString(wire)(using w.codec)
        }
        golden.harvest(value)
      } *> clock.advance(1.second)

    def failed(bff: Bff, method: String, error: Any): UIO[Unit] =
      ZIO.succeed {
        val status = error match
          case p: Product => ApiConventions.statusOf(p)
          case _          => 0
        val message  = GoldenWriter.messageOf(error).getOrElse("")
        val envelope = bff match
          case Bff.Storefront =>
            val e = error.asInstanceOf[mpbuilder.storefront.StorefrontError]
            golden.addByCodec(e, s"facade-error:$method")(using StorefrontWire.errorCodec)
            writeToString(ApiError(message, e))(using StorefrontWire.apiErrorCodec)
          case Bff.Backoffice =>
            val e = error.asInstanceOf[mpbuilder.backoffice.BackofficeError]
            golden.addByCodec(e, s"facade-error:$method")(using BackofficeWire.errorCodec)
            writeToString(ApiError(message, e))(using BackofficeWire.apiErrorCodec)
        errors.getOrElseUpdate(bff, mutable.ListBuffer.empty) +=
          s"""{"method":${Golden.str(method)},"status":$status,"envelope":$envelope}"""
      } *> clock.advance(1.second)

    def write(fixtures: Path): Unit =
      def dir(bff: Bff) =
        fixtures.resolve(if bff == Bff.Storefront then "storefront" else "backoffice").resolve("facade")
      results.foreach { case ((bff, method), values) =>
        Golden.write(dir(bff).resolve(s"$method.json"), Golden.arrayOf(values))
      }
      errors.foreach((bff, values) => Golden.write(dir(bff).resolve("errors.json"), Golden.arrayOf(values)))

  def inProcess(golden: Golden, fixturesDir: Path): ZIO[Any, Any, Unit] =
    ManualClock.run(start) { clock =>
      for
        rt <- runtime
        recorder = new FacadeRecorder(golden, clock)
        _ <- new Scenario(
          rt.storefront,
          rt.backoffice,
          rt.otpInbox.codeFor,
          rt.production.processQueued().unit,
          recorder
        ).run
        _ <- ZIO.succeed(recorder.write(fixturesDir))
        // the customer notifications the scenario triggered (rendered e-mails, recipients, typed contents)
        sent <- rt.notifications.listRecent(500)
        _    <- ZIO.succeed(golden.harvest(sent))
      yield ()
    }

  // ── Over HTTP ──────────────────────────────────────────────────────────────

  def overHttp(golden: Golden, fixturesDir: Path): ZIO[Any, Any, Unit] =
    ZIO.scoped {
      ManualClock.run(start) { clock =>
        for
          rt   <- runtime
          port <- ApiHttpServer.start(
            ApiHttpServer.routes(rt.storefront, rt.backoffice, rt.blobs, "memory", ZIO.unit, Throttles.off, policy),
            HttpConfig(host = "127.0.0.1", port = 0),
            policy
          )
          base      = s"http://127.0.0.1:$port"
          transport = new RecordingTransport(base, clock.advance(1.second))
          result <- new Scenario(
            new HttpStorefrontFacade(transport, base),
            new HttpBackofficeFacade(transport, base),
            rt.otpInbox.codeFor,
            rt.production.processQueued().unit,
            Recorder.none
          ).run
          _ <- RawChecks(transport, result).run
          _ <- throttled(transport)
          _ <- ZIO.succeed {
            transport.writeAll(fixturesDir.resolve("http"))
            harvestRequests(golden, transport.exchanges.toList)
          }
        yield ()
      }
    }

  /** 429s from a server with tiny budgets. */
  private def throttled(main: RecordingTransport): ZIO[Scope, Any, Unit] =
    val tiny =
      RateLimit(perClientMaxRequests = 1, globalMaxRequests = 100, windowSeconds = 600, trustProxyHeaders = true)
    for
      rt   <- runtime
      port <- ApiHttpServer.start(
        ApiHttpServer.routes(rt.storefront, rt.backoffice, rt.blobs, "memory", ZIO.unit, Throttles(tiny, tiny), policy),
        HttpConfig(host = "127.0.0.1", port = 0),
        policy
      )
      t  = new RecordingTransport(s"http://127.0.0.1:$port")
      ip = "X-Real-IP" -> "10.0.0.1"
      _       <- t.note("rate limit: guest-session budget of 1 per client (X-Real-IP trusted): first call passes")
      session <- t.raw("POST", StorefrontApi.path("session"), List(ip))
      _       <- t.note("rate limit: the second guest session from the same client is refused")
      _       <- t.raw("POST", StorefrontApi.path("session"), List(ip))
      token = Golden.parse(session.responseText) match
        case zio.json.ast.Json.Obj(fields) =>
          fields
            .collectFirst { case ("session", zio.json.ast.Json.Obj(s)) => s }
            .flatMap(
              _.collectFirst { case ("token", zio.json.ast.Json.Str(v)) => v }
            )
            .getOrElse("")
        case _ => ""
      body = """{"purpose":"Original","fileName":"a.pdf","sizeBytes":42}"""
      hs   = List("Content-Type" -> "application/json", "Authorization" -> s"Bearer $token", ip)
      _ <- t.note("rate limit: upload budget of 1 per client: first upload announcement passes")
      _ <- t.raw("POST", StorefrontApi.path("uploads"), hs, Some(RequestBody.Text(body)))
      _ <- t.note("rate limit: the second upload announcement is refused")
      _ <- t.raw("POST", StorefrontApi.path("uploads"), hs, Some(RequestBody.Text(body)))
      _ <- ZIO.succeed(main.exchanges ++= t.exchanges)
    yield ()

  /** JSON request bodies the clients sent, as golden values of every type they round-trip through exactly (and the
    * values nested in them).
    */
  private def harvestRequests(golden: Golden, exchanges: List[Exchange]): Unit =
    val candidates = golden.types.filter(_.runtimeClass.isDefined)
    exchanges.foreach { e =>
      e.requestBody.foreach {
        case RequestBody.Text(json) if json.trim.startsWith("{") && e.status / 100 == 2 =>
          candidates.foreach { t =>
            if t.roundTrip(json) == Right(json) then
              val value = readBack(t, json)
              golden.add(t, value, "http-request")
              golden.harvest(value)
          }
        case _ => ()
      }
      // system probes (`HealthStatus`)
      if e.bff == "system" && e.status / 100 == 2 && e.contentType.contains("json") && e.path != "/openapi.json" then
        candidates.foreach(t =>
          if t.roundTrip(e.responseText) == Right(e.responseText) then
            golden.add(t, readBack(t, e.responseText), "http-response")
        )
    }

  private def readBack(t: FixtureType[?], json: String): Any =
    com.github.plokhotnyuk.jsoniter_scala.core.readFromString(json)(using t.codec)

/** Raw requests the facades never send: probes, docs, CORS, malformed input, auth failures, blob downloads. */
final class RawChecks(t: RecordingTransport, r: ScenarioResult):
  import RequestBody.Text

  private val json                                         = "Content-Type"  -> "application/json"
  private val accept                                       = "Accept"        -> "application/json"
  private def bearer(tok: mpbuilder.identity.SessionToken) = "Authorization" -> s"Bearer ${tok.value}"
  private val origin                                       = "Origin"        -> "http://localhost:3000"

  private def check(note: String, method: String, path: String, headers: (String, String)*)(
      body: Option[RequestBody] = None
  ) =
    t.note(note) *> t.raw(method, path, headers, body)

  def run: UIO[Unit] =
    for
      _ <- check("liveness probe", "GET", "/healthz")()
      _ <- check("readiness probe", "GET", "/readyz")()
      _ <- check("generated OpenAPI document", "GET", "/openapi.json")()
      _ <- check("Swagger UI page", "GET", "/docs")()
      // CORS
      _ <- check(
        "CORS preflight before a JSON POST with a bearer token",
        "OPTIONS",
        StorefrontApi.path("builder", "quote"),
        origin,
        "Access-Control-Request-Method"  -> "POST",
        "Access-Control-Request-Headers" -> "content-type,authorization"
      )()
      _ <- check(
        "CORS preflight before a guest order-link GET (X-Order-Key header)",
        "OPTIONS",
        StorefrontApi.path("order-link"),
        origin,
        "Access-Control-Request-Method"  -> "GET",
        "Access-Control-Request-Headers" -> "authorization,x-order-key"
      )()
      _ <- check(
        "CORS preflight on a backoffice route",
        "OPTIONS",
        BackofficeApi.path("orders", "search"),
        origin,
        "Access-Control-Request-Method"  -> "POST",
        "Access-Control-Request-Headers" -> "Content-Type,Authorization"
      )()
      _ <- check("CORS headers on a plain cross-origin GET", "GET", StorefrontApi.path("catalog"), origin, accept)()
      // Authentication failures
      _ <- check("no Authorization header on an authenticated route", "GET", StorefrontApi.path("session"), accept)()
      _ <- check(
        "a non-bearer Authorization header",
        "GET",
        StorefrontApi.path("cart"),
        "Authorization" -> "Basic Zm9vOmJhcg=="
      )()
      _ <- check(
        "an unknown bearer token",
        "GET",
        StorefrontApi.path("cart"),
        "Authorization" -> "Bearer not-a-session"
      )()
      _ <- check("backoffice route without a token", "GET", BackofficeApi.path("dashboard"), accept)()
      _ <- check(
        "backoffice route with a customer token",
        "GET",
        BackofficeApi.path("dashboard"),
        bearer(r.customerToken)
      )()
      _ <- check("upload announcement without a token", "POST", StorefrontApi.path("uploads"), json)(
        Some(Text("""{"purpose":"Original","fileName":"a.pdf","sizeBytes":42}"""))
      )
      // Malformed input
      _ <- check("malformed JSON body", "POST", StorefrontApi.path("builder", "quote"), json, accept)(
        Some(Text("""{"cmd": {"configurationId": """))
      )
      _ <- check("valid JSON missing required fields", "POST", StorefrontApi.path("builder", "quote"), json, accept)(
        Some(Text("{}"))
      )
      _ <- check("a field of the wrong type", "POST", BackofficeApi.path("auth", "login"), json, accept)(
        Some(Text("""{"email": 42, "password": "x"}"""))
      )
      _ <- check(
        "an opaque value its smart constructor refuses (invalid e-mail)",
        "POST",
        BackofficeApi.path("auth", "login"),
        json,
        accept
      )(
        Some(Text("""{"email": "not-an-email", "password": "staff1234"}"""))
      )
      _ <- check(
        "an unknown enum case in the body",
        "POST",
        BackofficeApi.path("customers", "cust-print-shop-pro", "tier"),
        json,
        accept,
        bearer(r.adminToken)
      )(
        Some(Text("""{"tier": "Diamond"}"""))
      )
      _ <- check(
        "an unknown case of a wrapped sum in the body",
        "POST",
        BackofficeApi.path("orders", "ord-seed-0901", "advance"),
        json,
        accept,
        bearer(r.adminToken)
      )(
        Some(Text("""{"target": {"Shipped": {}}}"""))
      )
      _ <- check(
        "a singleton case of a wrapped sum sent as a bare string",
        "POST",
        BackofficeApi.path("orders", "ord-seed-0901", "advance"),
        json,
        accept,
        bearer(r.adminToken)
      )(
        Some(Text("""{"target": "InProduction"}"""))
      )
      _ <- check(
        "unknown extra fields are ignored",
        "POST",
        BackofficeApi.path("orders", "search"),
        json,
        accept,
        bearer(r.adminToken)
      )(
        Some(Text("""{"statuses": ["Completed"], "unexpected": {"nested": [1, 2]}}"""))
      )
      _ <- check(
        "a decimal sent as a JSON number instead of a string",
        "PUT",
        BackofficeApi.path("settings", "bank-accounts", "EUR"),
        json,
        accept,
        bearer(r.adminToken)
      )(
        Some(Text("""{"iban": "DE89370400440532013000", "accountHolder": 7}"""))
      )
      _ <- check(
        "JSON body sent as text/plain",
        "POST",
        BackofficeApi.path("auth", "login"),
        "Content-Type" -> "text/plain",
        accept
      )(
        Some(Text("""{"email": "admin@printshop.cz", "password": "staff1234"}"""))
      )
      _ <- check("an empty body where JSON is required", "POST", BackofficeApi.path("auth", "login"), json, accept)(
        Some(Text(""))
      )
      _ <- check(
        "a malformed path segment (blank order id)",
        "GET",
        StorefrontApi.path("me", "orders", "%20"),
        bearer(r.customerToken)
      )()
      _ <- check(
        "an unknown enum path segment (currency)",
        "GET",
        StorefrontApi.path("currency", "rate", "CZK", "XYZ")
      )()
      _ <- check(
        "a malformed part number segment",
        "PUT",
        StorefrontApi.path("uploads", "upl_0123456789abcdef0123456789abcdef", "parts", "first"),
        bearer(r.guestToken),
        "Content-Type" -> "application/octet-stream"
      )(
        Some(RequestBody.Bytes(Chunk.fromArray(ScenarioFiles.smallPdf)))
      )
      _ <- check(
        "a malformed upload id segment",
        "PUT",
        StorefrontApi.path("uploads", "not-an-upload-id", "parts", "0"),
        bearer(r.guestToken),
        "Content-Type" -> "application/octet-stream"
      )(
        Some(RequestBody.Bytes(Chunk.fromArray(ScenarioFiles.smallPdf)))
      )
      _ <- check(
        "an unknown production file role (plain download route)",
        "GET",
        BackofficeApi.path("production-outputs", "out-1", "files", "NoSuchRole"),
        bearer(r.adminToken)
      )()
      _ <- check(
        "a malformed design asset id (plain download route)",
        "GET",
        StorefrontApi.path("designs", "assets", "%20"),
        bearer(r.customerToken)
      )()
      _ <- check("an unknown route", "GET", StorefrontApi.path("no-such-route"), accept)()
      _ <- check("a known path with an unsupported method", "DELETE", StorefrontApi.path("catalog"), accept)()
      _ <- check(
        "a body over the request size limit (upload part size + 1 MiB)",
        "PUT",
        StorefrontApi.path("uploads", "upl_0123456789abcdef0123456789abcdef", "parts", "0"),
        bearer(r.guestToken),
        "Content-Type" -> "application/octet-stream"
      )(
        Some(
          RequestBody.Bytes(
            Chunk.fromArray(Array.fill[Byte](ApiHttpServer.maxRequestBytes(ScenarioRun.policy) + 1024)(1))
          )
        )
      )
      // Guest order link header
      _ <- check(
        "order-link without X-Order-Key",
        "GET",
        StorefrontApi.path("order-link"),
        bearer(r.guestToken),
        accept
      )()
      _ <- check(
        "order-link with a malformed X-Order-Key",
        "GET",
        StorefrontApi.path("order-link"),
        bearer(r.guestToken),
        StorefrontApi.OrderKeyHeader -> "short",
        accept
      )()
      _ <- ZIO.foreachDiscard(r.guestOrderKey)(k =>
        check(
          "order-link with the order's X-Order-Key",
          "GET",
          StorefrontApi.path("order-link"),
          bearer(r.guestToken),
          StorefrontApi.OrderKeyHeader -> k.value,
          accept
        )()
      )
      // Blob downloads
      _ <- ZIO.foreachDiscard(r.artworkFile)(f =>
        check("public blob download of an artwork PDF (inline, no CSP)", "GET", BlobPaths.download(f.key))()
      )
      _ <- ZIO.foreachDiscard(r.svgFile)(f =>
        check("public blob download of an SVG (attachment, sandbox CSP)", "GET", BlobPaths.download(f.key))()
      )
      _ <- check(
        "public blob download of an unknown key",
        "GET",
        BlobPaths.download(BlobKey.unsafe("artwork/art-missing/r1-original.pdf"))
      )()
      _ <- check(
        "public blob download of a staging key is refused",
        "GET",
        "/api/v1/blobs/staging/upl_0123456789abcdef0123456789abcdef"
      )()
      _ <- check("public blob download of an invalid key", "GET", "/api/v1/blobs/.hidden/x")()
      _ <- ZIO.foreachDiscard(r.designAsset)(a =>
        check(
          "public blob download of a private Design Studio asset is refused",
          "GET",
          BlobPaths.download(a.storageKey)
        )() *>
          check("Design Studio asset download without a token", "GET", StorefrontApi.designAssetDownload(a.id))() *>
          check(
            "Design Studio asset download by another session",
            "GET",
            StorefrontApi.designAssetDownload(a.id),
            bearer(r.guestToken)
          )()
      )
      _ <- ZIO.foreachDiscard(r.productionOutput)(o =>
        ZIO.foreachDiscard(o.files.headOption)(f =>
          check("public blob download of a manufacturing PDF is refused", "GET", BlobPaths.download(f.blobKey))()
        ) *>
          check(
            "manufacturing PDF download with a customer token",
            "GET",
            BackofficeApi.productionFileDownload(o.id, ProductionFileRole.Print),
            bearer(r.customerToken)
          )() *>
          check(
            "manufacturing PDF download without a token",
            "GET",
            BackofficeApi.productionFileDownload(o.id, ProductionFileRole.Print)
          )() *>
          check(
            "manufacturing PDF download of a role the output lacks",
            "GET",
            BackofficeApi.productionFileDownload(o.id, ProductionFileRole.Combined),
            bearer(r.adminToken)
          )()
      )
    yield ()
