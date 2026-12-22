import { type ContactPerson, type CustomerFilter, CustomerView } from '@mpb/customers-core'
import { type Customer, type CustomerRepository, CustomerSearch } from '@mpb/customers-core/ports'
import { createMemoryCustomerRepository } from '@mpb/customers-memory'
import { golden } from '@mpb/golden'
import { testDatabase } from '@mpb/platform-db/testing'
import { EmailAddress, NonEmptyString } from '@mpb/shared'
import { afterEach, describe, expect, it } from 'vitest'
import { createPostgresCustomerRepository, customersMigrations } from '../src/index.ts'

/** The first recorded version of every golden customer; tags are a set, sorted here for comparison. */
const samples: Customer[] = [
  ...new Map(
    golden<unknown[]>('customers/CustomerView')
      .map(raw => CustomerView.parse(raw))
      .reverse()
      .map(c => [c.id, { ...c, tags: c.tags.toSorted() }]),
  ).values(),
]
const b2b = samples.find(c => c.id === 'cust-print-shop-pro')!
const company = b2b.company!

const closers: (() => Promise<void>)[] = []
afterEach(async () => {
  for (const close of closers.splice(0)) await close()
})
const postgres = async () => {
  const { db, close } = await testDatabase([customersMigrations])
  closers.push(close)
  return createPostgresCustomerRepository(db)
}

const adapters: [string, () => Promise<CustomerRepository>][] = [
  ['in-memory', async () => createMemoryCustomerRepository()],
  ['postgres', postgres],
]

describe.each(adapters)('customer repository contract: %s', (_, fresh) => {
  const filled = async (customers: Customer[]) => {
    const repository = await fresh()
    for (const c of customers) await repository.save(c)
    return repository
  }

  it('customers round-trip and list newest first', async () => {
    const repository = await filled(samples)
    const all = await repository.search({})
    expect(all).toEqual(CustomerSearch.search({}, samples))
    expect(all.map(c => c.createdAt)).toEqual(
      all
        .map(c => c.createdAt)
        .sort()
        .reverse(),
    )
    for (const c of samples) expect(await repository.findById(c.id)).toEqual(c)
  })

  it('search agrees with the reference semantics', async () => {
    const extra: ContactPerson = {
      firstName: NonEmptyString.unsafe('Zdeňka'),
      lastName: NonEmptyString.unsafe('Šťastná'),
      email: EmailAddress.unsafe('zdenka@tiskarna.cz'),
    }
    const customers = samples.map(c =>
      c.id === b2b.id ? { ...c, tags: ['Velkoodběratel', 'vip'], additionalContacts: [extra] } : c,
    )
    const { status, segment, tier, contact } = b2b
    const others: CustomerFilter[] = [
      {},
      { status: 'Active' },
      { status: 'PendingApproval' },
      { segment },
      { tier },
      { query: '  ' },
    ]
    const matching: CustomerFilter[] = [
      { query: b2b.id.slice(-3).toUpperCase() },
      { query: ` ${contact.email.toUpperCase()} ` },
      { query: `${contact.firstName} ${contact.lastName}`.toLowerCase() },
      { query: 'ZDEŇKA ŠŤ' },
      { query: 'zdenka@tiskarna' },
      { query: company.legalName.slice(1).toUpperCase() },
      { query: company.registrationNumber },
      { query: company.vatId!.toLowerCase() },
      { query: 'odběr' },
      { segment, tier, status, query: 'vip' },
    ]
    const repository = await filled(customers)
    const ids = (cs: Customer[]) => cs.map(c => c.id)
    for (const filter of [...others, ...matching])
      expect(ids(await repository.search(filter)), JSON.stringify(filter)).toEqual(
        ids(CustomerSearch.search(filter, customers)),
      )
    for (const filter of matching)
      expect(ids(await repository.search(filter)), JSON.stringify(filter)).toContain(b2b.id)
    expect(await repository.search({ query: '%' })).toEqual([])
  })

  it('looks up by e-mail, whitespace-insensitive IČO and case-insensitive DIČ', async () => {
    const repository = await filled(samples)
    expect((await repository.findByEmail(b2b.contact.email))?.id).toBe(b2b.id)
    const spaced = NonEmptyString.unsafe(` ${[...company.registrationNumber].join(' ')} `)
    expect((await repository.findByRegistrationNumber(spaced))?.id).toBe(b2b.id)
    const lower = NonEmptyString.unsafe(company.vatId!.toLowerCase())
    expect((await repository.findByVatId(lower))?.id).toBe(b2b.id)
    expect(await repository.findByEmail(EmailAddress.unsafe('missing@nowhere.cz'))).toBeUndefined()
  })

  it('save overwrites an existing customer, replacing collections and appending to the audit log', async () => {
    const repository = await filled([b2b])
    const updated: Customer = {
      ...b2b,
      tier: 'Platinum',
      tags: ['vip'],
      notes: [],
      shippingAddresses: b2b.shippingAddresses.slice(1),
      additionalContacts: [],
      auditLog: [...b2b.auditLog, { ...b2b.auditLog[0]!, action: 'TierChanged' }],
    }
    await repository.save(updated)
    expect(await repository.search({})).toEqual([updated])
  })
})
