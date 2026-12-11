package mpbuilder.app

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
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

  override def ids: IO[IdSequence] = IO.pure(new PostgresIdSequence(db))

  override def catalog: IO[CatalogService] = CatalogDb.service(db)

  override def pricing(bus: EventBus, capacity: => IO[DynamicPricingContext]): IO[PricingService] =
    PricingDb.service(db, bus, capacity)

  override def customers(bus: EventBus): IO[CustomerService] = IO.pure(CustomersDb.service(db, bus))

  override def identity(
      customers: CustomerService,
      bus: EventBus,
      otpDelivery: NotificationOtpDelivery
  ): IO[IdentityService] =
    IO.pure(IdentityWiring.postgres(db, customers, bus, otpDelivery))

  // Bytes travel through the API (no store-issued presigned uploads yet).
  override def artwork(bus: EventBus, blobs: BlobStorage, policy: ArtworkStoragePolicy): IO[ArtworkService] =
    IO.pure(ArtworkDb.service(db, bus, blobs, policy, directUploads = None))

  override def ordering(bus: EventBus): IO[OrderingServices] = IO.pure(OrderingDb.services(db, bus))

  override def manufacturing(bus: EventBus): IO[ManufacturingService] =
    ManufacturingMemory.service(bus, policies = SampleSpeedPolicies.all)

  override def design(bus: EventBus, blobs: BlobStorage, renderer: PdfRenderer): IO[DesignServices] =
    IO.pure(DesignDb.services(db, blobs, Some(bus), renderer))

  override def notifications(renderer: NotificationRenderer, sender: NotificationSender): IO[NotificationService] =
    IO.pure(NotificationsDb.service(db, renderer, sender))
end PostgresAdapters
