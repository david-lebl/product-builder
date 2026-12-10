package mpbuilder.app

import zio.*
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.design.core.ProductionPdfDispatcher
import mpbuilder.notifications.core.NotificationDispatcher

/** Shared HTTP server startup & background lifecycle fibers (housekeeping + notification & PDF workers). */
object AppServer:

  /** Launches background fibers, binds the HTTP server to the enclosing `Scope`, and awaits shutdown. */
  def run(
      rt: AppRuntime,
      http: HttpConfig,
      artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      uploadRateLimit: RateLimit = RateLimit.uploads,
      sessionRateLimit: RateLimit = RateLimit.guestSessions
  ): RIO[Scope, Nothing] =
    for
      _ <- ZIO.foreachDiscard(rt.housekeeping)(job => Housekeeping.loop(job).forkScoped)
      _ <- NotificationDispatcher.loop(rt.notifications, 2.seconds).forkScoped
      _ <- ProductionPdfDispatcher.loop(rt.production, 1.second).forkScoped
      _ <- ApiHttpServer.start(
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
      never <- ZIO.never
    yield never
