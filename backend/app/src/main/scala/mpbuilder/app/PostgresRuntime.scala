package mpbuilder.app

import kyo.*
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.artwork.db.ArtworkDb
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.catalog.db.CatalogDb
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.db.CustomersDb
import mpbuilder.identity.IdentityService
import mpbuilder.identity.db.IdentityDb
import mpbuilder.identity.wiring.IdentityWiring
import mpbuilder.manufacturing.inmemory.InMemoryManufacturing
import mpbuilder.notifications.{NotificationChannel, NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.notifications.db.NotificationsDb
import mpbuilder.notifications.email.{EmailEnvelopeConfig, EmailNotificationSender}
import mpbuilder.notifications.events.{CustomerNotificationHandler, DispatchMode}
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.ordering.db.OrderingDb
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.*
import mpbuilder.platform.mail.{FilteredMailClient, SmtpClient}
import mpbuilder.pricing.adapters.ManufacturingCapacityBridge
import mpbuilder.pricing.db.PricingDb
import mpbuilder.pricing.sample.{SampleAgreements, SampleCostSheets, SamplePricelist, SamplePromoCodes}
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade

import java.nio.file.Path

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
    NotificationsDb.migrations,
  )

  /** Every PostgreSQL-backed service of the platform. */
  final case class PostgresServices(
      db: Database,
      eventBus: EventBus,
      blobs: BlobStorage,
      identity: IdentityService,
      notifications: NotificationService,
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade,
  ):
    def toAppRuntime: AppRuntime =
      AppRuntime(
        storefront = storefront,
        backoffice = backoffice,
        identity = identity,
        notifications = notifications,
        blobs = blobs,
        storageLabel = "postgres",
        readiness = () =>
          Abort.run[Throwable](Abort.catching[Throwable](db.run(sql"SELECT 1".as[Int].run))).map {
            case Result.Success(_) => ()
            case other             => Abort.fail(s"database unavailable: $other")
          },
      )

  def prodNotificationSender(
      mode: ProdMailMode,
      envelope: EmailEnvelopeConfig,
      allowedSuffixes: List[String] = Nil,
  ): NotificationSender =
    mode match
      case ProdMailMode.Log => NotificationSender.logging
      case ProdMailMode.Smtp(cfg) =>
        val client = FilteredMailClient.wrap(new SmtpClient(cfg), allowedSuffixes)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> new EmailNotificationSender(client, envelope)))

  def services(
      db: Database,
      blobs: BlobStorage,
      storagePolicy: ArtworkStoragePolicy,
      companyRegistry: CompanyRegistry,
      notificationRenderer: NotificationRenderer = new EmailNotificationRenderer(BrandingSettings()),
      notificationSender: NotificationSender = NotificationSender.logging,
  )(using Frame): PostgresServices < Sync =
    for
      bus           <- EventBus.init
      manufacturing <- InMemoryManufacturing.service(bus)
      ordering       = OrderingDb.services(db, bus)
      notifications  = NotificationsDb.service(db, notificationRenderer, notificationSender)
      // Handlers only enqueue; `AppServer.run` runs the dispatcher that sends (and retries) in the background.
      _             <- CustomerNotificationHandler
                         .register(bus, notifications, ordering.orders, ordering.checkoutOptions, DispatchMode.Background)
                         .orPanic
    yield
      val catalog   = CatalogDb.service(db)
      val customers = CustomersDb.service(db, bus)
      val artwork   = ArtworkDb.service(db, bus, blobs, storagePolicy)
      val identity  = IdentityWiring.postgres(db, customers, bus, notificationRenderer, notificationSender)
      val pricing   = PricingDb.service(db, bus, manufacturing.currentCapacity.map(ManufacturingCapacityBridge.toDynamicPricingContext(_)))
      val ids       = new PostgresIdSequence(db)
      PostgresServices(
        db,
        bus,
        blobs,
        identity,
        notifications,
        StorefrontFacade.make(
          catalog, pricing, customers, identity, artwork, ordering.carts, ordering.checkoutOptions, ordering.orders,
          manufacturing, ids, companyRegistry,
        ),
        BackofficeFacade.make(
          catalog, pricing, customers, identity, ordering.orders, ordering.checkoutOptions, artwork, companyRegistry,
        ),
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
                   costSheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk),
                 )
      _       <- Log.info(s"Catalog/pricing bootstrap seeder: catalog=$catalog pricing=$pricing")
    yield (catalog, pricing)

  /** Opens the Postgres pool, runs migrations, wires all production services, and bootstraps catalog/pricing if empty. */
  def init(
      dbConfig: DbConfig,
      blobDir: Path,
      blobPublicBaseUrl: String,
      artworkPolicy: ArtworkStoragePolicy,
      companyRegistry: CompanyRegistry,
      notificationRenderer: NotificationRenderer,
      notificationSender: NotificationSender,
      seedCatalogAndPricing: Boolean = true,
  )(using Frame): PostgresServices < (Async & Scope & Abort[DbError]) =
    for
      db  <- Database.init(dbConfig, migrationSets)
      svc <- services(
               db,
               new LocalFileBlobStorage(blobDir, Some(blobPublicBaseUrl), artworkPolicy.maxFileBytes),
               artworkPolicy,
               companyRegistry,
               notificationRenderer,
               notificationSender,
             )
      _   <- Effects.when(seedCatalogAndPricing)(seedCatalogAndPricingIfEmpty(db).unit)
    yield svc

  /** Full production runtime from [[ProdConfig]]: Postgres + local blobs + cached ARES + catalog/pricing bootstrap. */
  def prod(cfg: ProdConfig)(using Frame): AppRuntime < (Async & Scope & Abort[String]) =
    for
      registry <- CompanyRegistry.cached(AresCompanyRegistry())
      svc      <- init(
                    dbConfig = cfg.db,
                    blobDir = cfg.blobDir,
                    blobPublicBaseUrl = cfg.blobPublicBaseUrl,
                    artworkPolicy = cfg.artworkPolicy,
                    companyRegistry = registry,
                    notificationRenderer = new EmailNotificationRenderer(cfg.branding),
                    notificationSender = prodNotificationSender(cfg.mail, cfg.emailEnvelope, cfg.mailAllowSuffixes),
                    seedCatalogAndPricing = true,
                  ).mapAbort(_.message)
    yield svc.toAppRuntime
