package mpbuilder.app
package dev

import kyo.*

/** Zero-DB local dev entrypoint: in-memory `SampleShowcaseRuntime` behind HTTP. */
object MemoryMain extends KyoApp:

  run {
    for
      cfg <- MemoryConfig.load
      _   <- Log.info(s"Starting dev memory server: $cfg")
      rt  <- DevRuntime.memory(cfg)
      _   <- AppServer.run(rt, cfg.http)
    yield ()
  }
