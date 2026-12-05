package mpbuilder.app

import kyo.*
import mpbuilder.app.http.{ApiHttpServer, Throttles}
import mpbuilder.notifications.core.NotificationDispatcher

/** Composition root: `./mill backend.app.run --storage=memory|postgres`. */
object Main extends KyoApp:

  /** Every guest visit leaves a session row: purge ended ones at start-up and then hourly. A failed run is logged
    * and retried on the next cycle.
    */
  private def purgeEndedSessionsForever(rt: AppRuntime)(using Frame): Nothing < Async =
    Loop.forever {
      Abort.run[Throwable](rt.identity.purgeEndedSessions).map {
        case Result.Success(n) => Log.info(s"Purged $n ended sessions")
        case other             => Log.warn(s"Session purge failed: $other")
      }.andThen(Async.sleep(1.hour))
    }

  run {
    for
      cfg    <- AppConfig.load(args)
      _      <- Log.info(
                  s"Starting with storage=${cfg.storage}, port=${cfg.http.port}, mail=${cfg.mail}" +
                    (if cfg.mailAllowSuffixes.nonEmpty then s", mailAllowSuffixes=${cfg.mailAllowSuffixes.mkString(",")}" else "")
                )
      rt     <- AppRuntime.fromConfig(cfg)
      _      <- Fiber.init(purgeEndedSessionsForever(rt))
      _      <- Fiber.init(NotificationDispatcher.loop(rt.notifications, 2.seconds))
      server <- ApiHttpServer.start(
                  ApiHttpServer.handlers(
                    rt.storefront,
                    rt.backoffice,
                    rt.blobs,
                    rt.storageLabel,
                    rt.readiness(),
                    Throttles(cfg.uploadRateLimit, cfg.sessionRateLimit),
                  ),
                  cfg.http,
                  cfg.artworkPolicy,
                )
      _      <- server.await
    yield ()
  }
