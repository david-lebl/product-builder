package mpbuilder.app

import zio.*
import mpbuilder.artwork.{ArtworkService, ArtworkStoragePolicy}
import mpbuilder.artwork.db.ArtworkDb
import mpbuilder.catalog.CatalogService
import mpbuilder.catalog.db.CatalogDb
import mpbuilder.customers.CustomerService
import mpbuilder.customers.db.CustomersDb
import mpbuilder.design.{DesignServices, PdfRenderer}
import mpbuilder.design.db.DesignDb
import mpbuilder.identity.IdentityService
import mpbuilder.identity.adapters.NotificationOtpDelivery
import mpbuilder.identity.wiring.IdentityWiring
import mpbuilder.manufacturing.ManufacturingService
import mpbuilder.manufacturing.memory.ManufacturingMemory
import mpbuilder.manufacturing.sample.SampleSpeedPolicies
import mpbuilder.notifications.{NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.notifications.db.NotificationsDb
import mpbuilder.ordering.OrderingServices
import mpbuilder.ordering.db.OrderingDb
import mpbuilder.platform.db.{Database, PostgresIdSequence}
import mpbuilder.pricing.{DynamicPricingContext, PricingService}
import mpbuilder.pricing.db.PricingDb
import mpbuilder.shared.*
import mpbuilder.wiring.ContextAdapters

/** The PostgreSQL (`02-o-db`) adapter family over one `Database`. Manufacturing stays in-memory (bootstrap speed
  * policies only) until it gets its own `02-o-db`.
  */
final class PostgresAdapters(db: Database) extends ContextAdapters:

  override def ids: UIO[IdSequence] = ZIO.succeed(new PostgresIdSequence(db))

  override def catalog: UIO[CatalogService] = CatalogDb.service(db)

  override def pricing(bus: EventBus, capacity: => UIO[DynamicPricingContext]): UIO[PricingService] =
    PricingDb.service(db, bus, capacity)

  override def customers(bus: EventBus): UIO[CustomerService] = ZIO.succeed(CustomersDb.service(db, bus))

  override def identity(
      customers: CustomerService,
      bus: EventBus,
      otpDelivery: NotificationOtpDelivery
  ): UIO[IdentityService] =
    ZIO.succeed(IdentityWiring.postgres(db, customers, bus, otpDelivery))

  // Bytes travel through the API (no store-issued presigned uploads yet).
  override def artwork(bus: EventBus, blobs: BlobStorage, policy: ArtworkStoragePolicy): UIO[ArtworkService] =
    ZIO.succeed(ArtworkDb.service(db, bus, blobs, policy, directUploads = None))

  override def ordering(bus: EventBus): UIO[OrderingServices] = ZIO.succeed(OrderingDb.services(db, bus))

  override def manufacturing(bus: EventBus): UIO[ManufacturingService] =
    ManufacturingMemory.service(bus, policies = SampleSpeedPolicies.all)

  override def design(bus: EventBus, blobs: BlobStorage, renderer: PdfRenderer): UIO[DesignServices] =
    ZIO.succeed(DesignDb.services(db, blobs, Some(bus), renderer))

  override def notifications(renderer: NotificationRenderer, sender: NotificationSender): UIO[NotificationService] =
    ZIO.succeed(NotificationsDb.service(db, renderer, sender))
end PostgresAdapters
