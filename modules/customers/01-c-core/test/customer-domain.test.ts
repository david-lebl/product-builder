import {
  type Address,
  CustomerId,
  createEventBus,
  EmailAddress,
  EmployeeId,
  Instant,
  Money,
  NonEmptyString,
  Result,
} from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { Customer } from '../src/customer.ts'
import {
  type CompanyProfile,
  type ContactPerson,
  CustomerActor,
  CustomerIdentifier,
  CustomerView,
  createCustomerService,
  PaymentTerms,
  type RegisterCustomerCmd,
  type UpdateCustomerProfileCmd,
} from '../src/index.ts'
import { type CustomerRepository, CustomerSearch } from '../src/ports.ts'

const now = Instant.unsafe('2026-03-10T10:00:00Z')
const text = NonEmptyString.unsafe

const address: Address = {
  street: text('Václavské náměstí 1'),
  city: text('Praha'),
  postalCode: text('11000'),
  countryCode: text('CZ'),
}
const company: CompanyProfile = {
  legalName: text('PrintStudio s.r.o.'),
  registrationNumber: text('12345601'),
  vatId: text('CZ12345601'),
  contactPerson: text('Jan Novák'),
}
const contact = (email: string): ContactPerson => ({
  firstName: text('Jan'),
  lastName: text('Novák'),
  email: EmailAddress.unsafe(email),
})
const registration = (id: string, overrides: Partial<RegisterCustomerCmd> = {}): RegisterCustomerCmd => ({
  id: CustomerId.unsafe(id),
  segment: 'Business',
  company,
  contact: contact(`${id}@co.cz`),
  billingAddress: address,
  additionalContacts: [],
  shippingAddresses: [],
  ...overrides,
})
const individual = (id: string) => registration(id, { segment: 'Individual', company: undefined })
const registered = (cmd: RegisterCustomerCmd) => Result.orThrow(Customer.register(cmd, now))
const profileOf = (c: Customer, overrides: Partial<UpdateCustomerProfileCmd> = {}): UpdateCustomerProfileCmd => ({
  id: c.id,
  company: c.company,
  contact: c.contact,
  billingAddress: c.billingAddress,
  tags: c.tags,
  actor: CustomerActor.System,
  ...overrides,
})

const repositoryStub = (): CustomerRepository => {
  const all = new Map<string, Customer>()
  const find = async (p: (c: Customer) => boolean) => [...all.values()].find(p)
  return {
    findById: async id => all.get(id),
    findByEmail: email => find(c => c.contact.email === email),
    findByRegistrationNumber: regNo => find(c => c.company?.registrationNumber === regNo),
    findByVatId: vatId => find(c => c.company?.vatId === vatId),
    search: async filter => CustomerSearch.search(filter, all.values()),
    save: async c => {
      all.set(c.id, c)
    },
  }
}
const fixture = () => {
  const eventBus = createEventBus()
  return { service: createCustomerService({ repository: repositoryStub(), eventBus }), events: eventBus.subscribe() }
}

