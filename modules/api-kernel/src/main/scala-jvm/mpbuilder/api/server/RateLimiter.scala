package mpbuilder.api
package server

import sttp.model.{Header, StatusCode}
import sttp.shared.Identity
import sttp.tapir.{header, statusCode}
import sttp.tapir.model.ServerRequest
import sttp.tapir.server.interceptor.{
  EndpointInterceptor,
  RequestHandler,
  RequestInterceptor,
  RequestResult,
  Responder,
  ResponseSource
}
import sttp.tapir.server.model.ValuedEndpointOutput

import java.util.concurrent.ConcurrentHashMap

/** Fixed-window throttling settings for a group of routes.
  *
  * Behind a reverse proxy the peer address is the proxy's, so a per-client budget needs a proxy that sets
  * `X-Real-IP` / `X-Forwarded-For` (`trustProxyHeaders = true`; never enable it without such a proxy, the headers
  * are client-controlled otherwise). The global budget always applies and caps the total volume.
  */
final case class RateLimit(
    perClientMaxRequests: Int,
    globalMaxRequests: Int,
    windowSeconds: Int,
    trustProxyHeaders: Boolean
)

/** The server's budgets (plain Scala: edit and redeploy). */
object RateLimit:
  /** Artwork uploads: announcements and parts alike (one part stores up to `ArtworkStoragePolicy.uploadPartSize`,
    * 8 MiB by default — so a client may send ~1.5 GiB per window, the server ~47 GiB).
    */
  val uploads: RateLimit =
    RateLimit(perClientMaxRequests = 200, globalMaxRequests = 6000, windowSeconds = 600, trustProxyHeaders = false)

  /** Guest sessions (`POST /storefront/session`): every one is a database row until it expires. */
  val guestSessions: RateLimit =
    RateLimit(perClientMaxRequests = 30, globalMaxRequests = 3000, windowSeconds = 600, trustProxyHeaders = false)

/** Fixed-window request counter per key (thread-safe, in-process — one budget per server instance). */
final class FixedWindowCounter(maxRequests: Int, windowMillis: Long):
  /** Requests seen in the window starting at `start`, saturating at `maxRequests + 1` (= refused). */
  private final case class Window(start: Long, seen: Int)
  private val windows = new ConcurrentHashMap[String, Window]()

  /** Counts a request for `key` at `nowMillis`; `false` = budget exhausted for the current window. */
  def tryAcquire(key: String, nowMillis: Long): Boolean =
    if windows.size > 50_000 then { val _ = windows.values.removeIf(w => nowMillis - w.start >= windowMillis) }
    val counted = windows.compute(
      key,
      (_, existing) =>
        val current =
          if existing == null || nowMillis - existing.start >= windowMillis then Window(nowMillis, 0) else existing
        current.copy(seen = (current.seen + 1).min(maxRequests + 1))
    )
    counted.seen <= maxRequests

/** Middleware answering `429 Too Many Requests` once a client's or the global budget is spent. */
final class RateLimiter(cfg: RateLimit, clock: () => Long = () => java.lang.System.currentTimeMillis()):
  private val windowMillis = cfg.windowSeconds.toLong * 1000L
  private val perClient    = FixedWindowCounter(cfg.perClientMaxRequests, windowMillis)
  private val global       = FixedWindowCounter(cfg.globalMaxRequests, windowMillis)

  /** Client key from proxy headers, when trusted. */
  def clientKey(headers: Seq[Header]): Option[String] =
    if !cfg.trustProxyHeaders then None
    else
      headers
        .find(_.is("X-Real-IP"))
        .map(_.value.trim)
        .filter(_.nonEmpty)
        .orElse(
          headers
            .find(_.is("X-Forwarded-For"))
            .map(_.value)
            .flatMap(_.split(',').headOption)
            .map(_.trim)
            .filter(_.nonEmpty)
        )

  /** Counts one request; `false` = reject. The per-client budget is checked first so one client cannot drain the global one. */
  def allow(headers: Seq[Header]): Boolean =
    val now = clock()
    clientKey(headers).forall(k => perClient.tryAcquire(k, now)) && global.tryAcquire("*", now)

  /** Counts one request; returns `Right(())` if allowed or `Left(retryAfterSeconds)` when the budget is spent. */
  def check(headers: Seq[Header]): Either[Int, Unit] =
    if allow(headers) then Right(()) else Left(cfg.windowSeconds)

  /** Answers `429 Too Many Requests` (with `Retry-After`) once a client's or the global budget is spent. */
  val interceptor: RequestInterceptor[Identity] =
    interceptorWhen(_ => true)

  /** Applies this limiter only to requests matching `predicate`, leaving other requests untouched. */
  def interceptorWhen(predicate: ServerRequest => Boolean): RequestInterceptor[Identity] =
    new RequestInterceptor[Identity]:
      override def apply[R, B](
          responder: Responder[Identity, B],
          endpointHandler: EndpointInterceptor[Identity] => RequestHandler[Identity, R, B]
      ): RequestHandler[Identity, R, B] =
        val next = endpointHandler(EndpointInterceptor.noop[Identity])
        RequestHandler.from[Identity, R, B] { (request, endpoints, monad) =>
          if !predicate(request) then next(request, endpoints)(using monad)
          else
            check(request.headers) match
              case Right(())        => next(request, endpoints)(using monad)
              case Left(retryAfter) =>
                RequestResult.Response(
                  responder(request, RateLimiter.tooManyRequests(retryAfter)),
                  ResponseSource.RequestHandler
                )
        }

object RateLimiter:

  /** `429 Too Many Requests` output carrying a `Retry-After` header (in seconds). */
  def tooManyRequests(retryAfterSeconds: Int): ValuedEndpointOutput[String] =
    ValuedEndpointOutput(
      statusCode(StatusCode.TooManyRequests).and(header[String]("Retry-After")),
      retryAfterSeconds.toString
    )

  /** No-op interceptor (for tests or routes with throttling disabled). */
  val noopInterceptor: RequestInterceptor[Identity] =
    new RequestInterceptor[Identity]:
      override def apply[R, B](
          responder: Responder[Identity, B],
          endpointHandler: EndpointInterceptor[Identity] => RequestHandler[Identity, R, B]
      ): RequestHandler[Identity, R, B] =
        endpointHandler(EndpointInterceptor.noop[Identity])
