package mpbuilder.app

import kyo.*

/** Production entrypoint (`./mill backend.app.assembly` → `mpbuilder.app.ProdMain`).
  *
  * Always runs on PostgreSQL + `LocalFileBlobStorage` + cached `AresCompanyRegistry`, bootstrapping
  * catalog and pricing when empty (never demo users, staff, customers, orders, or artwork).
  */
object ProdMain extends KyoApp:

  run {
    for
      cfg <- ProdConfig.load
      _   <- Log.info(s"Starting production server: $cfg")
      rt  <- PostgresRuntime.prod(cfg)
      _   <- AppServer.run(rt, cfg.http, cfg.artworkPolicy, cfg.uploadRateLimit, cfg.sessionRateLimit)
    yield ()
  }
