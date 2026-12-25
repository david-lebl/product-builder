import type { CustomerId, EmailAddress, NonEmptyString } from '@mpb/shared'
import type { Customer } from './customer.ts'
import type { ContactPerson, CustomerFilter } from './model.ts'

export type { Customer } from './customer.ts'

export type CustomerRepository = {
  findById(id: CustomerId): Promise<Customer | undefined>
  findByEmail(email: EmailAddress): Promise<Customer | undefined>
  /** Whitespace-insensitive. */
  findByRegistrationNumber(regNo: NonEmptyString): Promise<Customer | undefined>
  /** Whitespace- and case-insensitive. */
  findByVatId(vatId: NonEmptyString): Promise<Customer | undefined>
  /** Customers matching `filter` (semantics: [[CustomerSearch.matches]]), newest first. */
  search(filter: CustomerFilter): Promise<Customer[]>
  save(customer: Customer): Promise<void>
}

/** The free-text needle: trimmed, lower-cased, absent when blank. */
const needle = (filter: CustomerFilter): string | undefined => filter.query?.trim().toLowerCase() || undefined

/** Free text is a case-insensitive substring of the id, the contacts' name and e-mail, company name, IČO, DIČ or tags. */
const matches =
  (filter: CustomerFilter) =>
  (c: Customer): boolean => {
    if (filter.status !== undefined && filter.status !== c.status) return false
    if (filter.segment !== undefined && filter.segment !== c.segment) return false
    if (filter.tier !== undefined && filter.tier !== c.tier) return false
    const q = needle(filter)
    if (q === undefined) return true
    const contactTexts = (p: ContactPerson) => [p.email, `${p.firstName} ${p.lastName}`]
    return [
      c.id,
      ...[c.contact, ...c.additionalContacts].flatMap(contactTexts),
      c.company?.legalName,
      c.company?.registrationNumber,
      c.company?.vatId,
      ...c.tags,
    ].some(text => text?.toLowerCase().includes(q))
  }

/** The reference semantics of [[CustomerFilter]]: the in-memory adapter applies it directly, the PostgreSQL adapter
 * translates it to SQL and must agree with it (checked by the repository contract spec).
 */
export const CustomerSearch = {
  needle,
  matches,
  /** In-memory reference implementation of [[CustomerRepository.search]]. */
  search: (filter: CustomerFilter, customers: Iterable<Customer>): Customer[] => {
    const key = (c: Customer) => `${c.createdAt} ${c.id}`
    return [...customers].filter(matches(filter)).sort((a, b) => (key(a) < key(b) ? 1 : key(a) > key(b) ? -1 : 0))
  },
}
