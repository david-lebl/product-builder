import { SampleCustomers } from '@mpb/demo-data'
import { CustomerSegment, deepEqual } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  AddressDraft,
  type ContactDraft,
  currentCmd,
  emailOwners,
  ProfileDraft,
  parseTags,
  profileCmd,
  promoteContactCmd,
  RegisterDraft,
  registerCmd,
  removeShippingCmd,
  suggestedId,
  TermsDraft,
  termsValue,
  validateProfile,
  validateRegister,
  validateTerms,
} from '../src/views/customers/customer-drafts.ts'
import { personName } from '../src/views/customers/customer-format.ts'

const contact = (firstName: string, lastName: string, email = ''): ContactDraft => ({
  firstName,
  lastName,
  email,
  phone: '',
  roleTitle: '',
})
const printShopPro = SampleCustomers.all.find(c => c.id === SampleCustomers.printShopProId)!

describe('customer registration draft', () => {
  const filled = RegisterDraft.make({
    companyName: 'Nova',
    regNo: '28991125',
    contact: contact('Tereza', 'Králová', 'Tereza@Nova.cz'),
    billing: { street: 'Main 1', city: 'Praha', postalCode: '110 00', countryCode: 'CZ' },
  })
  const validate = (d: RegisterDraft, ids = new Set<string>(), owners = {}) => validateRegister(d, ids, owners, false)

  it('suggests readable, collision-free ids (diacritics stripped)', () => {
    const d = RegisterDraft.make({ companyName: 'Ateliér Nová s.r.o.' })
    expect(suggestedId(d, new Set())).toBe('cust-atelier-nova-s-r-o')
    expect(suggestedId(d, new Set(['cust-atelier-nova-s-r-o']))).toBe('cust-atelier-nova-s-r-o-2')
    const person = RegisterDraft.make({ segment: 'Individual', contact: contact('Jana', 'Černá') })
    expect(suggestedId(person, new Set())).toBe('cust-jana-cerna')
    expect(suggestedId(RegisterDraft.make(), new Set())).toBe('cust-new')
    expect(suggestedId(RegisterDraft.make({ contact: contact('', '', 'info@x.cz') }), new Set())).toBe('cust-info')
  })

  it('flags required fields, the company of B2B customers, taken emails and ids', () => {
    expect(Object.keys(validate(RegisterDraft.make()))).toEqual(
      expect.arrayContaining([
        'companyName',
        'regNo',
        'contact.firstName',
        'contact.lastName',
        'contact.email',
        'billing.street',
      ]),
    )
    expect(validate(RegisterDraft.make({ segment: 'Individual' }))).not.toHaveProperty('companyName')
    expect(validate(filled)).toEqual({})

    const clash = validate({ ...filled, customId: 'cust-x' }, new Set(['cust-x']), { 'tereza@nova.cz': 'Other Co' })
    expect(clash.customId).toContain('already in use')
    expect(clash['contact.email']).toContain('Other Co')
    expect(validate({ ...filled, customId: 'Bad ID' })).toHaveProperty('customId')

    const cmd = registerCmd(filled, new Set())
    expect(cmd.id).toBe('cust-nova')
    expect(cmd.contact.email).toBe('tereza@nova.cz')
    expect(cmd.company?.contactPerson).toBe('Tereza Králová')
  })

  it('checks Czech ids of Czech companies only', () => {
    expect(Object.keys(validate({ ...filled, regNo: '28991126', vatId: 'DE1' }))).toEqual(['regNo', 'vatId'])
    const foreign = {
      ...filled,
      regNo: 'HRB 1',
      vatId: 'DE1',
      billing: { ...AddressDraft.empty, ...filled.billing, countryCode: 'DE' },
    }
    expect(validate(foreign)).toEqual({})
  })
})

describe('customer profile draft', () => {
  const c = printShopPro

  it('promotes contacts and keeps the default delivery address consistent', () => {
    const promoted = promoteContactCmd(c, 0)!
    expect(promoted.contact).toEqual(c.additionalContacts[0])
    expect(promoted.additionalContacts?.[0]).toEqual(c.contact)
    expect(promoted.company?.contactPerson).toBe(personName(c.additionalContacts[0]!))
    expect(promoteContactCmd(c, 99)).toBeUndefined()

    expect(removeShippingCmd({ ...c, defaultShippingIndex: 1 }, 0).defaultShippingIndex).toBe(0)
  })

  it('validates and rebuilds the current profile', () => {
    const draft = ProfileDraft.from(c, 'Contacts')
    const validate = (d: ProfileDraft, owners = {}) => validateProfile(d, c.segment, owners, false)
    expect(CustomerSegment.isB2b(c.segment)).toBe(true)
    expect(validate(draft)).toEqual({})
    const duplicate = validate({ ...draft, extras: [...draft.extras, draft.primary] })
    expect(Object.keys(duplicate)).toEqual([`extras.${draft.extras.length}.email`])
    const cmd = profileCmd(draft, c)
    const current = { ...currentCmd(c), company: cmd.company }
    expect(deepEqual({ ...cmd, tags: cmd.tags.toSorted() }, { ...current, tags: c.tags.toSorted() })).toBe(true)
    // The customer's own addresses are not "taken" by itself
    expect(validate(draft, emailOwners(SampleCustomers.all, c.id))).toEqual({})
    expect(validate(draft, emailOwners(SampleCustomers.all))).toHaveProperty(['primary.email'])
  })

  it('reads tags as a set', () => {
    expect(parseTags(' vip, , b2b,vip ')).toEqual(['vip', 'b2b'])
  })
})

describe('payment terms draft', () => {
  it('round-trips the current terms and validates the 1–90 day window', () => {
    const d = TermsDraft.from(printShopPro)
    expect(d.kind).toBe('Net')
    expect(deepEqual(termsValue(d), printShopPro.paymentTerms)).toBe(true)
    expect(TermsDraft.same(d, { ...d, limit: `${d.limit}.00` })).toBe(true)
    expect(TermsDraft.same(d, { ...d, limit: '1' })).toBe(false)
    expect(validateTerms(d, false)).toEqual({})
    expect(validateTerms({ ...d, dueDays: '120' }, false)).toHaveProperty('dueDays')
    expect(validateTerms({ ...d, limit: '0' }, false)).toHaveProperty('limit')
    expect(validateTerms({ ...d, kind: 'Prepaid', limit: '0' }, false)).toEqual({})
  })
})
