import type { ArtworkService, ArtworkStoragePolicy } from '@mpb/artwork-core'
import type { BackofficeFacade } from '@mpb/backoffice-api'
import { createBackofficeFacade } from '@mpb/backoffice-core'
import type { CatalogService } from '@mpb/catalog-core'
import type { CompanyRegistry, CustomerService } from '@mpb/customers-core'
import type { DesignProductionService, DesignService, PdfRenderer } from '@mpb/design-core'
import type { IdentityService } from '@mpb/identity-core'
import type { ManufacturingService } from '@mpb/manufacturing-core'
import type { NotificationRenderer, NotificationSender, NotificationService } from '@mpb/notifications-core'
import { CustomerNotificationHandler, type DispatchMode } from '@mpb/notifications-events'
import type { CartService, CheckoutOptionsService, OrderService } from '@mpb/ordering-core'
import type { BusyPeriodMultiplier, PricingService } from '@mpb/pricing-core'
import { type BlobStorage, createEventBus, type EventBus, type IdSequence, Result } from '@mpb/shared'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { createStorefrontFacade } from '@mpb/storefront-core'
import type { ContextAdapters } from './context-adapters.ts'
import { ManufacturingCapacityBridge } from './manufacturing-capacity-bridge.ts'
import { createNotificationOtpDelivery } from './notification-otp-delivery.ts'

/** Every service of one assembled application: all bounded contexts plus both BFF facades over ONE `EventBus`. */
export type AppServices = {
  readonly eventBus: EventBus
  readonly catalog: CatalogService
  readonly pricing: PricingService
  readonly customers: CustomerService
  readonly identity: IdentityService
  readonly artwork: ArtworkService
  readonly carts: CartService
  readonly checkoutOptions: CheckoutOptionsService
  readonly orders: OrderService
  readonly manufacturing: ManufacturingService
  readonly designs: DesignService
  readonly production: DesignProductionService
  readonly notifications: NotificationService
  readonly blobs: BlobStorage
  readonly idSequence: IdSequence
  readonly storefront: StorefrontFacade
  readonly backoffice: BackofficeFacade
}

export type AppOptions = {
  blobs: BlobStorage
  storagePolicy: ArtworkStoragePolicy
  pdfRenderer: PdfRenderer
  companyRegistry: CompanyRegistry
  notificationRenderer: NotificationRenderer
  notificationSender: NotificationSender
  /** `Inline` sends each notification right after it is enqueued (in-memory runtimes); `Background` only enqueues and
   * leaves sending (and retries) to the server's dispatcher.
   */
  notificationDispatch: DispatchMode
  /** Seasonal surcharges applied on top of the live shop-floor load. */
  busyPeriods?: readonly BusyPeriodMultiplier[] | undefined
}

/** The ONE service graph of the platform, shared by every runtime (in-memory showcase, dev and production servers).
 *
 * Builds every context over `adapters`, then wires the cross-context concerns exactly once: the `EventBus`, OTP
 * delivery, customer notifications subscribed to ordering & artwork events, live shop-floor capacity bridged into
 * pricing, and the storefront & backoffice facades.
 */
export async function assembleApp(adapters: ContextAdapters, options: AppOptions): Promise<AppServices> {
  const { blobs, storagePolicy, pdfRenderer, companyRegistry, notificationRenderer, notificationSender } = options
  const eventBus = createEventBus()
  const idSequence = await adapters.ids()
  const manufacturing = await adapters.manufacturing(eventBus)
  const catalog = await adapters.catalog()
  const pricing = await adapters.pricing(eventBus, async () =>
    ManufacturingCapacityBridge.toDynamicPricingContext(await manufacturing.currentCapacity(), options.busyPeriods),
  )
  const customers = await adapters.customers(eventBus)
  const otpDelivery = createNotificationOtpDelivery(notificationRenderer, notificationSender)
  const identity = await adapters.identity(customers, eventBus, otpDelivery)
  const artwork = await adapters.artwork(eventBus, blobs, storagePolicy)
  const { designs, production } = await adapters.design(eventBus, blobs, pdfRenderer)
  const { carts, checkoutOptions, orders } = await adapters.ordering(eventBus)
  const notifications = await adapters.notifications(notificationRenderer, notificationSender)
  // A second handler on the same bus would be a wiring bug: fail loudly.
  Result.orThrow(
    CustomerNotificationHandler.register(
      eventBus,
      notifications,
      orders,
      checkoutOptions,
      options.notificationDispatch,
    ),
  )

  const services = {
    eventBus,
    catalog,
    pricing,
    customers,
    identity,
    artwork,
    carts,
    checkoutOptions,
    orders,
    manufacturing,
    designs,
    production,
    notifications,
    blobs,
    idSequence,
  }
  const facadeDeps = { ...services, companyRegistry }
  return {
    ...services,
    storefront: createStorefrontFacade(facadeDeps),
    backoffice: createBackofficeFacade(facadeDeps),
  }
}
