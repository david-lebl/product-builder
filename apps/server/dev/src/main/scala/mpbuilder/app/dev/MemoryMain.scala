package mpbuilder.app
package dev

import zio.*

/** Local zero-DB development entrypoint (`./mill backend.app-dev.run`). */
object MemoryMain extends ZIOAppDefault:

  override def run =
    for
      cfg <- MemoryConfig.load
      _   <- ZIO.logInfo(s"Starting in-memory dev server: $cfg")
      rt  <- DevRuntime.memory(cfg)
      _   <- AppServer.run(rt, cfg.http)
    yield ()
