package mpbuilder.app.http

import kyo.*
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.backoffice.http.BackofficeRoutes
import mpbuilder.api.server.{RateLimit, RateLimiter}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.shared.BlobStorage
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.storefront.http.StorefrontRoutes
import mpbuilder.storefront.http.api.StorefrontApi

final case class HttpConfig(
    host: String = "0.0.0.0",
    port: Int = 8080,
    /** Allowed browser origin for CORS: `*` (any) or exactly one origin. The static SPA usually runs on another origin. */
    corsOrigin: String = "*"
)

/** Rate-limit filters of the throttled route groups. */
final case class Throttles(uploads: HttpFilter.Passthrough[Nothing], guestSessions: HttpFilter.Passthrough[Nothing])

object Throttles:
  /** No throttling (tests that are not about it). */
  val off: Throttles = Throttles(HttpFilter.noop, HttpFilter.noop)

  def apply(uploads: RateLimit, guestSessions: RateLimit): Throttles =
    Throttles(RateLimiter(uploads).filter, RateLimiter(guestSessions).filter)

/** Assembles every kyo-http handler (+ generated OpenAPI at `/openapi.json`, Swagger UI at `/docs`) into one server. */
object ApiHttpServer:

  val ApiTitle   = "PrintCraft Platform API"
  val ApiVersion = "1.0.0"

  def handlers(
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade,
      blobs: BlobStorage,
      storageLabel: String,
      readiness: => Unit < (Async & Abort[String]),
      throttles: Throttles = Throttles.off,
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default
  ): Seq[HttpHandler[?, ?, ?]] =
    StorefrontRoutes(storefront, throttles.uploads, throttles.guestSessions, policy.uploadPartSize).handlers ++
      BackofficeRoutes(backoffice, throttles.uploads, policy.uploadPartSize).handlers ++
      new SystemRoutes(blobs, storageLabel, ApiVersion, readiness).handlers

  /** Headroom above one upload part for every other body (JSON requests are a few KiB). */
  val RequestHeadroom: ByteSize = 1.mib

  /** Largest request body the server accepts: one upload part plus [[RequestHeadroom]].
    *
    * kyo-http 1.0.0-RC7 buffers every `Content-Length` request body — `bodyStream` routes included — and refuses one
    * over `maxContentLength` before routing; only `Transfer-Encoding: chunked` bodies really stream. Browsers send
    * file bytes with a `Content-Length`, which is why files travel through the API in parts of
    * `policy.uploadPartSize` ([[mpbuilder.artwork.UploadParts]]): the limit, and so the memory one request can pin,
    * stays at one part whatever the file size.
    */
  def maxRequestBytes(policy: ArtworkStoragePolicy): Int =
    (policy.uploadPartSize + RequestHeadroom).toBytes.min(Int.MaxValue.toLong).toInt

  /** CORS covers browser preflights (`OPTIONS` before JSON POSTs, `Authorization`- and `X-Order-Key`-bearing requests) for every
    * route. Credentials are not used (bearer tokens travel in headers), which keeps `*` valid.
    */
  def serverConfig(cfg: HttpConfig, policy: ArtworkStoragePolicy): HttpServerConfig =
    HttpServerConfig.default
      .host(cfg.host)
      .port(cfg.port)
      .maxContentLength(maxRequestBytes(policy))
      .cors(
        HttpServerConfig.Cors(
          allowOrigin = cfg.corsOrigin,
          allowHeaders = Seq("Content-Type", "Authorization", StorefrontApi.OrderKeyHeader)
        )
      )
      .openApi(
        "/openapi.json",
        ApiTitle,
        ApiVersion,
        Some("Storefront (`/api/v1/storefront`) and Staff Backoffice (`/api/v1/admin`) BFF APIs.")
      )

  /** Binds the server to the enclosing `Scope` (closed when the scope ends). */
  def start(handlers: Seq[HttpHandler[?, ?, ?]], cfg: HttpConfig, policy: ArtworkStoragePolicy)(using
      Frame
  ): HttpServer < (Async & Scope & Abort[HttpBindException]) =
    HttpServer.init(serverConfig(cfg, policy))(handlers*).map { server =>
      Log
        .info(s"$ApiTitle listening on http://${cfg.host}:${server.port} (OpenAPI: /openapi.json, Swagger UI: /docs)")
        .andThen(server)
    }
