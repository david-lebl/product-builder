import { createMemoryArtworkService } from '@mpb/artwork-memory'
import { createMemoryCatalogService } from '@mpb/catalog-memory'
import { createMemoryCustomerService } from '@mpb/customers-memory'
import {
  SampleArtworks,
  SampleCustomers,
  SampleDeliveryCatalog,
  SampleIdentity,
  SampleManufacturing,
  SampleSeedOrders,
} from '@mpb/demo-data'
import { createMemoryDesignServices } from '@mpb/design-memory'
import { createMemoryIdentityService, type MemoryOtpInbox } from '@mpb/identity-memory'
import { createMemoryManufacturingService } from '@mpb/manufacturing-memory'
import { createMemoryNotificationService } from '@mpb/notifications-memory'
import { createMemoryOrderingServices } from '@mpb/ordering-memory'
import { createMemoryPricingService } from '@mpb/pricing-memory'
import {
  SampleAgreements,
  SampleCatalog,
  SampleCostSheets,
  SamplePricelist,
  SamplePromoCodes,
  SampleRules,
  SampleSpeedPolicies,
} from '@mpb/seed'
import { inMemoryIdSequence, Result } from '@mpb/shared'
import { type ContextAdapters, createCustomerServiceLookup } from '@mpb/wiring'

export type MemoryAdaptersOptions = {
  /** Every sign-in code is also recorded here, so the demo UI and tests can read it back. */
  otpInbox: MemoryOtpInbox
  /** CZK pricelist billing whole press sheets (default) instead of areas. */
  useSheetCzk?: boolean | undefined
  /** Whether to start with the 4 demo orders and their artworks, files included (default). */
  seedSampleOrders?: boolean | undefined
}

/** The in-memory (`02-o-memory`) adapter family, seeded with the catalog & pricing bootstrap data and the demo
 * fixtures: customers, staff & customer logins, shop floor and delivery settings, sample orders.
 */
export const createMemoryAdapters = ({
  otpInbox,
  useSheetCzk = true,
  seedSampleOrders = true,
}: MemoryAdaptersOptions): ContextAdapters => ({
  ids: () => inMemoryIdSequence(),
  catalog: () => createMemoryCatalogService(SampleCatalog.catalog, SampleRules.ruleset),
  pricing: (bus, capacity) =>
    createMemoryPricingService(bus, capacity, {
      pricelists: SamplePricelist.defaultPricelists(useSheetCzk),
      agreements: SampleAgreements.all,
      promoCodes: SamplePromoCodes.all,
      costSheets: SampleCostSheets.all,
    }),
  customers: bus => createMemoryCustomerService(bus, SampleCustomers.all),
  identity: async (customers, eventBus, otpDelivery) => {
    const identity = createMemoryIdentityService({
      customerLookup: createCustomerServiceLookup(customers),
      otpDelivery: otpInbox.recording(otpDelivery),
      eventBus,
    })
    await SampleIdentity.registerDemoCredentials(identity)
    return identity
  },
  artwork: async (eventBus, blobs, policy) => {
    if (!seedSampleOrders) return createMemoryArtworkService({ eventBus, blobs, policy })
    Result.orThrow(await SampleArtworks.seedFiles(blobs))
    return createMemoryArtworkService({ eventBus, blobs, policy, initial: SampleArtworks.submissions })
  },
  ordering: bus =>
    createMemoryOrderingServices(bus, {
      orders: seedSampleOrders ? SampleSeedOrders.initialOrders : [],
      pickups: SampleDeliveryCatalog.pickupLocations,
      couriers: SampleDeliveryCatalog.courierOptionsByCurrency,
      bankAccounts: SampleDeliveryCatalog.bankAccounts,
    }),
  manufacturing: bus =>
    createMemoryManufacturingService(bus, {
      employees: SampleManufacturing.employees,
      machines: SampleManufacturing.machines,
      policies: SampleSpeedPolicies.all,
    }),
  design: (events, blobs, renderer) => createMemoryDesignServices({ blobs, events, renderer }),
  notifications: (renderer, sender) => createMemoryNotificationService(renderer, sender),
})
