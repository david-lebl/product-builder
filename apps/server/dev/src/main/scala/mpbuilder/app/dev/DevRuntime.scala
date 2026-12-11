package mpbuilder.app
package dev

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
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

/** Local development runtimes (`MemoryMain` & `DevPostgresMain`). */
object DevRuntime:

  def companyRegistry(mode: CompanyRegistryMode): IO[CompanyRegistry] =
    mode match
      case CompanyRegistryMode.Ares   => CompanyRegistry.cached(AresCompanyRegistry())
      case CompanyRegistryMode.Sample => IO.pure(SampleCompanyRegistry.registry)

  def notificationSender(mail: MailConfig[DevMailMode]): NotificationSender =
    mail.notificationSender {
      case DevMailMode.Log        => None
      case DevMailMode.File(dir)  => Some(new FileDropMailClient(dir))
      case DevMailMode.Smtp(smtp) => Some(new SmtpClient(smtp))
    }

  /** Zero-DB in-memory sample showcase runtime behind HTTP. */
  def memory(cfg: MemoryConfig): IO[AppRuntime] =
    val policy = ArtworkStoragePolicy.default
    companyRegistry(cfg.companyRegistry)
      .flatMap { registry =>
        SampleShowcaseRuntime.make(
          blobStorage = BlobStorage.inMemory,
          storagePolicy = policy,
          companyRegistry = registry,
          notificationRenderer = new EmailNotificationRenderer(cfg.branding),
          notificationSender = notificationSender(cfg.mail),
          pdfRenderer = blobs => new ProductionPdfRenderer(blobs, cfg.pdf)
        )
      }
      .map { rt =>
        AppRuntime(
          storefront = rt.storefront,
          backoffice = rt.backoffice,
          notifications = rt.notifications,
          production = rt.production,
          blobs = rt.blobs,
          housekeeping = Housekeeping.standard(rt.identity, rt.artwork),
          storageLabel = "memory",
          readiness = () => Effects.unit
        )
      }

  /** Local PostgreSQL runtime, seeded with the full demo data set (or only catalog & pricing). */
  def postgres(cfg: DevPostgresConfig): Resource[IO, AppRuntime] =
    for
      registry <- Resource.eval(companyRegistry(cfg.companyRegistry))
      svc      <- PostgresRuntime.init(
        dbConfig = cfg.db,
        blobs = cfg.blobs,
        companyRegistry = registry,
        notificationRenderer = new EmailNotificationRenderer(cfg.branding),
        notificationSender = notificationSender(cfg.mail),
        pdfConfig = cfg.pdf
      )
      _ <- Resource.eval(
        if cfg.seedDemoData then
          DemoSeeder.seedIfEmpty(svc.db, svc.identity, svc.blobs).leftMap(e => BlobStreamError(e)).rethrowT
        else PostgresRuntime.seedCatalogAndPricingIfEmpty(svc.db).void
      )
    yield svc.toAppRuntime
