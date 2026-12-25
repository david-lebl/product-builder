import { createMemoryCatalogService } from '@mpb/catalog-memory'
import { CompanyRegistry } from '@mpb/customers-core'
import { createMemoryManufacturingService } from '@mpb/manufacturing-memory'
import { DynamicPricingContext } from '@mpb/pricing-core'
import { createMemoryPricingService } from '@mpb/pricing-memory'
import { SampleAgreements, SampleCatalog, SamplePricelist, SampleRules, SampleSpeedPolicies } from '@mpb/seed'
import { createEventBus, inMemoryIdSequence } from '@mpb/shared'
import { createStorefrontFacade, type StorefrontFacadeDeps } from '../src/index.ts'

/** A service no test here may reach; the full graph is covered by the showcase's facade tests. */
const unused = <T extends object>(name: string): T =>
  new Proxy({} as T, {
    get: (_, method) => () => {
      throw new Error(`${name}.${String(method)} is not part of this test`)
    },
  })

/** The product builder half of the storefront over the seed data. */
export function productBuilder(overrides: Partial<StorefrontFacadeDeps> = {}) {
  const bus = createEventBus()
  const deps: StorefrontFacadeDeps = {
    catalog: createMemoryCatalogService(SampleCatalog.catalog, SampleRules.ruleset),
    pricing: createMemoryPricingService(bus, async () => DynamicPricingContext.idle, {
      pricelists: SamplePricelist.defaultPricelists(true),
      agreements: SampleAgreements.all,
    }),
    manufacturing: createMemoryManufacturingService(bus, { policies: SampleSpeedPolicies.all }),
    customers: unused('customers'),
    identity: unused('identity'),
    artwork: unused('artwork'),
    carts: unused('carts'),
    checkoutOptions: unused('checkoutOptions'),
    orders: unused('orders'),
    designs: unused('designs'),
    production: unused('production'),
    idSequence: inMemoryIdSequence(),
    companyRegistry: CompanyRegistry.inMemory([]),
    ...overrides,
  }
  return { deps, storefront: createStorefrontFacade(deps) }
}
