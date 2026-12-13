package mpbuilder.app
package dev

import cats.effect.{ExitCode, IO, IOApp}
import mpbuilder.shared.*

/** Local zero-DB development entrypoint (`./mill apps.server.dev.run`). */
object MemoryMain extends IOApp:

  def run(args: List[String]): IO[ExitCode] =
    MemoryConfig.load.value.flatMap {
      case Left(error) => Log.error(s"Invalid configuration: $error").as(ExitCode.Error)
      case Right(cfg)  =>
        Log.info(s"Starting in-memory dev server: $cfg") *>
          cats.effect.Resource.eval(DevRuntime.memory(cfg)).flatMap(AppServer.run(_, cfg.http)).useForever
    }
