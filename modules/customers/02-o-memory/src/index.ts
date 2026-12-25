import { type CustomerService, createCustomerService } from '@mpb/customers-core'
import { type Customer, type CustomerRepository, CustomerSearch } from '@mpb/customers-core/ports'
import type { EventBus } from '@mpb/shared'

const stripped = (s: string) => s.replace(/\s+/g, '')

export function createMemoryCustomerRepository(initial: Iterable<Customer> = []): CustomerRepository {
  const customers = new Map<string, Customer>()
  for (const c of initial) customers.set(c.id, c)
  const find = async (p: (c: Customer) => boolean) => customers.values().find(p)
  return {
    findById: async id => customers.get(id),
    findByEmail: email => find(c => c.contact.email === email),
    findByRegistrationNumber: regNo =>
      find(c => c.company !== undefined && stripped(c.company.registrationNumber) === stripped(regNo)),
    findByVatId: vatId =>
      find(
        c =>
          c.company?.vatId !== undefined && stripped(c.company.vatId).toUpperCase() === stripped(vatId).toUpperCase(),
      ),
    search: async filter => CustomerSearch.search(filter, customers.values()),
    save: async customer => {
      customers.set(customer.id, customer)
    },
  }
}

/** In-memory `CustomerService` starting from `initial`. */
export const createMemoryCustomerService = (eventBus: EventBus, initial: Iterable<Customer> = []): CustomerService =>
  createCustomerService({ repository: createMemoryCustomerRepository(initial), eventBus })
