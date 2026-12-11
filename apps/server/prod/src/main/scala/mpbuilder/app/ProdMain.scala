package mpbuilder.app

import cats.effect.{ExitCode, IO, IOApp}
import mpbuilder.shared.*

/** Production entrypoint (`./mill apps.server.prod.assembly` → `mpbuilder.app.ProdMain`).
  *
  * Always runs on PostgreSQL + configured blob storage (`LocalFileBlobStorage` default, or `GcsBlobStorage`) +
  * cached `AresCompanyRegistry`, bootstrapping catalog and pricing when empty (never demo users, staff, customers,
  * orders, or artwork).
  */
object ProdMain extends IOApp:

  def run(args: List[String]): IO[ExitCode] =
    ProdConfig.load.value.flatMap {
      case Left(error) => Log.error(s"Invalid configuration: $error").as(ExitCode.Error)
      case Right(cfg)  =>
        Log.info(s"Starting production server: $cfg") *>
          PostgresRuntime.prod(cfg).flatMap(AppServer.run(_, cfg.http)).useForever
    }
