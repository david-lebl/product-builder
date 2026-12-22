import {
  type CompanyProfile,
  type ContactPerson,
  type CustomerView,
  CzechBusinessIds,
  Ico,
  PaymentTerms,
  type RegisterCustomerCmd,
  type UpdateCustomerProfileCmd,
} from '@mpb/customers-core'
import {
  type Address,
  type Currency,
  CustomerId,
  CustomerSegment,
  type Decimal,
  DecimalSchema,
  EmailAddress,
  Money,
  NonEmptyString,
  Result,
} from '@mpb/shared'
import { displayName, personName } from './customer-format.ts'

/** Plain-string form drafts for customer creation & editing, with the same rules the customers core enforces.
 *
 * Validation returns a message per field, so the view can mark each field inline. Field keys are dotted paths
 * (`primary.email`, `extras.1.firstName`, `shipping.0.city`, …).
 */
export type Errors = Readonly<Record<string, string>>

const messages = (isCs: boolean) => ({
  required: isCs ? 'Povinné pole.' : 'Required.',
  email: isCs ? 'Neplatná e-mailová adresa.' : 'Enter a valid email address.',
  emailTaken: (owner: string) =>
    isCs ? `E-mail už používá zákazník „${owner}“.` : `Email is already used by “${owner}”.`,
  emailDuplicate: isCs ? 'Tento e-mail už má jiná kontaktní osoba.' : 'Another contact already uses this email.',
  idTaken: isCs ? 'Toto ID už existuje.' : 'This ID is already in use.',
  idFormat: isCs ? 'Použijte malá písmena, číslice a pomlčky.' : 'Use lowercase letters, digits and dashes.',
  dueDays: isCs ? 'Zadejte 1 až 90 dní.' : 'Enter 1 to 90 days.',
  limit: isCs ? 'Zadejte kladnou částku.' : 'Enter a positive amount.',
  ico: isCs
    ? 'Neplatné IČO (8 číslic s platnou kontrolní číslicí).'
    : 'Invalid IČO (8 digits with a valid check digit).',
  dic: isCs ? 'Neplatné DIČ (CZ a 8–10 číslic).' : 'Invalid DIČ (CZ followed by 8–10 digits).',
})
type Messages = ReturnType<typeof messages>

const filled = (v: string): boolean => v.trim() !== ''
const optional = (v: string): NonEmptyString | undefined => Result.toOption(NonEmptyString.of(v))
const text = (v: string): NonEmptyString => NonEmptyString.unsafe(v.trim())

/** Errors of the empty ones among `fields` (key → value). */
const missing = (fields: Readonly<Record<string, string>>, m: Messages): Errors =>
  Object.fromEntries(Object.entries(fields).flatMap(([key, value]) => (filled(value) ? [] : [[key, m.required]])))

type CompanyFields = { companyName: string; regNo: string; vatId: string }

/** Required company fields plus the Czech IČO / DIČ rules (billing country CZ) the server enforces too. */
const validateCompany = ({ companyName, regNo, vatId }: CompanyFields, country: string, m: Messages): Errors => {
  const czech = CzechBusinessIds.isCzech(country)
  return {
    ...missing({ companyName, regNo }, m),
    ...(czech && filled(regNo) && !Ico.of(regNo).ok && { regNo: m.ico }),
    ...(czech && filled(vatId) && !CzechBusinessIds.validateDic(vatId).ok && { vatId: m.dic }),
  }
}

const toCompany = (d: CompanyFields, contact: ContactPerson): CompanyProfile => ({
  legalName: text(d.companyName),
  registrationNumber: text(d.regNo),
  vatId: optional(d.vatId),
  contactPerson: NonEmptyString.unsafe(personName(contact)),
})

// ── Contacts ─────────────────────────────────────────────────────────────────

export type ContactDraft = { firstName: string; lastName: string; email: string; phone: string; roleTitle: string }
export const ContactDraft = {
  empty: { firstName: '', lastName: '', email: '', phone: '', roleTitle: '' } as ContactDraft,
  from: (cp: ContactPerson): ContactDraft => ({
    firstName: cp.firstName,
    lastName: cp.lastName,
    email: cp.email,
    phone: cp.phone ?? '',
    roleTitle: cp.roleTitle ?? '',
  }),
}

