package mpbuilder.app

import kyo.*
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.artwork.db.ArtworkDb
import mpbuilder.artwork.wiring.ArtworkWiring
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.catalog.db.CatalogDb
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.db.CustomersDb
import mpbuilder.customers.sample.SampleCompanyRegistry
import mpbuilder.customers.wiring.CustomerWiring
import mpbuilder.identity.IdentityService
import mpbuilder.identity.db.IdentityDb
import mpbuilder.identity.wiring.IdentityWiring
import mpbuilder.manufacturing.sample.ManufacturingSampleWiring
import mpbuilder.notifications.{NotificationChannel, NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.notifications.db.NotificationsDb
import mpbuilder.notifications.email.{EmailEnvelopeConfig, EmailNotificationSender}
import mpbuilder.notifications.events.{CustomerNotificationHandler, DispatchMode}
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.ordering.db.OrderingDb
import mpbuilder.ordering.wiring.OrderingWiring
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.*
import mpbuilder.platform.mail.{FileDropMailClient, FilteredMailClient, SmtpClient}
import mpbuilder.pricing.db.PricingDb
import mpbuilder.pricing.sample.*
import mpbuilder.sample.{DomainBridges, SampleShowcaseRuntime}
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade

/** What the HTTP server needs from either storage mode. */
final case class AppRuntime(
    storefront: StorefrontFacade,
    backoffice: BackofficeFacade,
    identity: IdentityService,
    /** Customer notification outbox; `Main` runs its background dispatcher. */
    notifications: NotificationService,
    blobs: BlobStorage,
    storageLabel: String,
    readiness: () => Unit < (Async & Abort[String]),
)

object AppRuntime:

  /** Every context's migration set (manufacturing stays in-memory until its own chapter). */
  val migrationSets: List[MigrationSet] = List(
    IdentityDb.migrations,
    CustomersDb.migrations,
    CatalogDb.migrations,
    PricingDb.migrations,
    OrderingDb.migrations,
    ArtworkDb.migrations,
    NotificationsDb.migrations,
  )

  /** The registry behind company autofill: ARES (answers cached for 6 hours) or the offline fixtures. */
  def companyRegistry(mode: CompanyRegistryMode)(using Frame): CompanyRegistry < Sync =
    mode match
      case CompanyRegistryMode.Ares   => CompanyRegistry.cached(AresCompanyRegistry())
      case CompanyRegistryMode.Sample => SampleCompanyRegistry.registry

  def notificationSender(
      mode: MailMode,
      envelope: EmailEnvelopeConfig,
      allowedSuffixes: List[String] = Nil,
  ): NotificationSender =
    mode match
      case MailMode.Log => NotificationSender.logging
      case MailMode.File(dir) =>
        val client = FilteredMailClient.wrap(new FileDropMailClient(dir), allowedSuffixes)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> new EmailNotificationSender(client, envelope)))
      case MailMode.Smtp(cfg) =>
        val client = FilteredMailClient.wrap(new SmtpClient(cfg), allowedSuffixes)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> new EmailNotificationSender(client, envelope)))

  // ── Mode A: in-memory sample runtime behind HTTP (zero-DB API dev) ─────────

  def memory(cfg: AppConfig)(using Frame): AppRuntime < Async =
    val policy = cfg.artworkPolicy
    companyRegistry(cfg.companyRegistry).map { registry =>
      SampleShowcaseRuntime.make(
        blobStorage = BlobStorage.inMemory(publicBaseUrl = Some(cfg.blobPublicBaseUrl), maxBytes = policy.maxFileBytes),
        storagePolicy = policy,
        companyRegistry = registry,
        notificationRenderer = new EmailNotificationRenderer(cfg.branding),
        notificationSender = notificationSender(cfg.mail, cfg.emailEnvelope, cfg.mailAllowSuffixes),
      )
    }.map { rt =>
      AppRuntime(rt.storefront, rt.backoffice, rt.identity, rt.notifications, rt.blobs, "memory", () => ())
    }

  // ── Mode B: PostgreSQL persistence ─────────────────────────────────────────

  /** Every PostgreSQL-backed service of the platform (shared by the server and the persistence E2E tests). */
  final case class PostgresServices(
      db: Database,
      eventBus: EventBus,
      blobs: BlobStorage,
      identity: IdentityService,
      notifications: NotificationService,
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade,
  )

  def postgresServices(
      db: Database,
      blobs: BlobStorage,
      storagePolicy: ArtworkStoragePolicy,
      companyRegistry: CompanyRegistry = SampleCompanyRegistry.registry,
      notificationRenderer: NotificationRenderer = new EmailNotificationRenderer(BrandingSettings()),
      notificationSender: NotificationSender = NotificationSender.logging,
  )(using Frame): PostgresServices < Sync =
    for
      bus           <- EventBus.init
      manufacturing <- ManufacturingSampleWiring.service(bus)
      ordering       = OrderingDb.services(db, bus)
      notifications  = NotificationsDb.service(db, notificationRenderer, notificationSender)
      // Handlers only enqueue; `Main` runs the dispatcher that sends (and retries) in the background.
      _             <- CustomerNotificationHandler
                         .register(bus, notifications, ordering.orders, ordering.checkoutOptions, DispatchMode.Background)
                         .orPanic
    yield
      val catalog   = CatalogDb.service(db)
      val customers = CustomersDb.service(db, bus)
      val artwork   = ArtworkDb.service(db, bus, blobs, storagePolicy)
      val identity  = IdentityWiring.postgres(db, customers, bus, notificationRenderer, notificationSender)
      val pricing   = PricingDb.service(db, bus, manufacturing.currentCapacity.map(DomainBridges.toDynamicPricingContext(_)))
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

  /** DB Seeder: fills an EMPTY database with the `backend/sample` showcase fixtures (idempotent). */
  def seedIfEmpty(db: Database, identity: IdentityService)(using Frame): Unit < Async =
    for
      catalog   <- CatalogDb.seedIfEmpty(db, SampleCatalog.catalog, SampleRules.ruleset)
      pricing   <- PricingDb.seedIfEmpty(
                     db,
                     pricelists = PricingSampleWiring.defaultPricelists(useSheetCzk = true).values.toList,
                     agreements = SampleAgreements.all,
                     promoCodes = SamplePromoCodes.all,
                     costSheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk),
                   )
      customers <- CustomerWiring.seedIfEmpty(db)
      ordering  <- OrderingWiring.seedIfEmpty(db)
      artwork   <- ArtworkWiring.seedIfEmpty(db)
      logins    <- IdentityWiring.seedDemoCredentials(identity)
      _         <- Log.info(
                     s"DB seeder: catalog=$catalog pricing=$pricing customers=$customers ordering=$ordering " +
                       s"artwork=$artwork newCredentials=$logins"
                   )
    yield ()

  def postgres(cfg: AppConfig, dbConfig: DbConfig)(using Frame): AppRuntime < (Async & Scope & Abort[DbError]) =
    for
      db  <- Database.init(dbConfig, migrationSets)
      policy = cfg.artworkPolicy
      registry <- companyRegistry(cfg.companyRegistry)
      svc <- postgresServices(
               db,
               new LocalFileBlobStorage(cfg.blobDir, Some(cfg.blobPublicBaseUrl), policy.maxFileBytes),
               policy,
               registry,
               new EmailNotificationRenderer(cfg.branding),
               notificationSender(cfg.mail, cfg.emailEnvelope, cfg.mailAllowSuffixes),
             )
      _   <- Effects.when(cfg.seed)(seedIfEmpty(db, svc.identity))
    yield AppRuntime(
      svc.storefront,
      svc.backoffice,
      svc.identity,
      svc.notifications,
      svc.blobs,
      "postgres",
      () =>
        Abort.run[Throwable](Abort.catching[Throwable](db.run(sql"SELECT 1".as[Int].run))).map {
          case Result.Success(_) => ()
          case other             => Abort.fail(s"database unavailable: $other")
        },
    )

  def fromConfig(cfg: AppConfig)(using Frame): AppRuntime < (Async & Scope & Abort[String]) =
    (cfg.storage, cfg.db) match
      case (StorageMode.Postgres, Some(db)) => postgres(cfg, db).mapAbort(_.message)
      case (StorageMode.Postgres, None)     => Abort.fail("PostgreSQL mode requires DATABASE_URL")
      case (StorageMode.Memory, _)          => memory(cfg)
