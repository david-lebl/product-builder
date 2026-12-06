package mpbuilder.app
package dev

import kyo.*
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.sample.SampleCompanyRegistry
import mpbuilder.notifications.templates.EmailNotificationRenderer
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.{Database, DbError}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.{BlobStorage, Effects}

/** Local development runtimes: zero-DB in-memory showcase and local PostgreSQL with full demo seeding. */
object DevRuntime:

  def companyRegistry(mode: CompanyRegistryMode)(using Frame): CompanyRegistry < Sync =
    mode match
      case CompanyRegistryMode.Ares   => CompanyRegistry.cached(AresCompanyRegistry())
      case CompanyRegistryMode.Sample => SampleCompanyRegistry.registry

  def memory(cfg: MemoryConfig, policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default)(using Frame): AppRuntime < Async =
    companyRegistry(cfg.companyRegistry).map { registry =>
      SampleShowcaseRuntime.make(
        blobStorage = BlobStorage.inMemory(publicBaseUrl = Some(cfg.blobPublicBaseUrl), maxBytes = policy.maxFileBytes),
        storagePolicy = policy,
        companyRegistry = registry,
        notificationRenderer = new EmailNotificationRenderer(cfg.branding),
        notificationSender = cfg.mail.notificationSender,
      )
    }.map { rt =>
      AppRuntime(rt.storefront, rt.backoffice, rt.identity, rt.notifications, rt.blobs, "memory", () => ())
    }

  def postgres(cfg: DevPostgresConfig, policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default)(using
      Frame
  ): AppRuntime < (Async & Scope & Abort[DbError]) =
    for
      db       <- Database.init(cfg.db, PostgresRuntime.migrationSets)
      registry <- companyRegistry(cfg.companyRegistry)
      blobs     = new LocalFileBlobStorage(cfg.blobs.dir, Some(cfg.blobs.publicBaseUrl), policy.maxFileBytes)
      svc      <- PostgresRuntime.services(
                    db = db,
                    blobs = blobs,
                    storagePolicy = policy,
                    companyRegistry = registry,
                    notificationRenderer = new EmailNotificationRenderer(cfg.branding),
                    notificationSender = cfg.mail.notificationSender,
                  )
      _        <- Effects.when(cfg.seedDemoData)(DemoSeeder.seedIfEmpty(db, svc.identity))
    yield PostgresRuntime.toAppRuntime(svc)
