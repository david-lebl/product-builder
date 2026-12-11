package mpbuilder.app

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.artwork.db.ArtworkDb
import mpbuilder.catalog.db.CatalogDb
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.db.CustomersDb
import mpbuilder.design.db.DesignDb
import mpbuilder.design.pdf.ProductionPdfRenderer
import mpbuilder.identity.db.IdentityDb
import mpbuilder.notifications.{NotificationRenderer, NotificationSender}
import mpbuilder.notifications.db.NotificationsDb
import mpbuilder.notifications.events.DispatchMode
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.ordering.db.OrderingDb
import mpbuilder.platform.db.*
import mpbuilder.platform.mail.SmtpClient
import mpbuilder.platform.pdf.PdfRendererConfig
import mpbuilder.pricing.db.PricingDb
import mpbuilder.pricing.sample.{SampleAgreements, SampleCostSheets, SamplePricelist, SamplePromoCodes}
import mpbuilder.shared.*
import mpbuilder.wiring.{AppAssembly, AppServices}
import doobie.implicits.*

/** PostgreSQL runtime (`AppAssembly` over `PostgresAdapters`) and catalog/pricing bootstrap seeder (shared by prod and
  * dev-postgres).
  */
object PostgresRuntime:

  /** Every context's migration set (manufacturing stays in-memory until its own `02-o-db` chapter). */
  val migrationSets: List[MigrationSet] = List(
    IdentityDb.migrations,
    CustomersDb.migrations,
    CatalogDb.migrations,
    PricingDb.migrations,
    OrderingDb.migrations,
    ArtworkDb.migrations,
    DesignDb.migrations,
    NotificationsDb.migrations
  )

  /** The assembled platform over PostgreSQL, plus the database it runs on. */
  final case class PostgresServices(db: Database, app: AppServices):
    export app.{
      eventBus,
      catalog,
      pricing,
      customers,
      identity,
      artwork,
      carts,
      checkoutOptions,
      orders,
      manufacturing,
      designs,
      production,
      notifications,
      blobs,
      idSequence,
      storefront,
      backoffice
    }

    def toAppRuntime: AppRuntime =
      AppRuntime(
        storefront = storefront,
        backoffice = backoffice,
        notifications = notifications,
        production = production,
        blobs = blobs,
        housekeeping = Housekeeping.standard(identity, artwork),
        storageLabel = "postgres",
        readiness = () =>
          EitherT(
            db.run(sql"SELECT 1".query[Int].unique).attempt.map(_.left.map(e => s"database unavailable: $e").void)
          )
      )

  /** [[AppAssembly]] over the [[PostgresAdapters]]: customer notifications are only enqueued by the event handlers;
    * `AppServer.run` runs the dispatcher that sends (and retries) them in the background.
    */
  def services(
      db: Database,
      blobs: BlobStorage,
      storagePolicy: ArtworkStoragePolicy,
      companyRegistry: CompanyRegistry,
      notificationRenderer: NotificationRenderer = new EmailNotificationRenderer(BrandingSettings()),
      notificationSender: NotificationSender = NotificationSender.logging,
      pdfConfig: PdfRendererConfig = PdfRendererConfig()
  ): IO[PostgresServices] =
    AppAssembly
      .assemble(
        adapters = new PostgresAdapters(db),
        blobs = blobs,
        storagePolicy = storagePolicy,
        pdfRenderer = new ProductionPdfRenderer(blobs, pdfConfig),
        companyRegistry = companyRegistry,
        notificationRenderer = notificationRenderer,
        notificationSender = notificationSender,
        notificationDispatch = DispatchMode.Background
      )
      .map(PostgresServices(db, _))

  /** Production bootstrap seeder: populates ONLY product catalog and pricing when empty (idempotent).
    * Never seeds demo users, staff accounts, customers, orders, or artwork.
    */
  def seedCatalogAndPricingIfEmpty(db: Database): IO[(Boolean, Boolean)] =
    for
      catalog <- CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
      pricing <- PricingDb.seedIfEmpty(
        db,
        pricelists = SamplePricelist.defaultPricelists(useSheetCzk = true).values.toList,
        agreements = SampleAgreements.all,
        promoCodes = SamplePromoCodes.all,
        costSheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)
      )
      _ <- Log.info(s"Catalog/pricing bootstrap seeder: catalog=$catalog pricing=$pricing")
    yield (catalog, pricing)

  /** Opens the Postgres pool, runs migrations and wires all services (seeding is up to the caller); a failing
    * migration fails the resource with a [[DbInitException]].
    */
  def init(
      dbConfig: DbConfig,
      blobs: BlobConfig,
      companyRegistry: CompanyRegistry,
      notificationRenderer: NotificationRenderer,
      notificationSender: NotificationSender,
      artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      pdfConfig: PdfRendererConfig = PdfRendererConfig()
  ): Resource[IO, PostgresServices] =
    for
      db          <- Database.init(dbConfig, migrationSets)
      blobStorage <- blobs.makeStorage
      svc         <- Resource.eval(
        services(db, blobStorage, artworkPolicy, companyRegistry, notificationRenderer, notificationSender, pdfConfig)
      )
    yield svc

  /** Full production runtime from [[ProdConfig]]: Postgres + configured blobs + cached ARES + catalog/pricing bootstrap. */
  def prod(cfg: ProdConfig): Resource[IO, AppRuntime] =
    for
      registry <- Resource.eval(CompanyRegistry.cached(AresCompanyRegistry()))
      svc      <- init(
        dbConfig = cfg.db,
        blobs = cfg.blobs,
        companyRegistry = registry,
        notificationRenderer = new EmailNotificationRenderer(cfg.branding),
        notificationSender = cfg.mail.notificationSender {
          case ProdMailMode.Log        => None
          case ProdMailMode.Smtp(smtp) => Some(new SmtpClient(smtp))
        },
        pdfConfig = cfg.pdf
      )
      _ <- Resource.eval(seedCatalogAndPricingIfEmpty(svc.db))
    yield svc.toAppRuntime
