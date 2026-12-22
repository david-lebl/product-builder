import type { ArtworkService, ArtworkStoragePolicy } from '@mpb/artwork-core'
import type { CatalogService } from '@mpb/catalog-core'
import type { CustomerService } from '@mpb/customers-core'
import type { DesignServices, PdfRenderer } from '@mpb/design-core'
import type { IdentityService } from '@mpb/identity-core'
import type { OtpDeliveryPort } from '@mpb/identity-core/ports'
import type { ManufacturingService } from '@mpb/manufacturing-core'
import type { NotificationRenderer, NotificationSender, NotificationService } from '@mpb/notifications-core'
import type { OrderingServices } from '@mpb/ordering-core'
import type { PricingService } from '@mpb/pricing-core'
import type { ShopCapacityPort } from '@mpb/pricing-core/ports'
import type { BlobStorage, EventBus, IdSequence } from '@mpb/shared'

type MaybePromise<A> = A | Promise<A>

/** Every bounded context's services built over ONE adapter family: the in-memory `02-o-memory` adapters or the
 * PostgreSQL `02-o-db` adapters.
 *
 * Each method builds a single context from its own adapters plus what `assembleApp` hands it (the shared `EventBus`,
 * blob storage, cross-context suppliers) and is called once. Seed data is the implementation's business, never the
 * assembly's; cross-context wiring (event handlers, capacity bridge, BFF facades) lives in `assembleApp` only.
 */
export type ContextAdapters = {
  /** Business identifiers (order numbers, …) drawn by both facades. */
  ids(): MaybePromise<IdSequence>
  catalog(): MaybePromise<CatalogService>
  /** `capacity` is read on every quote (live shop-floor load bridged from manufacturing). */
  pricing(bus: EventBus, capacity: ShopCapacityPort): MaybePromise<PricingService>
  customers(bus: EventBus): MaybePromise<CustomerService>
  /** `customers` backs IČO / DIČ / e-mail account lookups; `otpDelivery` sends sign-in codes. */
  identity(customers: CustomerService, bus: EventBus, otpDelivery: OtpDeliveryPort): MaybePromise<IdentityService>
  artwork(bus: EventBus, blobs: BlobStorage, policy: ArtworkStoragePolicy): MaybePromise<ArtworkService>
  ordering(bus: EventBus): MaybePromise<OrderingServices>
  manufacturing(bus: EventBus): MaybePromise<ManufacturingService>
  design(bus: EventBus, blobs: BlobStorage, renderer: PdfRenderer): MaybePromise<DesignServices>
  /** The notification outbox; `assembleApp` subscribes it to ordering & artwork events. */
  notifications(renderer: NotificationRenderer, sender: NotificationSender): MaybePromise<NotificationService>
}
