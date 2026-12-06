package mpbuilder.app

import kyo.*
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.notifications.templates.EmailNotificationRenderer
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.Database

/** Production composition root: PostgreSQL + LocalFileBlobStorage + ARES + catalog/pricing bootstrap. */
object ProdMain extends KyoApp:

  run {
    for
      cfg      <- ProdConfig.load
      _        <- Log.info(s"Starting production server: $cfg")
      db       <- Database.init(cfg.db, PostgresRuntime.migrationSets).mapAbort(_.message)
      registry <- CompanyRegistry.cached(AresCompanyRegistry())
      policy    = ArtworkStoragePolicy.default
      blobs     = new LocalFileBlobStorage(cfg.blobs.dir, Some(cfg.blobs.publicBaseUrl), policy.maxFileBytes)
      svc      <- PostgresRuntime.services(
                    db = db,
                    blobs = blobs,
                    storagePolicy = policy,
                    companyRegistry = registry,
                    notificationRenderer = new EmailNotificationRenderer(cfg.branding),
                    notificationSender = cfg.mail.notificationSender,
                  )
      _        <- PostgresRuntime.seedCatalogAndPricingIfEmpty(db)
      _        <- AppServer.run(PostgresRuntime.toAppRuntime(svc), cfg.http, policy)
    yield ()
  }
