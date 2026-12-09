package mpbuilder.app

import kyo.*
import mpbuilder.artwork.{ArtworkService, ArtworkStoragePolicy}
import mpbuilder.artwork.db.ArtworkDb
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.catalog.db.CatalogDb
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.db.CustomersDb
import mpbuilder.design.{DesignProductionService, DesignService}
import mpbuilder.design.db.DesignDb
import mpbuilder.design.pdf.ProductionPdfRenderer
import mpbuilder.identity.IdentityService
import mpbuilder.identity.db.IdentityDb
import mpbuilder.identity.wiring.IdentityWiring
import mpbuilder.manufacturing.inmemory.InMemoryManufacturing
import mpbuilder.notifications.{NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.notifications.db.NotificationsDb
import mpbuilder.notifications.events.{CustomerNotificationHandler, DispatchMode}
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.ordering.db.OrderingDb
import mpbuilder.platform.db.*
import mpbuilder.platform.mail.SmtpClient
import mpbuilder.platform.pdf.PdfRendererConfig
import mpbuilder.pricing.adapters.ManufacturingCapacityBridge
import mpbuilder.pricing.db.PricingDb
import mpbuilder.pricing.sample.{SampleAgreements, SampleCostSheets, SamplePricelist, SamplePromoCodes}
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade

/** PostgreSQL service assembly and catalog/pricing bootstrap seeder (shared by prod and dev-postgres). */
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

  /** Every PostgreSQL-backed service of the platform. */
  final case class PostgresServices(
      db: Database,
      eventBus: EventBus,
      blobs: BlobStorage,
      identity: IdentityService,
      artwork: ArtworkService,
      designs: DesignService,
      production: DesignProductionService,
      notifications: NotificationService,
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade
  ):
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
          Abort.run[Throwable](Abort.catching[Throwable](db.run(sql"SELECT 1".as[Int].run))).map {
            case Result.Success(_) => ()
            case other             => Abort.fail(s"database unavailable: $other")
          }
      )

  def services(
      db: Database,
      blobs: BlobStorage,
      storagePolicy: ArtworkStoragePolicy,
      companyRegistry: CompanyRegistry,
      notificationRenderer: NotificationRenderer = new EmailNotificationRenderer(BrandingSettings()),
      notificationSender: NotificationSender = NotificationSender.logging,
      pdfConfig: PdfRendererConfig = PdfRendererConfig()
  )(using Frame): PostgresServices < Sync =
    for
      bus           <- EventBus.init
      manufacturing <- InMemoryManufacturing.service(bus)
      ordering      = OrderingDb.services(db, bus)
      notifications = NotificationsDb.service(db, notificationRenderer, notificationSender)
      // Handlers only enqueue; `AppServer.run` runs the dispatcher that sends (and retries) in the background.
      _ <- CustomerNotificationHandler
        .register(bus, notifications, ordering.orders, ordering.checkoutOptions, DispatchMode.Background)
        .orPanic
      catalog <- CatalogDb.service(db)
      pricing <- PricingDb.service(
        db,
        bus,
        manufacturing.currentCapacity.map(ManufacturingCapacityBridge.toDynamicPricingContext(_))
      )
    yield
      val customers = CustomersDb.service(db, bus)
      // Bytes travel through the API (no store-issued presigned uploads yet).
      val artwork  = ArtworkDb.service(db, bus, blobs, storagePolicy, directUploads = None)
      val design   = DesignDb.services(db, blobs, Some(bus), renderer = new ProductionPdfRenderer(blobs, pdfConfig))
      val identity = IdentityWiring.postgres(db, customers, bus, notificationRenderer, notificationSender)
      val ids      = new PostgresIdSequence(db)
      PostgresServices(
        db,
        bus,
        blobs,
        identity,
        artwork,
        design.designs,
        design.production,
        notifications,
        StorefrontFacade.make(
          catalog,
          pricing,
          customers,
          identity,
          artwork,
          ordering.carts,
          ordering.checkoutOptions,
          ordering.orders,
          manufacturing,
          design.designs,
          design.production,
          ids,
          companyRegistry
        ),
        BackofficeFacade.make(
          catalog,
          pricing,
          customers,
          identity,
          ordering.orders,
          ordering.checkoutOptions,
          artwork,
          design.designs,
          design.production,
          ids,
          companyRegistry
        )
      )

  /** Production bootstrap seeder: populates ONLY product catalog and pricing when empty (idempotent).
    * Never seeds demo users, staff accounts, customers, orders, or artwork.
    */
  def seedCatalogAndPricingIfEmpty(db: Database)(using Frame): (Boolean, Boolean) < Async =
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

  /** Opens the Postgres pool, runs migrations and wires all services (seeding is up to the caller). */
  def init(
      dbConfig: DbConfig,
      blobs: BlobConfig,
      companyRegistry: CompanyRegistry,
      notificationRenderer: NotificationRenderer,
      notificationSender: NotificationSender,
      artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      pdfConfig: PdfRendererConfig = PdfRendererConfig()
  )(using Frame): PostgresServices < (Async & Scope & Abort[DbError | BlobError]) =
    for
      db          <- Database.init(dbConfig, migrationSets)
      blobStorage <- blobs.makeStorage
      svc         <- services(
        db,
        blobStorage,
        artworkPolicy,
        companyRegistry,
        notificationRenderer,
        notificationSender,
        pdfConfig
      )
    yield svc

  /** Full production runtime from [[ProdConfig]]: Postgres + configured blobs + cached ARES + catalog/pricing bootstrap. */
  def prod(cfg: ProdConfig)(using Frame): AppRuntime < (Async & Scope & Abort[String]) =
    for
      registry <- CompanyRegistry.cached(AresCompanyRegistry())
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
      ).mapAbort {
        case e: DbError   => e.message
        case e: BlobError => e.message
      }
      _ <- seedCatalogAndPricingIfEmpty(svc.db)
    yield svc.toAppRuntime
