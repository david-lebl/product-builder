import { CompanyRegistry, CustomerView, RegisteredCompany } from '@mpb/customers-core'
import { CustomerId } from '@mpb/shared'
import prospectsJson from './data/company-registry-prospects.json' with { type: 'json' }
import customersJson from './data/customers.json' with { type: 'json' }

const all = customersJson.map(c => CustomerView.parse(c))

export const SampleCustomers = {
  printShopProId: CustomerId.unsafe('cust-print-shop-pro'),
  graphicDesignCoId: CustomerId.unsafe('cust-graphic-design-co'),
  megaCorpId: CustomerId.unsafe('cust-mega-corp'),
  localPrintId: CustomerId.unsafe('cust-local-print'),
  suspendedCoId: CustomerId.unsafe('cust-suspended-co'),
  pendingCoId: CustomerId.unsafe('cust-pending-co'),
  all,
}

/** Companies that are in the registry but not (yet) customers of the shop. */
const prospects = prospectsJson.map(c => RegisteredCompany.parse(c))
const companies: RegisteredCompany[] = [
  ...all.flatMap(({ company, billingAddress }) =>
    company
      ? [
          {
            registrationNumber: company.registrationNumber,
            legalName: company.legalName,
            vatId: company.vatId,
            address: billingAddress,
            active: true,
          },
        ]
      : [],
  ),
  ...prospects,
]

/** Offline stand-in for ARES: the demo company accounts plus a few registry-only companies, so autofill can be tried
 * without network access and tests never call the real registry. Every IČO here has a valid check digit but is not
 * registered in the real ARES.
 */
export const SampleCompanyRegistry = { prospects, companies, registry: CompanyRegistry.inMemory(companies) }