const validateContact = (prefix: string, d: ContactDraft, m: Messages): Errors => ({
  ...missing(
    { [`${prefix}.firstName`]: d.firstName, [`${prefix}.lastName`]: d.lastName, [`${prefix}.email`]: d.email },
    m,
  ),
  ...(filled(d.email) && !EmailAddress.of(d.email).ok && { [`${prefix}.email`]: m.email }),
})

const toContact = (d: ContactDraft): ContactPerson => ({
  firstName: text(d.firstName),
  lastName: text(d.lastName),
  email: EmailAddress.unsafe(d.email),
  phone: optional(d.phone),
  roleTitle: optional(d.roleTitle),
})

/** Emails of every other customer's contacts → that customer's display name (duplicate-email guard). */
export const emailOwners = (customers: readonly CustomerView[], except?: CustomerId): Errors =>
  Object.fromEntries(
    customers
      .filter(c => c.id !== except)
      .flatMap(c => [c.contact, ...c.additionalContacts].map(cp => [cp.email.toLowerCase(), displayName(c)])),
  )

const validateEmailsUnique = (
  contacts: readonly (readonly [string, ContactDraft])[],
  owners: Errors,
  m: Messages,
): Errors => {
  const errors: Record<string, string> = {}
  const seen = new Set<string>()
  for (const [key, d] of contacts) {
    const email = d.email.trim().toLowerCase()
    if (!email) continue
    const owner = Object.hasOwn(owners, email) ? owners[email] : undefined
    if (seen.has(email)) errors[`${key}.email`] = m.emailDuplicate
    else if (owner !== undefined) errors[`${key}.email`] = m.emailTaken(owner)
    seen.add(email)
  }
  return errors
}

// ── Addresses ────────────────────────────────────────────────────────────────

export type AddressDraft = { street: string; city: string; postalCode: string; countryCode: string }
export const AddressDraft = {
  empty: { street: '', city: '', postalCode: '', countryCode: 'CZ' } as AddressDraft,
  from: ({ street, city, postalCode, countryCode }: Address): AddressDraft => ({
    street,
    city,
    postalCode,
    countryCode,
  }),
}

const validateAddress = (prefix: string, d: AddressDraft, m: Messages): Errors =>
  missing(
    {
      [`${prefix}.street`]: d.street,
      [`${prefix}.city`]: d.city,
      [`${prefix}.postalCode`]: d.postalCode,
      [`${prefix}.countryCode`]: d.countryCode,
    },
    m,
  )

const toAddress = (d: AddressDraft): Address => ({
  street: text(d.street),
  city: text(d.city),
  postalCode: text(d.postalCode),
  countryCode: text(d.countryCode.toUpperCase()),
})

// ── Profile editing ──────────────────────────────────────────────────────────

export type Section = 'Company' | 'Contacts' | 'Addresses' | 'Tags'

export type ProfileDraft = CompanyFields & {
  customerId: CustomerId
  section: Section
  primary: ContactDraft
  extras: readonly ContactDraft[]
  billing: AddressDraft
  shipping: readonly AddressDraft[]
  defaultShipping: number
  tags: string
  showErrors: boolean
}

export const ProfileDraft = {
  from: (c: CustomerView, section: Section): ProfileDraft => ({
    customerId: c.id,
    section,
    companyName: c.company?.legalName ?? '',
    regNo: c.company?.registrationNumber ?? '',
    vatId: c.company?.vatId ?? '',
    primary: ContactDraft.from(c.contact),
    extras: c.additionalContacts.map(ContactDraft.from),
    billing: AddressDraft.from(c.billingAddress),
    shipping: c.shippingAddresses.map(AddressDraft.from),
    defaultShipping: c.defaultShippingIndex ?? 0,
    tags: c.tags.toSorted().join(', '),
    showErrors: false,
  }),
}

export const parseTags = (raw: string): string[] => [
  ...new Set(
    raw
      .split(',')
      .map(tag => tag.trim())
      .filter(Boolean),
  ),
]

export const validateProfile = (d: ProfileDraft, segment: CustomerSegment, owners: Errors, isCs: boolean): Errors => {
  const m = messages(isCs)
  const contacts = [['primary', d.primary] as const, ...d.extras.map((contact, i) => [`extras.${i}`, contact] as const)]
  return Object.assign(
    {},
    CustomerSegment.isB2b(segment) && validateCompany(d, d.billing.countryCode, m),
    ...contacts.map(([key, contact]) => validateContact(key, contact, m)),
    validateAddress('billing', d.billing, m),
    ...d.shipping.map((address, i) => validateAddress(`shipping.${i}`, address, m)),
    validateEmailsUnique(contacts, owners, m),
  )
}

