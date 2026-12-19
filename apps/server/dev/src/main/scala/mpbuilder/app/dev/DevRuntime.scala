package mpbuilder.app
package dev

import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.demo.SampleCompanyRegistry
import mpbuilder.design.pdf.ProductionPdfRenderer
import mpbuilder.notifications.NotificationSender
import mpbuilder.notifications.templates.EmailNotificationRenderer
import mpbuilder.platform.db.DbError
import mpbuilder.platform.mail.{FileDropMailClient, SmtpClient}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import ox.Ox

/** Local development runtimes (`MemoryMain` & `DevPostgresMain`). */
object DevRuntime:

  def companyRegistry(mode: CompanyRegistryMode): CompanyRegistry =
    mode match
      case CompanyRegistryMode.Ares   => CompanyRegistry.cached(AresCompanyRegistry())
      case CompanyRegistryMode.Sample => SampleCompanyRegistry.registry

  def notificationSender(mail: MailConfig[DevMailMode]): NotificationSender =
    mail.notificationSender {
      case DevMailMode.Log        => None
      case DevMailMode.File(dir)  => Some(new FileDropMailClient(dir))
      case DevMailMode.Smtp(smtp) => Some(new SmtpClient(smtp))
    }

  /** Zero-DB in-memory sample showcase runtime behind HTTP. */
  def memory(cfg: MemoryConfig): AppRuntime =
    val policy   = ArtworkStoragePolicy.default
    val registry = companyRegistry(cfg.companyRegistry)
    val rt       = SampleShowcaseRuntime.make(
      blobStorage = BlobStorage.inMemory(),
      storagePolicy = policy,
      companyRegistry = registry,
      notificationRenderer = new EmailNotificationRenderer(cfg.branding),
      notificationSender = notificationSender(cfg.mail),
      pdfRenderer = blobs => new ProductionPdfRenderer(blobs, cfg.pdf)
    )
    AppRuntime(
      storefront = rt.storefront,
      backoffice = rt.backoffice,
      notifications = rt.notifications,
      production = rt.production,
      blobs = rt.blobs,
      housekeeping = Housekeeping.standard(rt.identity, rt.artwork),
      storageLabel = "memory",
      readiness = () => Right(())
    )

  /** Local PostgreSQL runtime, seeded with the full demo data set (or only catalog & pricing). */
  def postgres(cfg: DevPostgresConfig)(using Ox): Either[DbError | BlobError, AppRuntime] =
    either {
      val registry = companyRegistry(cfg.companyRegistry)
      val svc      = PostgresRuntime
        .init(
          dbConfig = cfg.db,
          blobs = cfg.blobs,
          companyRegistry = registry,
          notificationRenderer = new EmailNotificationRenderer(cfg.branding),
          notificationSender = notificationSender(cfg.mail),
          pdfConfig = cfg.pdf
        )
        .ok
      if cfg.seedDemoData then DemoSeeder.seedIfEmpty(svc.db, svc.identity, svc.blobs).ok
      else { val _ = PostgresRuntime.seedCatalogAndPricingIfEmpty(svc.db) }
      svc.toAppRuntime
    }
