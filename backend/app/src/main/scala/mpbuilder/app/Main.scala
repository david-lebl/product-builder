package mpbuilder.app

import kyo.*
import mpbuilder.app.http.{ApiHttpServer, Throttles}

/** Composition root: `./mill backend.app.run --storage=memory|postgres`. */
object Main extends KyoApp:

  run {
    for
      cfg    <- AppConfig.load(args)
      _      <- Log.info(s"Starting with storage=${cfg.storage}, port=${cfg.http.port}")
      rt     <- AppRuntime.fromConfig(cfg)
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
