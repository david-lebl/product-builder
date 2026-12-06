package mpbuilder.app
package dev

import kyo.*

/** Local zero-DB development entrypoint (`./mill backend.app-dev.run`). */
object MemoryMain extends KyoApp:

  run {
    for
      cfg <- MemoryConfig.load
      _   <- Log.info(s"Starting in-memory dev server: $cfg")
      rt  <- DevRuntime.memory(cfg)
      _   <- AppServer.run(rt, cfg.http, cfg.artworkPolicy, cfg.uploadRateLimit, cfg.sessionRateLimit)
    yield ()
  }
