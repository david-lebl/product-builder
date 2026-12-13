package mpbuilder.app.http

import cats.data.{EitherT, Kleisli, OptionT}
import cats.effect.{IO, Resource}
import cats.syntax.all.*
import com.comcast.ip4s.{Host, Port}
import io.circe.syntax.*
import mpbuilder.api.server.{RateLimit, RateLimiter}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.backoffice.http.BackofficeRoutes
import mpbuilder.backoffice.http.api.BackofficeApi
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.storefront.http.StorefrontRoutes
import mpbuilder.storefront.http.api.StorefrontApi
import org.http4s.*
import org.http4s.dsl.io.*
import org.http4s.ember.server.EmberServerBuilder
import org.http4s.headers.`Content-Type`
import org.http4s.server.Server
import org.http4s.server.middleware.{CORS, EntityLimiter}
import org.typelevel.ci.*
import sttp.apispec.openapi.Info
import sttp.apispec.openapi.circe.*
import sttp.capabilities.fs2.Fs2Streams
import sttp.tapir.docs.openapi.OpenAPIDocsInterpreter
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.http4s.Http4sServerInterpreter

final case class HttpConfig(
    host: String = "0.0.0.0",
    port: Int = 8080,
    /** Allowed browser origin for CORS: `*` (any) or exactly one origin. The static SPA usually runs on another origin. */
    corsOrigin: String = "*"
)

/** Rate limiters of the throttled request groups (`None` = not throttled). */
final case class Throttles(uploads: Option[RateLimiter], guestSessions: Option[RateLimiter])

object Throttles:
  /** No throttling (tests that are not about it). */
  val off: Throttles = Throttles(None, None)

  def apply(uploads: RateLimit, guestSessions: RateLimit): Throttles =
    Throttles(Some(RateLimiter(uploads)), Some(RateLimiter(guestSessions)))

/** Assembles every Tapir endpoint (+ generated OpenAPI at `/openapi.json`, Swagger UI at `/docs`) into one http4s
  * app served by Ember.
  */
