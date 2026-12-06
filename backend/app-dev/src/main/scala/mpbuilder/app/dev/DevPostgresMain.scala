package mpbuilder.app
package dev

import kyo.*

/** Local PostgreSQL dev entrypoint: migrations + optional full demo seeding behind HTTP. */
object DevPostgresMain extends KyoApp:

  run {
    for
      cfg <- DevPostgresConfig.load
      _   <- Log.info(s"Starting dev postgres server: $cfg")
      rt  <- DevRuntime.postgres(cfg).mapAbort(_.message)
      _   <- AppServer.run(rt, cfg.http)
    yield ()
  }
