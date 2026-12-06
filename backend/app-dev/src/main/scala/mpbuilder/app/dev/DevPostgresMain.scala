package mpbuilder.app
package dev

import kyo.*

/** Local PostgreSQL development entrypoint with full demo seeding:
  * `./mill backend.app-dev.runMain mpbuilder.app.dev.DevPostgresMain`.
  */
object DevPostgresMain extends KyoApp:

  run {
    for
      cfg <- DevPostgresConfig.load
      _   <- Log.info(s"Starting dev PostgreSQL server: $cfg")
      rt  <- DevRuntime.postgres(cfg).mapAbort(_.message)
      _   <- AppServer.run(rt, cfg.http, cfg.artworkPolicy, cfg.uploadRateLimit, cfg.sessionRateLimit)
    yield ()
  }
