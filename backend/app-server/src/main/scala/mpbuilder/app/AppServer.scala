package mpbuilder.app

import kyo.*
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.notifications.core.NotificationDispatcher

/** Shared HTTP server startup & background lifecycle fibers (session purge + notification outbox dispatcher). */
object AppServer:

  /** Every guest visit leaves a session row: purge ended ones at start-up and then hourly.
    * A failed run is logged and retried on the next cycle.
    */
  private def purgeEndedSessionsForever(rt: AppRuntime)(using Frame): Nothing < Async =
    Loop.forever {
      Abort.run[Throwable](rt.identity.purgeEndedSessions).map {
        case Result.Success(n) => Log.info(s"Purged $n ended sessions")
        case other             => Log.warn(s"Session purge failed: $other")
      }.andThen(Async.sleep(1.hour))
    }

  /** Launches background fibers, binds the HTTP server to the enclosing `Scope`, and awaits shutdown. */
  def run(
      rt: AppRuntime,
      http: HttpConfig,
      artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      uploadRateLimit: RateLimit = RateLimit.uploads,
      sessionRateLimit: RateLimit = RateLimit.guestSessions,
  )(using Frame): Unit < (Async & Scope & Abort[HttpBindException]) =
    for
      _      <- Fiber.init(purgeEndedSessionsForever(rt))
      _      <- Fiber.init(NotificationDispatcher.loop(rt.notifications, 2.seconds))
      server <- ApiHttpServer.start(
                  ApiHttpServer.handlers(
                    rt.storefront,
                    rt.backoffice,
                    rt.blobs,
                    rt.storageLabel,
                    rt.readiness(),
                    Throttles(uploadRateLimit, sessionRateLimit),
                  ),
                  http,
                  artworkPolicy,
                )
      _      <- server.await
    yield ()
