package mpbuilder.api
package server

import kyo.*

import java.util.concurrent.ConcurrentHashMap

/** Upload throttling settings.
  *
  * kyo-http does not expose the peer address, so a per-client budget needs a reverse proxy that sets
  * `X-Real-IP` / `X-Forwarded-For` (`trustProxyHeaders = true`; never enable it without such a proxy, the headers
  * are client-controlled otherwise). The global budget always applies and caps total upload volume.
  */
final case class UploadRateLimit(
    perClientMaxRequests: Int,
    globalMaxRequests: Int,
    windowSeconds: Int,
    trustProxyHeaders: Boolean,
)

object UploadRateLimit:
  /** The server's upload budget (plain Scala: edit and redeploy). */
  val default: UploadRateLimit =
    UploadRateLimit(perClientMaxRequests = 20, globalMaxRequests = 600, windowSeconds = 600, trustProxyHeaders = false)

/** Fixed-window request counter per key (thread-safe, in-process — one budget per server instance). */
final class FixedWindowCounter(maxRequests: Int, windowMillis: Long):
  private final class Window(val start: Long, var count: Int)
  private val windows = new ConcurrentHashMap[String, Window]()

  /** Counts a request for `key` at `nowMillis`; `false` = budget exhausted for the current window. */
  def tryAcquire(key: String, nowMillis: Long): Boolean =
    if windows.size > 50_000 then windows.values.removeIf(w => nowMillis - w.start >= windowMillis)
    var allowed = false
    windows.compute(
      key,
      (_, existing) =>
        val w = if existing == null || nowMillis - existing.start >= windowMillis then Window(nowMillis, 0) else existing
        allowed = w.count < maxRequests
        if allowed then w.count += 1
        w,
    )
    allowed

/** `HttpFilter` answering `429 Too Many Requests` once a client's or the global upload budget is spent. */
final class UploadRateLimiter(cfg: UploadRateLimit, clock: () => Long = () => java.lang.System.currentTimeMillis()):
  private val windowMillis = cfg.windowSeconds.toLong * 1000L
  private val perClient    = FixedWindowCounter(cfg.perClientMaxRequests, windowMillis)
  private val global       = FixedWindowCounter(cfg.globalMaxRequests, windowMillis)

  /** Client key from proxy headers, when trusted. */
  def clientKey(headers: HttpHeaders): Option[String] =
    if !cfg.trustProxyHeaders then None
    else
      headers.get("X-Real-IP").toOption.map(_.trim).filter(_.nonEmpty)
        .orElse(headers.get("X-Forwarded-For").toOption.flatMap(_.split(',').headOption).map(_.trim).filter(_.nonEmpty))

  /** Counts one request; `false` = reject. The per-client budget is checked first so one client cannot drain the global one. */
  def allow(headers: HttpHeaders): Boolean =
    val now = clock()
    clientKey(headers).forall(k => perClient.tryAcquire(k, now)) && global.tryAcquire("*", now)

  val filter: HttpFilter.Passthrough[Nothing] =
    val limiter = this
    val tooMany = HttpResponse.Halt(HttpResponse.tooManyRequests.setHeader("Retry-After", cfg.windowSeconds.toString))
    new HttpFilter.Passthrough[Nothing]:
      def apply[In, Out, E2, S](
          request: HttpRequest[In],
          next: HttpRequest[In] => HttpResponse[Out] < (S & Async & Abort[E2 | HttpResponse.Halt]),
      )(using Frame): HttpResponse[Out] < (S & Async & Abort[E2 | HttpResponse.Halt]) =
        Sync.defer(limiter.allow(request.headers)).map(ok => if ok then next(request) else Abort.fail(tooMany))
