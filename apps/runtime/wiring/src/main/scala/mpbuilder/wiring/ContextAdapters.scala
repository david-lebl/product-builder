package mpbuilder.wiring

import zio.*
import mpbuilder.artwork.{ArtworkService, ArtworkStoragePolicy}
import mpbuilder.catalog.CatalogService
import mpbuilder.customers.CustomerService
import mpbuilder.design.{DesignServices, PdfRenderer}
import mpbuilder.identity.IdentityService
import mpbuilder.identity.adapters.NotificationOtpDelivery
import mpbuilder.manufacturing.ManufacturingService
import mpbuilder.notifications.{NotificationRenderer, NotificationSender, NotificationService}
import mpbuilder.ordering.OrderingServices
import mpbuilder.pricing.{DynamicPricingContext, PricingService}
import mpbuilder.shared.*

/** Every bounded context's services built over ONE adapter family: the in-memory `02-o-memory` adapters (the
  * showcase, `MemoryMain`) or the PostgreSQL `02-o-db` adapters (`PostgresRuntime`).
  *
  * Each method builds a single context from its own adapters plus what [[AppAssembly]] hands it (the shared
  * `EventBus`, blob storage, cross-context suppliers). Seed data is the implementation's business, never the
  * assembly's. Cross-context wiring (event handlers, capacity bridge, BFF facades) lives in [[AppAssembly]] only.
  */
trait ContextAdapters:

  /** Business identifiers (order numbers, …) drawn by both facades. */
  def ids: UIO[IdSequence]

  def catalog: UIO[CatalogService]

  /** `capacity` is re-evaluated on every quote (live shop-floor load bridged from manufacturing). */
  def pricing(bus: EventBus, capacity: => UIO[DynamicPricingContext]): UIO[PricingService]

  def customers(bus: EventBus): UIO[CustomerService]

  /** `customers` backs IČO / DIČ / e-mail account lookups; `otpDelivery` sends sign-in codes. */
  def identity(customers: CustomerService, bus: EventBus, otpDelivery: NotificationOtpDelivery): UIO[IdentityService]

  def artwork(bus: EventBus, blobs: BlobStorage, policy: ArtworkStoragePolicy): UIO[ArtworkService]

  def ordering(bus: EventBus): UIO[OrderingServices]

  def manufacturing(bus: EventBus): UIO[ManufacturingService]

  def design(bus: EventBus, blobs: BlobStorage, renderer: PdfRenderer): UIO[DesignServices]

  /** The notification outbox; [[AppAssembly]] subscribes it to ordering & artwork events. */
  def notifications(renderer: NotificationRenderer, sender: NotificationSender): UIO[NotificationService]
end ContextAdapters
