import {
  type Address,
  CustomerSegment,
  type CustomerTier,
  deepEqual,
  type EmployeeId,
  err,
  type Instant,
  Money,
  type NonEmptyString,
  ok,
  Result,
} from '@mpb/shared'
import { CzechBusinessIds } from './company-registry.ts'
import {
  CustomerActor,
  type CustomerAuditEntry,
  type CustomerError,
  type CustomerStatus,
  type CustomerView,
  PaymentTerms,
  type RegisterCustomerCmd,
  type UpdateCustomerAddressesCmd,
  type UpdateCustomerProfileCmd,
} from './model.ts'

/** The customer aggregate; its public read view has the same shape. */
export type Customer = CustomerView

const audited = (c: Customer, action: string, summary: string, actor: CustomerActor, at: Instant) => ({
  auditLog: [...c.auditLog, { action, summary, actor, occurredAt: at } satisfies CustomerAuditEntry],
})

/** A valid index into `addresses`, falling back to the first one. */
const normalizeDefaultIndex = (addresses: readonly Address[], index: number | undefined): number | undefined => {
  if (addresses.length === 0) return undefined
  return index !== undefined && index >= 0 && index < addresses.length ? index : 0
}

const normalizeCompany = (
  company: Customer['company'],
  billing: Address,
): Result<Customer['company'], CustomerError> =>
  company === undefined ? ok(undefined) : CzechBusinessIds.normalizeProfile(company, billing.countryCode)

const checkSegment = (
  segment: CustomerSegment,
  company: Customer['company'],
  additionalContacts: Customer['additionalContacts'] | undefined,
): Result<void, CustomerError> => {
  const isB2b = CustomerSegment.isB2b(segment)
  if (isB2b && !company) return err({ _tag: 'CompanyProfileRequired', segment })
  if (!isB2b && additionalContacts?.length) return err({ _tag: 'MultipleContactsNotAllowed', segment })
  return ok()
}

const unique = (tags: readonly string[]): string[] => [...new Set(tags)]
const sameTags = (a: readonly string[], b: readonly string[]) => deepEqual(unique(a).sort(), unique(b).sort())

const transition = (c: Customer, to: CustomerStatus) =>
  err<CustomerError>({ _tag: 'InvalidStatusTransition', id: c.id, from: c.status, to })

/** Leaves the active state: credit terms end and the reason is kept as a note. */
const close = (
  c: Customer,
  status: 'Suspended' | 'Deactivated',
  reason: NonEmptyString,
  by: EmployeeId | undefined,
  actor: CustomerActor,
  at: Instant,
): Customer => ({
  ...c,
  status,
  paymentTerms: PaymentTerms.PrepaidOnly,
  notes: [...c.notes, { text: reason, createdAt: at, authorId: by }],
  ...audited(c, status, `Account ${status.toLowerCase()}: ${reason}`, actor, at),
})

