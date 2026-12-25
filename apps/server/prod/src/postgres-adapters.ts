import { createPostgresArtworkService } from '@mpb/artwork-db'
import { createPostgresCatalogService } from '@mpb/catalog-db'
import { createPostgresCustomerService } from '@mpb/customers-db'
import { createPostgresDesignServices } from '@mpb/design-db'
import { createPostgresIdentityService } from '@mpb/identity-db'
import { createMemoryManufacturingService } from '@mpb/manufacturing-memory'
import { createPostgresNotificationService } from '@mpb/notifications-db'
import { createPostgresOrderingServices } from '@mpb/ordering-db'
import { type Database, postgresIdSequence } from '@mpb/platform-db'
import { createPostgresPricingService } from '@mpb/pricing-db'
import { SampleSpeedPolicies } from '@mpb/seed'
import { type ContextAdapters, createCustomerServiceLookup } from '@mpb/wiring'

/** The PostgreSQL (`02-o-db`) adapter family over one [[Database]]. Manufacturing stays in memory, with the speed
 * policies only, until it gets its own `02-o-db`.
 */
export const createPostgresAdapters = (db: Database): ContextAdapters => ({
  ids: () => postgresIdSequence(db),
  catalog: () => createPostgresCatalogService(db),
  pricing: (bus, capacity) => createPostgresPricingService(db, bus, capacity),
  customers: bus => createPostgresCustomerService(db, bus),
  identity: (customers, eventBus, otpDelivery) =>
    createPostgresIdentityService(db, {
      customerLookup: createCustomerServiceLookup(customers),
      otpDelivery,
      eventBus,
    }),
  // Bytes travel through the API: no store issues presigned uploads yet.
  artwork: (eventBus, blobs, policy) => createPostgresArtworkService({ db, eventBus, blobs, policy }),
  ordering: bus => createPostgresOrderingServices(db, bus),
  manufacturing: bus => createMemoryManufacturingService(bus, { policies: SampleSpeedPolicies.all }),
  design: (events, blobs, renderer) => createPostgresDesignServices({ db, blobs, events, renderer }),
  notifications: (renderer, sender) => createPostgresNotificationService(db, renderer, sender),
})
