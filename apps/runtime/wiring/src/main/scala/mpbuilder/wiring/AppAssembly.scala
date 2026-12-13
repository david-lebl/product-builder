package mpbuilder.wiring

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.artwork.{ArtworkService, ArtworkStoragePolicy}
import mpbuilder.backoffice.{BackofficeFacade, BackofficeFacadeLive}
import mpbuilder.catalog.CatalogService
import mpbuilder.customers.{CompanyRegistry, CustomerService}
import mpbuilder.design.{DesignProductionService, DesignService, PdfRenderer}
import mpbuilder.identity.IdentityService
import mpbuilder.identity.adapters.NotificationOtpDelivery
import mpbuilder.manufacturing.ManufacturingService
import mpbuilder.notifications.{NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.notifications.events.{CustomerNotificationHandler, DispatchMode}
import mpbuilder.ordering.{CartService, CheckoutOptionsService, OrderService}
import mpbuilder.pricing.{BusyPeriodMultiplier, PricingService}
import mpbuilder.pricing.adapters.ManufacturingCapacityBridge
import mpbuilder.shared.*
import mpbuilder.storefront.{StorefrontFacade, StorefrontFacadeLive}

/** Every service of one assembled application: all bounded contexts plus both BFF facades over ONE `EventBus`. */
final case class AppServices(
    eventBus: EventBus,
    catalog: CatalogService,
    pricing: PricingService,
    customers: CustomerService,
    identity: IdentityService,
    artwork: ArtworkService,
    carts: CartService,
    checkoutOptions: CheckoutOptionsService,
    orders: OrderService,
    manufacturing: ManufacturingService,
    designs: DesignService,
    production: DesignProductionService,
    notifications: NotificationService,
    blobs: BlobStorage,
    idSequence: IdSequence,
    storefront: StorefrontFacade,
    backoffice: BackofficeFacade
)

/** The ONE service graph of the platform, shared by every runtime (in-memory showcase, `MemoryMain`, dev Postgres,
  * staging & production). The runtimes differ only in their [[ContextAdapters]] and in the parameters below.
  */
object AppAssembly:

  /** Builds every context over `adapters`, then wires the cross-context concerns exactly once: the `EventBus`, OTP
    * delivery, customer notifications subscribed to ordering & artwork events, live shop-floor capacity bridged
    * into pricing, and the storefront & backoffice facades.
    *
    * @param notificationDispatch `Inline` sends each notification right after it is enqueued (in-memory runtimes);
    *   `Background` only enqueues and leaves sending (and retries) to `AppServer.run`'s dispatcher.
    * @param busyPeriods seasonal surcharges applied on top of the live shop-floor load.
    */
  def assemble(
      adapters: ContextAdapters,
      blobs: BlobStorage,
      storagePolicy: ArtworkStoragePolicy,
      pdfRenderer: PdfRenderer,
      companyRegistry: CompanyRegistry,
      notificationRenderer: NotificationRenderer,
      notificationSender: NotificationSender,
      notificationDispatch: DispatchMode,
      busyPeriods: List[BusyPeriodMultiplier] = Nil
  ): IO[AppServices] =
    for
      bus           <- EventBus.init
      ids           <- adapters.ids
      manufacturing <- adapters.manufacturing(bus)
      catalog       <- adapters.catalog
      pricing       <- adapters.pricing(
        bus,
        manufacturing.currentCapacity.map(ManufacturingCapacityBridge.toDynamicPricingContext(_, busyPeriods))
      )
      customers <- adapters.customers(bus)
      // Sign-in codes bypass the persistent outbox: plaintext codes are never stored, expired ones never retried.
      identity <- adapters.identity(
        customers,
        bus,
        new NotificationOtpDelivery(notificationRenderer, notificationSender)
      )
      artwork       <- adapters.artwork(bus, blobs, storagePolicy)
      design        <- adapters.design(bus, blobs, pdfRenderer)
      ordering      <- adapters.ordering(bus)
      notifications <- adapters.notifications(notificationRenderer, notificationSender)
      // A second handler on the same bus would be a wiring bug: fail loudly.
      _ <- CustomerNotificationHandler
        .register(bus, notifications, ordering.orders, ordering.checkoutOptions, notificationDispatch)
        .orPanic
    yield AppServices(
      eventBus = bus,
      catalog = catalog,
      pricing = pricing,
      customers = customers,
      identity = identity,
      artwork = artwork,
      carts = ordering.carts,
      checkoutOptions = ordering.checkoutOptions,
      orders = ordering.orders,
      manufacturing = manufacturing,
      designs = design.designs,
      production = design.production,
      notifications = notifications,
      blobs = blobs,
      idSequence = ids,
      storefront = StorefrontFacadeLive.make(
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
      backoffice = BackofficeFacadeLive.make(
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
end AppAssembly
