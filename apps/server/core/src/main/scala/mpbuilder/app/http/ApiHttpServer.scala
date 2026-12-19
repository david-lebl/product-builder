package mpbuilder.app.http

import io.circe.syntax.*
import mpbuilder.api.server.{ApiServer, RateLimit, RateLimiter}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.backoffice.http.BackofficeRoutes
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.storefront.http.StorefrontRoutes
import mpbuilder.storefront.http.api.StorefrontApi
import ox.Ox
import sttp.apispec.openapi.{Info, OpenAPI}
import sttp.apispec.openapi.circe.*
import sttp.model.StatusCode
import sttp.shared.Identity
import sttp.tapir.{AnyEndpoint, statusCode}
import sttp.tapir.docs.openapi.OpenAPIDocsInterpreter
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.interceptor.{
  EndpointInterceptor,
  RequestHandler,
  RequestInterceptor,
  RequestResult,
  Responder,
  ResponseSource
}
import sttp.tapir.server.interceptor.cors.{CORSConfig, CORSInterceptor}
import sttp.tapir.server.model.ValuedEndpointOutput
import sttp.tapir.server.netty.NettyConfig
import sttp.tapir.server.netty.sync.{NettySyncServer, NettySyncServerOptions}

import scala.concurrent.duration.*

final case class HttpConfig(
    host: String = "0.0.0.0",
    port: Int = 8080,
    /** Allowed browser origin for CORS: `*` (any) or exactly one origin. The static SPA usually runs on another origin. */
    corsOrigin: String = "*"
)

/** Rate-limit interceptors of the throttled route groups. */
final case class Throttles(uploads: RequestInterceptor[Identity], guestSessions: RequestInterceptor[Identity])

object Throttles:
  /** No throttling (tests that are not about it). */
  val off: Throttles = Throttles(RateLimiter.noopInterceptor, RateLimiter.noopInterceptor)

  def apply(uploads: RateLimit, guestSessions: RateLimit): Throttles =
    Throttles(RateLimiter(uploads).interceptor, RateLimiter(guestSessions).interceptor)

/** Assembled server endpoints and request interceptors ready to hand to [[ApiHttpServer.start]]. */
final case class ApiRoutes(
    endpoints: List[ServerEndpoint[Any, Identity]],
    interceptors: List[RequestInterceptor[Identity]]
)

/** Assembles every route (+ the generated OpenAPI document at `/openapi.json`, Swagger UI at `/docs`) into one server. */
object ApiHttpServer:

  val ApiTitle   = "PrintCraft Platform API"
  val ApiVersion = "1.0.0"

  def routes(
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade,
      blobs: BlobStorage,
      storageLabel: String,
      readiness: => Either[String, Unit],
      throttles: Throttles = Throttles.off,
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default
  ): ApiRoutes =
    val sf      = StorefrontRoutes(storefront, throttles.uploads, throttles.guestSessions, policy.uploadPartSize)
    val bo      = BackofficeRoutes(backoffice, throttles.uploads, policy.uploadPartSize)
    val system  = new SystemRoutes(blobs, storageLabel, ApiVersion, readiness)
    val openApi = openApiDocument(sf.endpoints ++ bo.endpoints ++ system.endpoints)
    ApiRoutes(
      endpoints = sf.serverEndpoints ++ bo.serverEndpoints ++ system.serverEndpoints ++
        SystemRoutes.docs(openApi.asJson.noSpaces),
      interceptors = sf.interceptors ++ bo.interceptors
    )

  def openApiDocument(endpoints: List[AnyEndpoint]): OpenAPI =
    OpenAPIDocsInterpreter().toOpenAPI(
      endpoints,
      Info(
        title = ApiTitle,
        version = ApiVersion,
        description = Some("Storefront (`/api/v1/storefront`) and Staff Backoffice (`/api/v1/admin`) BFF APIs.")
      )
    )

  /** Headroom above one upload part for every other body (JSON requests are a few KiB). */
  val RequestHeadroom: ByteSize = 1.mib

  /** Largest request body the server accepts: one upload part plus [[RequestHeadroom]].
    *
    * Files travel through the API in parts of `policy.uploadPartSize` ([[mpbuilder.artwork.UploadParts]]), so the
    * memory one request can pin stays at one part whatever the file size.
    */
  def maxRequestBytes(policy: ArtworkStoragePolicy): Int =
    (policy.uploadPartSize + RequestHeadroom).toBytes.min(Int.MaxValue.toLong).toInt

  /** Rejects requests whose `Content-Length` exceeds `maxBytes` with `413 Payload Too Large` before routing reads the body. */
  def maxBodyLengthInterceptor(maxBytes: Int): RequestInterceptor[Identity] =
    new RequestInterceptor[Identity]:
      override def apply[R, B](
          responder: Responder[Identity, B],
          endpointHandler: EndpointInterceptor[Identity] => RequestHandler[Identity, R, B]
      ): RequestHandler[Identity, R, B] =
        val next = endpointHandler(EndpointInterceptor.noop[Identity])
        RequestHandler.from[Identity, R, B] { (request, endpoints, monad) =>
          if request.contentLength.exists(_ > maxBytes.toLong) then
            RequestResult.Response(
              responder(request, ValuedEndpointOutput(statusCode(StatusCode.PayloadTooLarge), ())),
              ResponseSource.RequestHandler
            )
          else next(request, endpoints)(using monad)
        }

  /** CORS covers browser preflights (`OPTIONS` before JSON POSTs, `Authorization`- and `X-Order-Key`-bearing requests)
    * for every route. Credentials are not used (bearer tokens travel in headers), which keeps `*` valid.
    */
  def corsConfig(cfg: HttpConfig): CORSConfig =
    val base =
      if cfg.corsOrigin == "*" then CORSConfig.default.allowAllOrigins
      else CORSConfig.default.allowMatchingOrigins(_ == cfg.corsOrigin)
    base.denyCredentials.allowAllMethods
      .allowHeaders("Content-Type", "Authorization", StorefrontApi.OrderKeyHeader)
      .preflightResponseStatusCode(StatusCode.NoContent)

  /** Binds the server to the enclosing [[Ox]] scope (stopped when the scope ends); returns the bound port. */
  def start(routes: ApiRoutes, cfg: HttpConfig, policy: ArtworkStoragePolicy)(using Ox): Int =
    val base = ApiServer
      .customiseInterceptors(NettySyncServerOptions.customiseInterceptors)
      .corsInterceptor(CORSInterceptor.customOrThrow[Identity](corsConfig(cfg)))
      .prependInterceptor(maxBodyLengthInterceptor(maxRequestBytes(policy)))
    val options = routes.interceptors
      .foldLeft(base)(_.addInterceptor(_))
      .options
    val nettyConfig = NettyConfig.default
      .host(cfg.host)
      .port(cfg.port)
      .withGracefulShutdownTimeout(1.second)
    val binding = NettySyncServer(options, nettyConfig)
      .addEndpoints(routes.endpoints)
      .start()
    ox.releaseAfterScope(binding.stop())
    PlatformLog.info(
      s"$ApiTitle listening on http://${cfg.host}:${binding.port} (OpenAPI: /openapi.json, Swagger UI: /docs)"
    )
    binding.port
