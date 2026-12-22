import type { CustomerService } from '@mpb/customers-core'
import { Principal } from '@mpb/identity-core'
import type { CustomerAccountLookupPort } from '@mpb/identity-core/ports'
import { NonEmptyString } from '@mpb/shared'

/** ACL adapter bridging identity's `CustomerAccountLookupPort` to the customers context. */
export const createCustomerServiceLookup = (customers: CustomerService): CustomerAccountLookupPort => ({
  async resolveCustomer(identifier) {
    const found = await customers.findByIdentifier(identifier)
    if (!found.ok) return undefined
    const { id, company, contact, status } = found.value
    const displayName = company?.legalName ?? NonEmptyString.unsafe(`${contact.firstName} ${contact.lastName}`)
    const isActive = status === 'Active'
    return {
      principal: Principal.Customer(id, displayName, contact.email),
      isActive,
      inactiveReason: isActive ? undefined : `Customer account is ${status}`,
    }
  },
})
