package mpbuilder.app

import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.design.core.ProductionPdfDispatcher
import mpbuilder.notifications.core.NotificationDispatcher
import ox.{Ox, forkDiscard, never, sleep, supervised}

import scala.concurrent.duration.*

/** Shared HTTP server startup & background lifecycle loops (housekeeping + notification & PDF workers). */
object AppServer:

  /** Launches background loops, binds the HTTP server to the enclosing [[Ox]] scope, and awaits shutdown. */
  def run(
      rt: AppRuntime,
      http: HttpConfig,
      artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      uploadRateLimit: RateLimit = RateLimit.uploads,
      sessionRateLimit: RateLimit = RateLimit.guestSessions
  )(using Ox): Unit =
    supervised {
      rt.housekeeping.foreach(job => forkDiscard(Housekeeping.loop(job)))
      forkDiscard {
        while true do
          NotificationDispatcher.tick(rt.notifications)
          sleep(2.seconds)
      }
      forkDiscard {
        ProductionPdfDispatcher.recoverStale(rt.production)
        while true do
          ProductionPdfDispatcher.tick(rt.production)
          sleep(1.second)
      }
      val _ = ApiHttpServer.start(
        ApiHttpServer.routes(
          rt.storefront,
          rt.backoffice,
          rt.blobs,
          rt.storageLabel,
          rt.readiness(),
          Throttles(uploadRateLimit, sessionRateLimit),
          artworkPolicy
        ),
        http,
        artworkPolicy
      )
      never
    }
