package mpbuilder.sample

import mpbuilder.artwork.{ArtworkService, ArtworkStoragePolicy}
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.catalog.CatalogService
import mpbuilder.customers.{CompanyRegistry, CustomerService}
import mpbuilder.customers.demo.SampleCompanyRegistry
import mpbuilder.design.{DesignProductionService, DesignService, PdfRenderer, StubPdfRenderer}
import mpbuilder.identity.IdentityService
import mpbuilder.identity.memory.{IdentityMemory, InMemoryOtpInbox}
import mpbuilder.manufacturing.ManufacturingService
import mpbuilder.notifications.{NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.notifications.events.DispatchMode
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.ordering.{CartService, CheckoutOptionsService, OrderService}
import mpbuilder.pricing.{BusyPeriodMultiplier, PricingService}
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.wiring.AppAssembly
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** Every service of one fully wired, in-memory showcase runtime (all bounded contexts + both BFF facades). */
final case class ShowcaseRuntime(
    eventBus: EventBus,
    catalog: CatalogService,
    pricing: PricingService,
    customers: CustomerService,
    identity: IdentityService,
    otpInbox: InMemoryOtpInbox,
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

/** Backend-less in-memory runtime: [[AppAssembly]] over the [[MemoryAdapters]] (`02-o-memory` + `seed` + `demo-data`).
  *
  * Powers the static browser demo, `MemoryMain`, the full-graph facade specs and the UI specs, without a database or an
  * HTTP backend.
  */
object SampleShowcaseRuntime:

  /** Builds a fresh, isolated in-memory runtime. Customer notifications are sent inline, right after they are
    * enqueued (no background dispatcher).
    */
  def make(
      useSheetCzk: Boolean = true,
      busyPeriods: List[BusyPeriodMultiplier] = Nil,
      seedSampleOrders: Boolean = true,
      blobStorage: => IO[BlobStorage] = BlobStorage.inMemory,
      storagePolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
      /** Company registry behind the IČO autofill: offline fixtures by default; the browser demo passes ARES. */
      companyRegistry: CompanyRegistry = SampleCompanyRegistry.registry,
      /** Renders typed notification content into channel payloads (EN/CS e-mails by default). */
      notificationRenderer: NotificationRenderer = new EmailNotificationRenderer(BrandingSettings()),
      /** Where customer notifications go: logged by default (console in the browser demo). Sent inline, right away. */
      notificationSender: NotificationSender = NotificationSender.logging,
      /** Manufacturing PDF renderer factory (defaults to cross-platform StubPdfRenderer for static browser demos). */
      pdfRenderer: BlobStorage => PdfRenderer = _ => StubPdfRenderer
  ): IO[ShowcaseRuntime] =
    for
      blobs <- blobStorage
      inbox <- IdentityMemory.otpInbox
      app   <- AppAssembly.assemble(
        adapters = new MemoryAdapters(inbox, useSheetCzk, seedSampleOrders),
        blobs = blobs,
        storagePolicy = storagePolicy,
        pdfRenderer = pdfRenderer(blobs),
        companyRegistry = companyRegistry,
        notificationRenderer = notificationRenderer,
        notificationSender = notificationSender,
        notificationDispatch = DispatchMode.Inline,
        busyPeriods = busyPeriods
      )
    yield ShowcaseRuntime(
      eventBus = app.eventBus,
      catalog = app.catalog,
      pricing = app.pricing,
      customers = app.customers,
      identity = app.identity,
      otpInbox = inbox,
      artwork = app.artwork,
      carts = app.carts,
      checkoutOptions = app.checkoutOptions,
      orders = app.orders,
      manufacturing = app.manufacturing,
      designs = app.designs,
      production = app.production,
      notifications = app.notifications,
      blobs = app.blobs,
      idSequence = app.idSequence,
      storefront = app.storefront,
      backoffice = app.backoffice
    )