/** The profile fields as they are now: the base of quick actions such as "Make primary". The state fills in the actor. */
export const currentCmd = (c: CustomerView): UpdateCustomerProfileCmd => ({
  id: c.id,
  company: c.company,
  contact: c.contact,
  billingAddress: c.billingAddress,
  tags: c.tags,
  additionalContacts: CustomerSegment.isB2b(c.segment) ? c.additionalContacts : undefined,
  shippingAddresses: c.shippingAddresses,
  defaultShippingIndex: c.defaultShippingIndex,
  actor: { _tag: 'System' },
})

/** Builds the update command from a draft that passed [[validateProfile]]. */
export const profileCmd = (d: ProfileDraft, c: CustomerView): UpdateCustomerProfileCmd => {
  const b2b = CustomerSegment.isB2b(c.segment)
  const contact = toContact(d.primary)
  const last = d.shipping.length - 1
  return {
    id: c.id,
    company: b2b ? toCompany(d, contact) : undefined,
    contact,
    billingAddress: toAddress(d.billing),
    tags: parseTags(d.tags),
    additionalContacts: b2b ? d.extras.map(toContact) : undefined,
    shippingAddresses: d.shipping.map(toAddress),
    defaultShippingIndex: last >= 0 ? Math.min(Math.max(0, d.defaultShipping), last) : undefined,
    actor: { _tag: 'System' },
  }
}

/** Promotes additional contact `idx` to primary; the former primary becomes the first additional contact. */
export const promoteContactCmd = (c: CustomerView, idx: number): UpdateCustomerProfileCmd | undefined => {
  const promoted = c.additionalContacts[idx]
  return (
    promoted && {
      ...currentCmd(c),
      contact: promoted,
      additionalContacts: [c.contact, ...c.additionalContacts.toSpliced(idx, 1)],
      company: c.company && { ...c.company, contactPerson: NonEmptyString.unsafe(personName(promoted)) },
    }
  )
}

export const removeContactCmd = (c: CustomerView, idx: number): UpdateCustomerProfileCmd => ({
  ...currentCmd(c),
  additionalContacts: c.additionalContacts.toSpliced(idx, 1),
})

export const setDefaultShippingCmd = (c: CustomerView, idx: number): UpdateCustomerProfileCmd => ({
  ...currentCmd(c),
  defaultShippingIndex: idx,
})

/** The default address index after address `removed` is gone: the same address, or the first one when it was removed. */
export const defaultAfterRemoval = (current: number, removed: number): number =>
  removed < current ? current - 1 : removed === current ? 0 : current

export const removeShippingCmd = (c: CustomerView, idx: number): UpdateCustomerProfileCmd => {
  const shippingAddresses = c.shippingAddresses.toSpliced(idx, 1)
  return {
    ...currentCmd(c),
    shippingAddresses,
    defaultShippingIndex: shippingAddresses.length ? defaultAfterRemoval(c.defaultShippingIndex ?? 0, idx) : undefined,
  }
}

// ── Registration ─────────────────────────────────────────────────────────────

export type RegisterDraft = CompanyFields & {
  segment: CustomerSegment
  contact: ContactDraft
  billing: AddressDraft
  customId: string
}
export const RegisterDraft = {
  make: (fields: Partial<RegisterDraft> = {}): RegisterDraft => ({
    segment: 'Business',
    companyName: '',
    regNo: '',
    vatId: '',
    contact: ContactDraft.empty,
    billing: AddressDraft.empty,
    customId: '',
    ...fields,
  }),
}

/** Customer ids: lowercase letters, digits and dashes, starting with a letter or digit. */
export const isValidId = (id: string): boolean => /^[a-z0-9][a-z0-9-]*$/.test(id)

/** `'Ateliér Nová s.r.o.'` → `'atelier-nova-s-r-o'`: without diacritics, any other run of characters is one dash, at
 * most 40 characters.
 */
export const slug = (raw: string): string =>
  raw
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-/, '')
    .slice(0, 40)
    .replace(/-$/, '')