/** Lifecycle transitions, the B2B company-profile requirement and `NetInvoice` eligibility. */
export const Customer = {
  register(cmd: RegisterCustomerCmd, now: Instant): Result<Customer, CustomerError> {
    const valid = checkSegment(cmd.segment, cmd.company, cmd.additionalContacts)
    if (!valid.ok) return valid
    return Result.map(normalizeCompany(cmd.company, cmd.billingAddress), company => {
      const status: CustomerStatus = CustomerSegment.isB2b(cmd.segment) ? 'PendingApproval' : 'Active'
      return {
        id: cmd.id,
        segment: cmd.segment,
        status,
        tier: 'Standard',
        company,
        contact: cmd.contact,
        billingAddress: cmd.billingAddress,
        shippingAddresses: cmd.shippingAddresses,
        paymentTerms: PaymentTerms.PrepaidOnly,
        notes: [],
        tags: [],
        createdAt: now,
        additionalContacts: cmd.additionalContacts,
        defaultShippingIndex: normalizeDefaultIndex(cmd.shippingAddresses, cmd.defaultShippingIndex),
        auditLog: [
          {
            action: 'Registered',
            summary: `Account registered (${cmd.segment}, initial status ${status})`,
            actor: CustomerActor.System,
            occurredAt: now,
          },
        ],
      }
    })
  },

  approve(c: Customer, actor: CustomerActor, at: Instant): Result<Customer, CustomerError> {
    if (c.status !== 'PendingApproval' && c.status !== 'Suspended') return transition(c, 'Active')
    return ok({
      ...c,
      status: 'Active',
      ...audited(c, 'Approved', `Status changed from ${c.status} to Active`, actor, at),
    })
  },

  suspend: (
    c: Customer,
    reason: NonEmptyString,
    by: EmployeeId | undefined,
    actor: CustomerActor,
    at: Instant,
  ): Result<Customer, CustomerError> =>
    c.status === 'Active' ? ok(close(c, 'Suspended', reason, by, actor, at)) : transition(c, 'Suspended'),

  deactivate: (
    c: Customer,
    reason: NonEmptyString,
    by: EmployeeId | undefined,
    actor: CustomerActor,
    at: Instant,
  ): Result<Customer, CustomerError> =>
    c.status === 'Deactivated' ? transition(c, 'Deactivated') : ok(close(c, 'Deactivated', reason, by, actor, at)),

  addNote: (
    c: Customer,
    text: NonEmptyString,
    by: EmployeeId | undefined,
    actor: CustomerActor,
    at: Instant,
  ): Customer => ({
    ...c,
    notes: [...c.notes, { text, createdAt: at, authorId: by }],
    ...audited(c, 'NoteAdded', 'Internal note added', actor, at),
  }),

  updateProfile(c: Customer, cmd: UpdateCustomerProfileCmd, at: Instant): Result<Customer, CustomerError> {
    const valid = checkSegment(c.segment, cmd.company, cmd.additionalContacts)
    if (!valid.ok) return valid
    return Result.map(normalizeCompany(cmd.company, cmd.billingAddress), company => {
      const additionalContacts = cmd.additionalContacts ?? c.additionalContacts
      const shippingAddresses = cmd.shippingAddresses ?? c.shippingAddresses
      const defaultShippingIndex = normalizeDefaultIndex(
        shippingAddresses,
        cmd.defaultShippingIndex ?? c.defaultShippingIndex,
      )
      const changes = [
        !deepEqual(company, c.company) && 'company details',
        !deepEqual(cmd.contact, c.contact) && 'primary contact',
        !deepEqual(additionalContacts, c.additionalContacts) && `additional contacts (${additionalContacts.length})`,
        !deepEqual(cmd.billingAddress, c.billingAddress) && 'billing address',
        (!deepEqual(shippingAddresses, c.shippingAddresses) || defaultShippingIndex !== c.defaultShippingIndex) &&
          `delivery addresses (${shippingAddresses.length})`,
        !sameTags(cmd.tags, c.tags) && 'tags',
      ].filter(x => x !== false)
      const summary = changes.length ? `Updated ${changes.join(', ')}` : 'Profile saved (no field changes)'
      return {
        ...c,
        company,
        contact: cmd.contact,
        billingAddress: cmd.billingAddress,
        shippingAddresses,
        defaultShippingIndex,
        additionalContacts,
        tags: unique(cmd.tags),
        ...audited(c, 'ProfileUpdated', summary, cmd.actor, at),
      }
    })
  },

  updateAddresses: (c: Customer, cmd: UpdateCustomerAddressesCmd, at: Instant): Customer => ({
    ...c,
    billingAddress: cmd.billingAddress,
    shippingAddresses: cmd.shippingAddresses,
    defaultShippingIndex: normalizeDefaultIndex(cmd.shippingAddresses, cmd.defaultShippingIndex),
    ...audited(
      c,
      'AddressesUpdated',
      `Billing: ${cmd.billingAddress.street}, ${cmd.billingAddress.city}; ${cmd.shippingAddresses.length} delivery address(es)`,
      cmd.actor,
      at,
    ),
  }),

  withTier: (c: Customer, tier: CustomerTier, actor: CustomerActor, at: Instant): Customer =>
    tier === c.tier
      ? c
      : { ...c, tier, ...audited(c, 'TierChanged', `Tier changed from ${c.tier} to ${tier}`, actor, at) },

  withPaymentTerms(
    c: Customer,
    terms: PaymentTerms,
    actor: CustomerActor,
    at: Instant,
  ): Result<Customer, CustomerError> {
    const changed = (summary: string) =>
      ok({ ...c, paymentTerms: terms, ...audited(c, 'PaymentTermsChanged', summary, actor, at) })
    if (terms._tag === 'PrepaidOnly') return changed('Payment terms set to PrepaidOnly')
    const { dueDays, creditLimit } = terms
    const notEligible = (reason: string) => err<CustomerError>({ _tag: 'NetInvoiceNotEligible', id: c.id, reason })
    const invalid = (detail: string) => err<CustomerError>({ _tag: 'InvalidCreditTerms', detail })
    if (c.status !== 'Active') return notEligible(`Customer status is ${c.status} (must be Active)`)
    if (c.segment === 'Individual') return notEligible('Individual customers cannot use NetInvoice terms')
    if (dueDays <= 0 || dueDays > 90) return invalid(`dueDays must be between 1 and 90, got ${dueDays}`)
    if (!Money.isPositive(creditLimit.amount)) return invalid(`creditLimit must be positive, got ${creditLimit.amount}`)
    return changed(`Granted Net-${dueDays} invoice terms (limit ${creditLimit.amount} ${creditLimit.currency})`)
  },
}
