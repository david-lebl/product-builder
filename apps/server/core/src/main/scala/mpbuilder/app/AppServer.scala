package mpbuilder.app

import cats.effect.{IO, Resource}
import cats.syntax.all.*
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.design.core.ProductionPdfDispatcher
import mpbuilder.notifications.core.NotificationDispatcher
import org.http4s.server.Server

import scala.concurrent.duration.*

/** Shared HTTP server startup & background lifecycle fibers (housekeeping + notification & PDF workers). */
object AppServer:

  /** The background fibers and the HTTP server, for the lifetime of the resource (`.useForever` in the mains). */
  def run(
      rt: AppRuntime,
      http: HttpConfig,
      artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      uploadRateLimit: RateLimit = RateLimit.uploads,
      sessionRateLimit: RateLimit = RateLimit.guestSessions
  ): Resource[IO, Server] =
    for
      _      <- rt.housekeeping.traverse_(job => Housekeeping.loop(job).background)
      _      <- NotificationDispatcher.loop(rt.notifications, 2.seconds).background
      _      <- ProductionPdfDispatcher.loop(rt.production, 1.second).background
      server <- ApiHttpServer.serve(
        rt.storefront,
        rt.backoffice,
        rt.blobs,
        rt.storageLabel,
        rt.readiness(),
        http,
        artworkPolicy,
        Throttles(uploadRateLimit, sessionRateLimit)
      )
    yield server
