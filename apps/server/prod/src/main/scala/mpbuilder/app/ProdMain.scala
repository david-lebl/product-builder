package mpbuilder.app

import zio.*

/** Production entrypoint (`./mill backend.app.assembly` → `mpbuilder.app.ProdMain`).
  *
  * Always runs on PostgreSQL + configured blob storage (`LocalFileBlobStorage` default, or `GcsBlobStorage`) +
  * cached `AresCompanyRegistry`, bootstrapping catalog and pricing when empty (never demo users, staff, customers,
  * orders, or artwork).
  */
object ProdMain extends ZIOAppDefault:

  override def run =
    for
      cfg <- ProdConfig.load
      _   <- ZIO.logInfo(s"Starting production server: $cfg")
      rt  <- PostgresRuntime.prod(cfg)
      _   <- AppServer.run(rt, cfg.http)
    yield ()
