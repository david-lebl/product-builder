package mpbuilder.app
package dev

import mpbuilder.shared.{PlatformLog, either, ok}
import ox.{ExitCode, Ox, OxApp}

/** Local zero-DB development entrypoint (`./mill apps.server.dev.run`). */
object MemoryMain extends OxApp:

  override def run(args: Vector[String])(using Ox): ExitCode =
    val result = either[String, Unit] {
      val cfg = MemoryConfig.load.ok
      PlatformLog.info(s"Starting in-memory dev server: $cfg")
      val rt = DevRuntime.memory(cfg)
      AppServer.run(rt, cfg.http)
    }
    result match
      case Right(()) => ExitCode.Success
      case Left(err) =>
        PlatformLog.error(s"Failed to start in-memory dev server: $err")
        ExitCode.Failure(1)
