package mpbuilder.app
package dev

import zio.*
import mpbuilder.platform.db.DbError
import mpbuilder.shared.BlobError

/** Local PostgreSQL development entrypoint with full demo seeding:
  * `./mill backend.app-dev.runMain mpbuilder.app.dev.DevPostgresMain`.
  */
object DevPostgresMain extends ZIOAppDefault:

  override def run =
    for
      cfg <- DevPostgresConfig.load
      _   <- ZIO.logInfo(s"Starting dev PostgreSQL server: $cfg")
      rt  <- DevRuntime.postgres(cfg).mapError {
        case e: DbError   => e.message
        case e: BlobError => e.message
      }
      _ <- AppServer.run(rt, cfg.http)
    yield ()