/** Readable, collision-free id from the company or person name (`cust-atelier-nova`, `cust-atelier-nova-2`, …). */
export const suggestedId = (
  d: Pick<RegisterDraft, 'segment' | 'companyName' | 'contact'>,
  existing: ReadonlySet<string>,
): string => {
  const person = `${d.contact.firstName} ${d.contact.lastName}`.trim() || d.contact.email.split('@')[0]!
  const source = CustomerSegment.isB2b(d.segment) && filled(d.companyName) ? d.companyName : person
  const base = `cust-${slug(source) || 'new'}`
  let id = base
  for (let n = 2; existing.has(id); n++) id = `${base}-${n}`
  return id
}

export const validateRegister = (
  d: RegisterDraft,
  existingIds: ReadonlySet<string>,
  owners: Errors,
  isCs: boolean,
): Errors => {
  const m = messages(isCs)
  const id = d.customId.trim()
  return {
    ...(CustomerSegment.isB2b(d.segment) && validateCompany(d, d.billing.countryCode, m)),
    ...validateContact('contact', d.contact, m),
    ...validateAddress('billing', d.billing, m),
    ...(id && !isValidId(id) && { customId: m.idFormat }),
    ...(isValidId(id) && existingIds.has(id) && { customId: m.idTaken }),
    ...validateEmailsUnique([['contact', d.contact]], owners, m),
  }
}

export const registerCmd = (d: RegisterDraft, existingIds: ReadonlySet<string>): RegisterCustomerCmd => {
  const contact = toContact(d.contact)
  return {
    id: CustomerId.unsafe(d.customId.trim() || suggestedId(d, existingIds)),
    segment: d.segment,
    company: CustomerSegment.isB2b(d.segment) ? toCompany(d, contact) : undefined,
    contact,
    billingAddress: toAddress(d.billing),
    additionalContacts: [],
    shippingAddresses: [],
  }
}

// ── Payment terms ────────────────────────────────────────────────────────────

export type TermsKind = 'Prepaid' | 'Net'

export type TermsDraft = {
  customerId: CustomerId
  kind: TermsKind
  dueDays: string
  limit: string
  currency: Currency
  showErrors: boolean
}

const parseAmount = (raw: string): Decimal | undefined =>
  DecimalSchema.safeParse(raw.replace(/\s/g, '').replace(',', '.')).data

const parseDueDays = (raw: string): number | undefined => {
  const days = /^\d+$/.test(raw.trim()) ? Number(raw) : 0
  return days >= 1 && days <= 90 ? days : undefined
}

export const TermsDraft = {
  from: ({ id: customerId, paymentTerms: t }: CustomerView): TermsDraft =>
    t._tag === 'PrepaidOnly'
      ? { customerId, kind: 'Prepaid', dueDays: '14', limit: '50000', currency: 'CZK', showErrors: false }
      : {
          customerId,
          kind: 'Net',
          dueDays: String(t.dueDays),
          limit: String(t.creditLimit.amount),
          currency: t.creditLimit.currency,
          showErrors: false,
        },

  /** Whether both drafts mean the same terms (`50000` = `50000.00`). */
  same: (a: TermsDraft, b: TermsDraft): boolean => {
    if (a.kind !== b.kind || a.kind === 'Prepaid') return a.kind === b.kind
    const [x, y] = [parseAmount(a.limit), parseAmount(b.limit)]
    return a.dueDays.trim() === b.dueDays.trim() && a.currency === b.currency && (x && y ? x.eq(y) : x === y)
  },
}

export const validateTerms = (d: TermsDraft, isCs: boolean): Errors => {
  if (d.kind === 'Prepaid') return {}
  const m = messages(isCs)
  return {
    ...(parseDueDays(d.dueDays) === undefined && { dueDays: m.dueDays }),
    ...(!parseAmount(d.limit)?.gt(0) && { limit: m.limit }),
  }
}

/** The terms of a draft that passed [[validateTerms]]. */
export const termsValue = (d: TermsDraft): PaymentTerms =>
  d.kind === 'Prepaid'
    ? PaymentTerms.PrepaidOnly
    : PaymentTerms.NetInvoice(Number(d.dueDays), {
        amount: Money.unsafe(parseAmount(d.limit) ?? 1),
        currency: d.currency,
      })