object ApiHttpServer:

  val ApiTitle   = "PrintCraft Platform API"
  val ApiVersion = "1.0.0"

  type Endpoints = List[ServerEndpoint[Fs2Streams[IO], IO]]

  def endpoints(
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade,
      blobs: BlobStorage,
      storageLabel: String,
      readiness: => EitherT[IO, String, Unit],
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default
  ): Endpoints =
    StorefrontRoutes(storefront, policy.uploadPartSize).endpoints ++
      BackofficeRoutes(backoffice, policy.uploadPartSize).endpoints ++
      new SystemRoutes(blobs, storageLabel, ApiVersion, readiness).endpoints

  /** The OpenAPI 3 document of `endpoints`. */
  def openApiJson(endpoints: Endpoints): String =
    OpenAPIDocsInterpreter()
      .serverEndpointsToOpenAPI(
        endpoints,
        Info(
          ApiTitle,
          ApiVersion,
          description = Some("Storefront (`/api/v1/storefront`) and Staff Backoffice (`/api/v1/admin`) BFF APIs.")
        )
      )
      .asJson
      .deepDropNullValues
      .noSpaces

  /** Headroom above one upload part for every other body (JSON requests are a few KiB). */
  val RequestHeadroom: ByteSize = ByteSize.fromBytes(1L << 20)

  /** Largest request body the server accepts: one upload part plus [[RequestHeadroom]]. Files travel through the API
    * in parts of `policy.uploadPartSize` ([[mpbuilder.artwork.UploadParts]]), so the limit stays at one part whatever
    * the file size.
    */
  def maxRequestBytes(policy: ArtworkStoragePolicy): Long = (policy.uploadPartSize + RequestHeadroom).toBytes

  private def isUpload(req: Request[IO]): Boolean =
    val p     = req.uri.path.renderString
    val onBff = p.startsWith(StorefrontApi.Base + "/uploads") || p.startsWith(BackofficeApi.Base + "/uploads")
    onBff && (req.method == Method.POST || (req.method == Method.PUT && p.contains("/parts/")))

  private def isGuestSession(req: Request[IO]): Boolean =
    req.method == Method.POST && req.uri.path.renderString == StorefrontApi.path("session")

  /** Refuses a body announced (`Content-Length`) over `max` before routing (`413`), and cuts off a chunked body that
    * runs over it while it is read.
    */
  private def bodyLimit(max: Long)(routes: HttpRoutes[IO]): HttpRoutes[IO] =
    val limited = EntityLimiter.httpRoutes(routes, max)
    Kleisli { (req: Request[IO]) =>
      if req.contentLength.exists(_ > max) then OptionT.pure[IO](Response[IO](Status.PayloadTooLarge))
      else limited(req)
    }

  /** The http4s app: the endpoints, `/openapi.json`, throttling, the body limit and CORS (browser preflights for
    * JSON POSTs and `Authorization`- / `X-Order-Key`-bearing requests). Credentials are not used (bearer tokens travel
    * in headers), which keeps `*` valid.
    */
  def httpApp(
      endpoints: Endpoints,
      cfg: HttpConfig,
      policy: ArtworkStoragePolicy,
      throttles: Throttles = Throttles.off
  ): HttpApp[IO] =
    lazy val openApi = openApiJson(endpoints)
    val docs         = HttpRoutes.of[IO] { case GET -> Root / "openapi.json" =>
      Ok(openApi).map(_.withContentType(`Content-Type`(org.http4s.MediaType.application.json)))
    }
    val api      = Http4sServerInterpreter[IO]().toRoutes(endpoints) <+> docs
    val uploads  = throttles.uploads.fold(api)(_.middleware(isUpload)(api))
    val sessions = throttles.guestSessions.fold(uploads)(_.middleware(isGuestSession)(uploads))
    val routes   = bodyLimit(maxRequestBytes(policy))(sessions)
    val allowed  = Set(ci"Content-Type", ci"Authorization", CIString(StorefrontApi.OrderKeyHeader))
    val corsBase = CORS.policy.withAllowHeadersIn(allowed).withAllowCredentials(false)
    val cors     =
      if cfg.corsOrigin == "*" then corsBase.withAllowOriginAll
      else corsBase.withAllowOriginHostCi(_ == CIString(cfg.corsOrigin.stripSuffix("/")))
    cors(routes.orNotFound)

  /** Serves `app` on `cfg` for the lifetime of the resource. */
  def start(app: HttpApp[IO], cfg: HttpConfig): Resource[IO, Server] =
    for
      host <- Resource.eval(
        IO.fromOption(Host.fromString(cfg.host))(new IllegalArgumentException(s"bad host ${cfg.host}"))
      )
      port <- Resource.eval(
        IO.fromOption(Port.fromInt(cfg.port))(new IllegalArgumentException(s"bad port ${cfg.port}"))
      )
      server <- EmberServerBuilder
        .default[IO]
        .withHost(host)
        .withPort(port)
        .withHttpApp(app)
        .withShutdownTimeout(scala.concurrent.duration.Duration(1, "s"))
        .build
      _ <- Resource.eval(
        Log.info(
          s"$ApiTitle listening on http://${cfg.host}:${server.address.getPort} (OpenAPI: /openapi.json, Swagger UI: /docs)"
        )
      )
    yield server

  /** Everything a server or a test needs: the endpoints of the given facades served on `cfg`. */
  def serve(
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade,
      blobs: BlobStorage,
      storageLabel: String,
      readiness: => EitherT[IO, String, Unit],
      cfg: HttpConfig,
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      throttles: Throttles = Throttles.off
  ): Resource[IO, Server] =
    start(
      httpApp(endpoints(storefront, backoffice, blobs, storageLabel, readiness, policy), cfg, policy, throttles),
      cfg
    )
