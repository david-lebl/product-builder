package mpbuilder.app

import kyo.*
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.notifications.core.NotificationDispatcher

/** Shared HTTP server startup & background lifecycle fibers (housekeeping + notification outbox dispatcher). */
object AppServer:

  /** Launches background fibers, binds the HTTP server to the enclosing `Scope`, and awaits shutdown. */
  def run(
      rt: AppRuntime,
      http: HttpConfig,
      artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      uploadRateLimit: RateLimit = RateLimit.uploads,
      sessionRateLimit: RateLimit = RateLimit.guestSessions,
  )(using Frame): Unit < (Async & Scope & Abort[HttpBindException]) =
    for
      _      <- Kyo.foreachDiscard(rt.housekeeping)(job => Fiber.init(Housekeeping.loop(job)))
      _      <- Fiber.init(NotificationDispatcher.loop(rt.notifications, 2.seconds))
      server <- ApiHttpServer.start(
                  ApiHttpServer.handlers(
                    rt.storefront,
                    rt.backoffice,
                    rt.blobs,
                    rt.storageLabel,
                    rt.readiness(),
                    Throttles(uploadRateLimit, sessionRateLimit),
                    artworkPolicy,
                  ),
                  http,
                  artworkPolicy,
                )
      _      <- server.await
    yield ()