describe('customer aggregate', () => {
  it('B2B registration requires a company profile and starts pending; individuals start active', () => {
    expect(Customer.register(registration('c-bad', { company: undefined }), now)).toEqual({
      ok: false,
      error: { _tag: 'CompanyProfileRequired', segment: 'Business' },
    })
    expect(registered(registration('c-b2b')).status).toBe('PendingApproval')
    expect(registered(individual('c-ind')).status).toBe('Active')
  })

  it('normalises and validates Czech company identifiers on registration and profile edits; keeps foreign ones', () => {
    const register = (registrationNumber: string, vatId?: string, countryCode = 'CZ') =>
      Customer.register(
        registration('c-ids', {
          company: { ...company, registrationNumber: text(registrationNumber), vatId: vatId ? text(vatId) : undefined },
          billingAddress: { ...address, countryCode: text(countryCode) },
        }),
        now,
      )
    const customer = Result.orThrow(register(' 270 74 358 ', 'cz 27074358'))
    expect(customer.company).toMatchObject({ registrationNumber: '27074358', vatId: 'CZ27074358' })
    const invalid = { ok: false, error: { _tag: 'InvalidCompanyIdentifier' } }
    expect(register('27074359')).toMatchObject(invalid)
    expect(register('27074358', 'DE123')).toMatchObject(invalid)
    expect(Result.orThrow(register('HRB 1234', 'de 123456789', 'DE')).company).toMatchObject({
      registrationNumber: 'HRB1234',
      vatId: 'DE123456789',
    })
    expect(
      Customer.updateProfile(
        customer,
        profileOf(customer, { company: { ...company, registrationNumber: text('1234') } }),
        now,
      ),
    ).toMatchObject(invalid)
  })

  it('NetInvoice is refused for individuals and pending accounts, granted to active B2B, revoked on suspension', () => {
    const net30 = PaymentTerms.NetInvoice(30, { amount: Money.unsafe(50000), currency: 'CZK' })
    const b2b = registered(registration('c-b2b'))
    const grant = (c: Customer, terms = net30) => Customer.withPaymentTerms(c, terms, CustomerActor.System, now)
    expect(grant(b2b)).toMatchObject({ ok: false, error: { _tag: 'NetInvoiceNotEligible' } })
    expect(grant(registered(individual('c-ind')))).toMatchObject({
      ok: false,
      error: { _tag: 'NetInvoiceNotEligible' },
    })

    const active = Result.orThrow(Customer.approve(b2b, CustomerActor.System, now))
    const granted = Result.orThrow(grant(active))
    expect(granted.paymentTerms).toEqual(net30)
    expect(granted.auditLog.at(-1)?.summary).toBe('Granted Net-30 invoice terms (limit 50000 CZK)')
    const suspended = Result.orThrow(
      Customer.suspend(granted, text('Overdue invoice'), undefined, CustomerActor.System, now),
    )
    expect(suspended).toMatchObject({ status: 'Suspended', paymentTerms: { _tag: 'PrepaidOnly' } })
    expect(suspended.auditLog.at(-1)?.summary).toBe('Account suspended: Overdue invoice')

    const limit = { amount: Money.unsafe(1), currency: 'CZK' } as const
    for (const terms of [
      PaymentTerms.NetInvoice(0, limit),
      PaymentTerms.NetInvoice(91, limit),
      PaymentTerms.NetInvoice(30, { ...limit, amount: Money.zero }),
    ])
      expect(grant(active, terms)).toMatchObject({ ok: false, error: { _tag: 'InvalidCreditTerms' } })
  })

  it('profile edits describe what changed and keep a valid default delivery address', () => {
    const customer = registered(
      registration('c-1', {
        shippingAddresses: [address, { ...address, city: text('Brno') }],
        defaultShippingIndex: 1,
      }),
    )
    expect(CustomerView.defaultShippingAddress(customer)?.city).toBe('Brno')
    const edit = (overrides: Partial<UpdateCustomerProfileCmd>) =>
      Result.orThrow(Customer.updateProfile(customer, profileOf(customer, overrides), now))
    expect(edit({}).auditLog.at(-1)?.summary).toBe('Profile saved (no field changes)')
    const edited = edit({
      tags: ['vip', 'vip'],
      shippingAddresses: [address],
      additionalContacts: [contact('eva@co.cz')],
    })
    expect(edited).toMatchObject({ tags: ['vip'], defaultShippingIndex: 0 })
    expect(edited.auditLog.at(-1)?.summary).toBe('Updated additional contacts (1), delivery addresses (1), tags')
    const person = registered(individual('c-ind'))
    expect(
      Customer.updateProfile(person, profileOf(person, { additionalContacts: [contact('eva@co.cz')] }), now),
    ).toEqual({ ok: false, error: { _tag: 'MultipleContactsNotAllowed', segment: 'Individual' } })
  })
})

describe('customer service', () => {
  it('refuses duplicate ids and e-mails, looks up by e-mail / IČO / DIČ and publishes domain events', async () => {
    const { service, events } = fixture()
    const cmd = registration('c-1', { segment: 'Agency', contact: contact('agency@studio.cz') })
    const { email } = cmd.contact
    const created = Result.orThrow(await service.register(cmd))
    expect(created.status).toBe('PendingApproval')
    expect(await service.register({ ...cmd, id: CustomerId.unsafe('c-2') })).toEqual({
      ok: false,
      error: { _tag: 'EmailAlreadyRegistered', email },
    })
    expect(await service.register({ ...cmd, contact: contact('other@studio.cz') })).toEqual({
      ok: false,
      error: { _tag: 'CustomerIdAlreadyExists', id: 'c-1' },
    })
    for (const identifier of [
      CustomerIdentifier.Email(email),
      CustomerIdentifier.CompanyRegNo(company.registrationNumber),
      CustomerIdentifier.VatId(company.vatId!),
    ])
      expect(await service.findByIdentifier(identifier)).toMatchObject({ ok: true, value: { id: 'c-1' } })
    expect(await service.findByIdentifier(CustomerIdentifier.CompanyRegNo(text('99999999')))).toMatchObject({
      ok: false,
    })
    expect(await service.approve(created.id)).toMatchObject({ ok: true, value: { status: 'Active' } })
    expect(events.drain().map(e => e._tag)).toEqual(['CustomerRegistered', 'CustomerApproved'])
  })

  it('announces tier changes once, records the acting employee and guards e-mail changes', async () => {
    const { service, events } = fixture()
    const a = Result.orThrow(await service.register(registration('c-a')))
    const b = Result.orThrow(await service.register(registration('c-b')))
    events.drain()
    await service.changeTier(a.id, 'Gold')
    await service.changeTier(a.id, 'Gold')
    expect(events.drain()).toMatchObject([
      { _tag: 'CustomerTierChanged', customerId: 'c-a', previousTier: 'Standard', newTier: 'Gold' },
    ])
    const employee = EmployeeId.unsafe('emp-1')
    const noted = Result.orThrow(await service.addNote(a.id, text('Call back'), employee, text('Eva')))
    expect(noted.notes).toMatchObject([{ text: 'Call back', authorId: 'emp-1' }])
    expect(noted.auditLog.at(-1)?.actor).toEqual(CustomerActor.Employee(employee, text('Eva')))
    expect(await service.updateProfile(profileOf(a, { contact: b.contact }))).toEqual({
      ok: false,
      error: { _tag: 'EmailAlreadyRegistered', email: b.contact.email },
    })
    expect(await service.getById(CustomerId.unsafe('nobody'))).toEqual({
      ok: false,
      error: { _tag: 'NotFound', id: 'nobody' },
    })
  })
})
