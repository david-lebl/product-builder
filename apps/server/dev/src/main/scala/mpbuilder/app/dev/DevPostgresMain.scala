package mpbuilder.app
package dev

import cats.effect.{ExitCode, IO, IOApp}
import mpbuilder.shared.*

/** Local PostgreSQL development entrypoint with full demo seeding:
  * `./mill apps.server.dev.runMain mpbuilder.app.dev.DevPostgresMain`.
  */
object DevPostgresMain extends IOApp:

  def run(args: List[String]): IO[ExitCode] =
    DevPostgresConfig.load.value.flatMap {
      case Left(error) => Log.error(s"Invalid configuration: $error").as(ExitCode.Error)
      case Right(cfg)  =>
        Log.info(s"Starting dev PostgreSQL server: $cfg") *>
          DevRuntime.postgres(cfg).flatMap(AppServer.run(_, cfg.http)).useForever
    }
