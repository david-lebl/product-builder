package mpbuilder.sample

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.artwork.{ArtworkService, ArtworkStoragePolicy}
import mpbuilder.artwork.demo.SampleArtworks
import mpbuilder.artwork.memory.ArtworkMemory
import mpbuilder.catalog.CatalogService
import mpbuilder.catalog.memory.CatalogMemory
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.CustomerService
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.customers.memory.CustomerMemory
import mpbuilder.design.{DesignServices, PdfRenderer}
import mpbuilder.design.memory.DesignMemory
import mpbuilder.identity.IdentityService
import mpbuilder.identity.adapters.{CustomerServiceLookupAdapter, NotificationOtpDelivery}
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.identity.memory.{IdentityMemory, InMemoryOtpInbox}
import mpbuilder.manufacturing.ManufacturingService
import mpbuilder.manufacturing.demo.SampleManufacturing
import mpbuilder.manufacturing.memory.ManufacturingMemory
import mpbuilder.manufacturing.sample.SampleSpeedPolicies
import mpbuilder.notifications.{NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.notifications.memory.NotificationsMemory
import mpbuilder.ordering.OrderingServices
import mpbuilder.ordering.demo.{SampleDeliveryCatalog, SampleSeedOrders}
import mpbuilder.ordering.memory.OrderingMemory
import mpbuilder.pricing.{DynamicPricingContext, PricingService}
import mpbuilder.pricing.memory.PricingMemory
import mpbuilder.pricing.sample.{SampleAgreements, SampleCostSheets, SamplePricelist, SamplePromoCodes}
import mpbuilder.shared.*
import mpbuilder.wiring.ContextAdapters

/** The in-memory (`02-o-memory`) adapter family, seeded with the catalog & pricing bootstrap data (`seed`) and the
  * demo fixtures (`demo-data`): demo customers, staff & customer logins, shop floor and delivery settings, plus — with
  * `seedSampleOrders` — the 4 demo orders and their artworks (whose files go into the runtime's blob storage).
  *
  * Every sign-in code is also recorded in `otpInbox`, so the demo UI and tests can read it back.
  */
final class MemoryAdapters(
    otpInbox: InMemoryOtpInbox,
    useSheetCzk: Boolean = true,
    seedSampleOrders: Boolean = true
) extends ContextAdapters:

  override def ids: IO[IdSequence] = IdSequence.inMemory()

  override def catalog: IO[CatalogService] =
    CatalogMemory.service(SampleCatalog.catalog, SampleRules.ruleset)

  override def pricing(bus: EventBus, capacity: => IO[DynamicPricingContext]): IO[PricingService] =
    PricingMemory.service(
      bus,
      capacity,
      pricelists = SamplePricelist.defaultPricelists(useSheetCzk).values.toList,
      agreements = SampleAgreements.all,
      promoCodes = SamplePromoCodes.all,
      costSheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)
    )

  override def customers(bus: EventBus): IO[CustomerService] =
    CustomerMemory.service(bus, SampleCustomers.all)

  override def identity(
      customers: CustomerService,
      bus: EventBus,
      otpDelivery: NotificationOtpDelivery
  ): IO[IdentityService] =
    IdentityMemory
      .service(new CustomerServiceLookupAdapter(customers), otpInbox.recording(otpDelivery), bus)
      .flatMap(identity => SampleIdentity.registerDemoCredentials(identity).flatMap(_ => IO.pure(identity)))

  override def artwork(bus: EventBus, blobs: BlobStorage, policy: ArtworkStoragePolicy): IO[ArtworkService] =
    if seedSampleOrders then
      // The demo artworks' files go into the configured store; a store failing at start-up is a defect.
      SampleArtworks
        .seedFiles(blobs)
        .orPanic
        .flatMap(_ => ArtworkMemory.service(bus, blobs, policy, SampleArtworks.submissions))
    else ArtworkMemory.service(bus, blobs, policy)

  override def ordering(bus: EventBus): IO[OrderingServices] =
    OrderingMemory.services(
      bus,
      orders = if seedSampleOrders then SampleSeedOrders.initialOrders else Nil,
      pickups = SampleDeliveryCatalog.pickupLocations,
      couriers = SampleDeliveryCatalog.courierOptionsByCurrency,
      bankAccounts = SampleDeliveryCatalog.bankAccounts
    )

  override def manufacturing(bus: EventBus): IO[ManufacturingService] =
    ManufacturingMemory.service(
      bus,
      SampleManufacturing.employees,
      SampleManufacturing.machines,
      SampleSpeedPolicies.all
    )

  override def design(bus: EventBus, blobs: BlobStorage, renderer: PdfRenderer): IO[DesignServices] =
    DesignMemory.services(blobs, Some(bus), renderer)

  override def notifications(renderer: NotificationRenderer, sender: NotificationSender): IO[NotificationService] =
    NotificationsMemory.service(renderer, sender)
end MemoryAdapters
