package mpbuilder.app

import kyo.*
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.artwork.db.ArtworkDb
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.catalog.db.CatalogDb
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.db.CustomersDb
import mpbuilder.identity.IdentityService
import mpbuilder.identity.db.IdentityDb
import mpbuilder.identity.wiring.IdentityWiring
import mpbuilder.manufacturing.wiring.InMemoryManufacturing
import mpbuilder.notifications.{NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.notifications.db.NotificationsDb
import mpbuilder.notifications.events.{CustomerNotificationHandler, DispatchMode}
import mpbuilder.ordering.db.OrderingDb
import mpbuilder.platform.db.*
import mpbuilder.pricing.db.PricingDb
import mpbuilder.pricing.sample.*
import mpbuilder.pricing.wiring.PricingBridges
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade

/** Shared PostgreSQL service assembly and catalog/pricing bootstrap (zero demo users, orders, or artwork). */
object PostgresRuntime:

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

  /** Every PostgreSQL-backed service of the platform. */
  final case class PostgresServices(
      db: Database,
      eventBus: EventBus,
      blobs: BlobStorage,
      identity: IdentityService,
      notifications: NotificationService,
      storefront: StorefrontFacade,
      backoffice: BackofficeFacade,
  )

  def services(
      db: Database,
      blobs: BlobStorage,
      storagePolicy: ArtworkStoragePolicy,
      companyRegistry: CompanyRegistry,
      notificationRenderer: NotificationRenderer,
      notificationSender: NotificationSender,
  )(using Frame): PostgresServices < Sync =
    for
      bus           <- EventBus.init
      manufacturing <- InMemoryManufacturing.service(bus)
      ordering       = OrderingDb.services(db, bus)
      notifications  = NotificationsDb.service(db, notificationRenderer, notificationSender)
      // Handlers only enqueue; `AppServer` runs the dispatcher that sends (and retries) in the background.
      _             <- CustomerNotificationHandler
                         .register(bus, notifications, ordering.orders, ordering.checkoutOptions, DispatchMode.Background)
                         .orPanic
    yield
      val catalog   = CatalogDb.service(db)
      val customers = CustomersDb.service(db, bus)
      val artwork   = ArtworkDb.service(db, bus, blobs, storagePolicy)
      val identity  = IdentityWiring.postgres(db, customers, bus, notificationRenderer, notificationSender)
      val pricing   = PricingDb.service(db, bus, manufacturing.currentCapacity.map(PricingBridges.toDynamicPricingContext(_)))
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

  /** Idempotent production bootstrap: seeds ONLY catalog & pricing when their tables are empty. */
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
      _       <- Log.info(s"Catalog/pricing bootstrap: catalog=$catalog pricing=$pricing")
    yield (catalog, pricing)

  def readiness(db: Database)(using Frame): () => Unit < (Async & Abort[String]) =
    () =>
      Abort.run[Throwable](Abort.catching[Throwable](db.run(sql"SELECT 1".as[Int].run))).map {
        case Result.Success(_) => ()
        case other             => Abort.fail(s"database unavailable: $other")
      }

  def toAppRuntime(svc: PostgresServices)(using Frame): AppRuntime =
    AppRuntime(
      storefront = svc.storefront,
      backoffice = svc.backoffice,
      identity = svc.identity,
      notifications = svc.notifications,
      blobs = svc.blobs,
      storageLabel = "postgres",
      readiness = readiness(svc.db),
    )
