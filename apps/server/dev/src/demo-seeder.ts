import { seedArtworkIfEmpty } from '@mpb/artwork-db'
import { createPostgresCustomerRepository } from '@mpb/customers-db'
import {
  SampleArtworks,
  SampleCustomers,
  SampleDeliveryCatalog,
  SampleIdentity,
  SampleSeedOrders,
} from '@mpb/demo-data'
import type { IdentityService } from '@mpb/identity-core'
import { seedOrderingIfEmpty } from '@mpb/ordering-db'
import type { Database } from '@mpb/platform-db'
import { seedCatalogAndPricingIfEmpty } from '@mpb/server-prod'
import { type BlobStorage, Result } from '@mpb/shared'

async function seedCustomersIfEmpty(db: Database): Promise<boolean> {
  const repository = createPostgresCustomerRepository(db)
  if ((await repository.search({})).length > 0) return false
  for (const customer of SampleCustomers.all) await repository.save(customer)
  return true
}

/** Local development seeder: fills an EMPTY database with catalog & pricing plus the demo customers, orders, delivery
 * settings, artworks and staff / customer logins. The artworks' files are written to `blobs` every time, so a wiped
 * blob directory heals on the next start.
 */
export async function seedDemoDataIfEmpty({
  db,
  identity,
  blobs,
}: {
  readonly db: Database
  readonly identity: IdentityService
  readonly blobs: BlobStorage
}): Promise<void> {
  await seedCatalogAndPricingIfEmpty(db)
  const customers = await seedCustomersIfEmpty(db)
  const ordering = await seedOrderingIfEmpty(db, {
    pickups: SampleDeliveryCatalog.pickupLocations,
    couriers: Object.values(SampleDeliveryCatalog.courierOptionsByCurrency).flat(),
    bankAccounts: SampleDeliveryCatalog.bankAccounts,
    orders: SampleSeedOrders.initialOrders,
  })
  const artwork = await seedArtworkIfEmpty(db, SampleArtworks.submissions)
  Result.orThrow(await SampleArtworks.seedFiles(blobs))
  const newCredentials = await SampleIdentity.registerDemoCredentials(identity)
  console.info(
    `Demo data seeder: customers=${customers} ordering=${ordering} artwork=${artwork} newCredentials=${newCredentials}`,
  )
}
