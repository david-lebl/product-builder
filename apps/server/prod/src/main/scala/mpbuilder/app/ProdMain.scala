package mpbuilder.app

import mpbuilder.shared.{PlatformLog, either, ok}
import ox.{ExitCode, Ox, OxApp}

/** Production entrypoint (`./mill apps.server.prod.assembly` → `mpbuilder.app.ProdMain`).
  *
  * Always runs on PostgreSQL + configured blob storage (`LocalFileBlobStorage` default, or `GcsBlobStorage`) +
  * cached `AresCompanyRegistry`, bootstrapping catalog and pricing when empty (never demo users, staff, customers,
  * orders, or artwork).
  */
object ProdMain extends OxApp:

  override def run(args: Vector[String])(using Ox): ExitCode =
    val result = either[String, Unit] {
      val cfg = ProdConfig.load.ok
      PlatformLog.info(s"Starting production server: $cfg")
      val rt = PostgresRuntime.prod(cfg).ok
      AppServer.run(rt, cfg.http)
    }
    result match
      case Right(()) => ExitCode.Success
      case Left(err) =>
        PlatformLog.error(s"Failed to start production server: $err")
        ExitCode.Failure(1)
