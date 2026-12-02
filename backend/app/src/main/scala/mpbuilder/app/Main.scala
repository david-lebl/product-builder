package mpbuilder.app

import kyo.*
import mpbuilder.app.http.ApiHttpServer
import mpbuilder.identity.IdentityService
import mpbuilder.shared.Effects

/** Composition root: `./mill backend.app.run --storage=memory|postgres`. */
object Main extends KyoApp:

  private val SessionPurgeInterval: Duration = 1.hour

  private def purgeSessionsSafely(identity: IdentityService)(using Frame): Unit < Async =
    Abort.run[Throwable](Abort.catching[Throwable](identity.purgeEndedSessions)).flatMap {
      case Result.Success(n) =>
        Effects.when(n > 0)(Log.info(s"Purged $n ended identity session(s)"))
      case Result.Failure(err) =>
        Log.warn(s"Ended session purge failed: ${err.getMessage}")
      case Result.Panic(err) =>
        Log.warn(s"Ended session purge failed: ${err.getMessage}")
    }

  run {
    for
      cfg    <- AppConfig.load(args)
      _      <- Log.info(s"Starting with storage=${cfg.storage}, port=${cfg.http.port}")
      rt     <- AppRuntime.fromConfig(cfg)
      _      <- purgeSessionsSafely(rt.identity)
      _      <- Fiber.init(Loop.forever(Async.sleep(SessionPurgeInterval).andThen(purgeSessionsSafely(rt.identity))))
      server <- ApiHttpServer.start(
                  ApiHttpServer.handlers(rt.storefront, rt.backoffice, rt.blobs, rt.storageLabel, rt.readiness()),
                  cfg.http,
                )
      _      <- server.await
    yield ()
  }
