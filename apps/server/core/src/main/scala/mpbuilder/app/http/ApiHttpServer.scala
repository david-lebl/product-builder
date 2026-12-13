package mpbuilder.app.http

import mpbuilder.api.server.{RateLimit, RateLimiter}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.backoffice.http.BackofficeRoutes
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.storefront.http.StorefrontRoutes
import mpbuilder.storefront.http.api.StorefrontApi
import zio.*
import zio.http.*
import zio.http.endpoint.openapi.{OpenAPI, OpenAPIGen}
import zio.http.netty.NettyConfig

final case class HttpConfig(
    host: String = "0.0.0.0",
    port: Int = 8080,
    /** Allowed browser origin for CORS: `*` (any) or exactly one origin. The static SPA usually runs on another origin. */
    corsOrigin: String = "*"
)

/** Rate-limit middleware of the throttled route groups. */
final case class Throttles(uploads: HandlerAspect[Any, Unit], guestSessions: HandlerAspect[Any, Unit])

object Throttles:
  /** No throttling (tests that are not about it). */
  val off: Throttles = Throttles(HandlerAspect.identity, HandlerAspect.identity)

  def apply(uploads: RateLimit, guestSessions: RateLimit): Throttles =
    Throttles(RateLimiter(uploads).aspect, RateLimiter(guestSessions).aspect)

/** Assembles every route (+ the generated OpenAPI document at `/openapi.json`, Swagger UI at `/docs`) into one server. */
object ApiHttpServer:

  val ApiTitle   = "PrintCraft Platform API"
  val ApiVersion = "1.0.0"

  def routes(
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade,
      blobs: BlobStorage,
      storageLabel: String,
      readiness: => IO[String, Unit],
      throttles: Throttles = Throttles.off,
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default
  ): Routes[Any, Response] =
    val sf      = StorefrontRoutes(storefront, throttles.uploads, throttles.guestSessions, policy.uploadPartSize)
    val bo      = BackofficeRoutes(backoffice, throttles.uploads, policy.uploadPartSize)
    val system  = new SystemRoutes(blobs, storageLabel, ApiVersion, readiness)
    val openApi = openApiDocument(sf.endpoints ++ bo.endpoints ++ system.endpoints)
    sf.routes ++ bo.routes ++ system.routes ++ SystemRoutes.docs(openApi.toJson)

  private def openApiDocument(endpoints: List[zio.http.endpoint.Endpoint[?, ?, ?, ?, ?]]): OpenAPI =
    OpenAPIGen
      .fromEndpoints(ApiTitle, ApiVersion, endpoints)
      .copy(info =
        OpenAPI.Info(
          ApiTitle,
          Some(
            zio.http.codec.Doc.p("Storefront (`/api/v1/storefront`) and Staff Backoffice (`/api/v1/admin`) BFF APIs.")
          ),
          None,
          None,
          None,
          ApiVersion
        )
      )

  /** Headroom above one upload part for every other body (JSON requests are a few KiB). */
  val RequestHeadroom: ByteSize = 1.mib

  /** Largest request body the server accepts: one upload part plus [[RequestHeadroom]].
    *
    * Request bodies are aggregated before routing (request streaming is off), so files travel through the API in
    * parts of `policy.uploadPartSize` ([[mpbuilder.artwork.UploadParts]]): the limit, and so the memory one request
    * can pin, stays at one part whatever the file size.
    */
  def maxRequestBytes(policy: ArtworkStoragePolicy): Int =
    (policy.uploadPartSize + RequestHeadroom).toBytes.min(Int.MaxValue.toLong).toInt

  def serverConfig(cfg: HttpConfig, policy: ArtworkStoragePolicy): Server.Config =
    Server.Config.default
      .binding(cfg.host, cfg.port)
      .disableRequestStreaming(maxRequestBytes(policy))

  /** CORS covers browser preflights (`OPTIONS` before JSON POSTs, `Authorization`- and `X-Order-Key`-bearing requests)
    * for every route. Credentials are not used (bearer tokens travel in headers), which keeps `*` valid.
    *
    * zio-http answers a preflight with the requested headers it finds in this list, compared case-sensitively;
    * browsers send them lowercased, other clients usually canonical, so both spellings are listed.
    */
  def cors(cfg: HttpConfig): Middleware[Any] =
    val names   = List("Content-Type", "Authorization", StorefrontApi.OrderKeyHeader)
    val allowed = Header.AccessControlAllowHeaders((names ++ names.map(_.toLowerCase))*)
    Middleware.cors(
      Middleware.CorsConfig(
        allowedOrigin = origin =>
          if cfg.corsOrigin == "*" then Some(Header.AccessControlAllowOrigin.All)
          else
            Option
              .when(Header.Origin.render(origin) == cfg.corsOrigin)(Header.AccessControlAllowOrigin.Specific(origin))
        ,
        allowedHeaders = allowed,
        allowCredentials = Header.AccessControlAllowCredentials.DoNotAllow
      )
    )

  /** Binds the server to the enclosing `Scope` (closed when the scope ends); returns the bound port. */
  def start(routes: Routes[Any, Response], cfg: HttpConfig, policy: ArtworkStoragePolicy): RIO[Scope, Int] =
    for
      server <- Server.customized.build.provideSomeLayer[Scope](
        ZLayer.succeed(serverConfig(cfg, policy)) ++ ZLayer.succeed(NettyConfig.defaultWithFastShutdown)
      )
      port <- Server.install(routes @@ cors(cfg)).provideEnvironment(server)
      _ <- ZIO.logInfo(s"$ApiTitle listening on http://${cfg.host}:$port (OpenAPI: /openapi.json, Swagger UI: /docs)")
    yield port
