package mpbuilder.app
package dev

import mpbuilder.platform.db.DbError
import mpbuilder.shared.{BlobError, PlatformLog, either, ok}
import ox.{ExitCode, Ox, OxApp}

/** Local PostgreSQL development entrypoint with full demo seeding:
  * `./mill apps.server.dev.runMain mpbuilder.app.dev.DevPostgresMain`.
  */
object DevPostgresMain extends OxApp:

  override def run(args: Vector[String])(using Ox): ExitCode =
    val result = either[String, Unit] {
      val cfg = DevPostgresConfig.load.ok
      PlatformLog.info(s"Starting dev PostgreSQL server: $cfg")
      val rt = DevRuntime
        .postgres(cfg)
        .left
        .map {
          case e: DbError   => e.message
          case e: BlobError => e.message
        }
        .ok
      AppServer.run(rt, cfg.http)
    }
    result match
      case Right(()) => ExitCode.Success
      case Left(err) =>
        PlatformLog.error(s"Failed to start dev PostgreSQL server: $err")
        ExitCode.Failure(1)
