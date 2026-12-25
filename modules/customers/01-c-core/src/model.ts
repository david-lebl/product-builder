import {
  Address,
  absurd,
  type Case,
  CustomerId,
  CustomerSegment,
  CustomerTier,
  EmailAddress,
  EmployeeId,
  Instant,
  list,
  NonEmptyString,
  Price,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

export const CustomerStatus = z.enum(['PendingApproval', 'Active', 'Suspended', 'Deactivated'])
export type CustomerStatus = z.infer<typeof CustomerStatus>

export const CompanyProfile = z.object({
  legalName: NonEmptyString,
  registrationNumber: NonEmptyString,
  vatId: NonEmptyString.optional(),
  contactPerson: NonEmptyString,
})
export type CompanyProfile = z.infer<typeof CompanyProfile>

export const ContactPerson = z.object({
  firstName: NonEmptyString,
  lastName: NonEmptyString,
  email: EmailAddress,
  phone: NonEmptyString.optional(),
  roleTitle: NonEmptyString.optional(),
})
export type ContactPerson = z.infer<typeof ContactPerson>

/** `NetInvoice` credit terms are allowed only for active business / agency customers. */
const paymentTerms = tagged(variant('PrepaidOnly'), variant('NetInvoice', { dueDays: z.int(), creditLimit: Price }))
export type PaymentTerms = z.infer<typeof paymentTerms>
export const PaymentTerms = Object.assign(paymentTerms, {
  PrepaidOnly: { _tag: 'PrepaidOnly' } as PaymentTerms,
  NetInvoice: (dueDays: number, creditLimit: Price): PaymentTerms => ({ _tag: 'NetInvoice', dueDays, creditLimit }),
})

const customerActor = tagged(
  variant('System'),
  variant('CustomerSelf', { customerId: CustomerId, name: NonEmptyString }),
  variant('Employee', { employeeId: EmployeeId, name: NonEmptyString.optional() }),
)
export type CustomerActor = z.infer<typeof customerActor>
export const CustomerActor = Object.assign(customerActor, {
  System: { _tag: 'System' } as CustomerActor,
  CustomerSelf: (customerId: CustomerId, name: NonEmptyString): CustomerActor => ({
    _tag: 'CustomerSelf',
    customerId,
    name,
  }),
  Employee: (employeeId: EmployeeId, name?: NonEmptyString): CustomerActor => ({ _tag: 'Employee', employeeId, name }),
})

export const CustomerAuditEntry = z.object({
  action: z.string(),
  summary: z.string(),
  actor: CustomerActor,
  occurredAt: Instant,
})
export type CustomerAuditEntry = z.infer<typeof CustomerAuditEntry>

export const AccountNote = z.object({
  text: NonEmptyString,
  createdAt: Instant,
  authorId: EmployeeId.optional(),
})
export type AccountNote = z.infer<typeof AccountNote>

const customerView = z.object({
  id: CustomerId,
  segment: CustomerSegment,
  status: CustomerStatus,
  tier: CustomerTier,
  company: CompanyProfile.optional(),
  contact: ContactPerson,
  billingAddress: Address,
  shippingAddresses: list(Address),
  paymentTerms: PaymentTerms,
  /** A set. */
  tags: list(z.string()),
  createdAt: Instant,
  notes: list(AccountNote),
  additionalContacts: list(ContactPerson),
  defaultShippingIndex: z.int().optional(),
  auditLog: list(CustomerAuditEntry),
})
/** A customer account. Holds no pricing rules (owned by `pricing`) and no credentials (owned by `identity`). */
export type CustomerView = z.infer<typeof customerView>
export const CustomerView = Object.assign(customerView, {
  defaultShippingAddress: (c: CustomerView): Address | undefined =>
    (c.defaultShippingIndex === undefined ? undefined : c.shippingAddresses[c.defaultShippingIndex]) ??
    c.shippingAddresses[0],
  /** An active company account: the customers that get B2B terms (higher artwork limits, agreements, …). */
  isActiveB2b: (c: CustomerView): boolean => c.status === 'Active' && CustomerSegment.isB2b(c.segment),
})

export const CustomerFilter = z.object({
  status: CustomerStatus.optional(),
  segment: CustomerSegment.optional(),
  tier: CustomerTier.optional(),
  query: z.string().optional(),
})
export type CustomerFilter = z.infer<typeof CustomerFilter>

export const RegisterCustomerCmd = z.object({
  id: CustomerId,
  segment: CustomerSegment,
  company: CompanyProfile.optional(),
  contact: ContactPerson,
  billingAddress: Address,
  additionalContacts: list(ContactPerson),
  shippingAddresses: list(Address),
  defaultShippingIndex: z.int().optional(),
})
export type RegisterCustomerCmd = z.infer<typeof RegisterCustomerCmd>

/** Absent `additionalContacts` / `shippingAddresses` / `defaultShippingIndex` keep the stored ones. */
export const UpdateCustomerProfileCmd = z.object({
  id: CustomerId,
  company: CompanyProfile.optional(),
  contact: ContactPerson,
  billingAddress: Address,
  tags: list(z.string()),
  additionalContacts: z.array(ContactPerson).optional(),
  shippingAddresses: z.array(Address).optional(),
  defaultShippingIndex: z.int().optional(),
  actor: CustomerActor.default(CustomerActor.System),
})
export type UpdateCustomerProfileCmd = z.infer<typeof UpdateCustomerProfileCmd>

export const UpdateCustomerAddressesCmd = z.object({
  id: CustomerId,
  billingAddress: Address,
  shippingAddresses: list(Address),
  defaultShippingIndex: z.int().optional(),
  actor: CustomerActor.default(CustomerActor.System),
})
export type UpdateCustomerAddressesCmd = z.infer<typeof UpdateCustomerAddressesCmd>

const customerIdentifier = tagged(
  variant('Email', { email: EmailAddress }),
  variant('CompanyRegNo', { registrationNumber: NonEmptyString }),
  variant('VatId', { vatId: NonEmptyString }),
)
export type CustomerIdentifier = z.infer<typeof customerIdentifier>
export const CustomerIdentifier = Object.assign(customerIdentifier, {
  Email: (email: EmailAddress): CustomerIdentifier => ({ _tag: 'Email', email }),
  CompanyRegNo: (registrationNumber: NonEmptyString): CustomerIdentifier => ({
    _tag: 'CompanyRegNo',
    registrationNumber,
  }),
  VatId: (vatId: NonEmptyString): CustomerIdentifier => ({ _tag: 'VatId', vatId }),
  show: (i: CustomerIdentifier): string => {
    switch (i._tag) {
      case 'Email':
        return `Email(${i.email})`
      case 'CompanyRegNo':
        return `CompanyRegNo(${i.registrationNumber})`
      case 'VatId':
        return `VatId(${i.vatId})`
      default:
        return absurd(i)
    }
  },
})

const customerError = tagged(
  variant('NotFound', { id: CustomerId }),
  variant('NotFoundByIdentifier', { identifier: CustomerIdentifier }),
  variant('EmailAlreadyRegistered', { email: EmailAddress }),
  variant('CustomerIdAlreadyExists', { id: CustomerId }),
  variant('CompanyProfileRequired', { segment: CustomerSegment }),
  variant('MultipleContactsNotAllowed', { segment: CustomerSegment }),
  variant('InvalidStatusTransition', { id: CustomerId, from: CustomerStatus, to: CustomerStatus }),
  variant('NetInvoiceNotEligible', { id: CustomerId, reason: z.string() }),
  variant('InvalidCreditTerms', { detail: z.string() }),
  variant('InvalidCompanyIdentifier', { detail: z.string() }),
)
export type CustomerError = z.infer<typeof customerError>
export const CustomerError = Object.assign(customerError, {
  message: (e: CustomerError): string => {
    switch (e._tag) {
      case 'NotFound':
        return `Customer '${e.id}' not found`
      case 'NotFoundByIdentifier':
        return `Customer not found for identifier ${CustomerIdentifier.show(e.identifier)}`
      case 'EmailAlreadyRegistered':
        return `Email '${e.email}' is already registered`
      case 'CustomerIdAlreadyExists':
        return `Customer ID '${e.id}' is already in use`
      case 'CompanyProfileRequired':
        return `Company profile is required for ${e.segment} customers`
      case 'MultipleContactsNotAllowed':
        return `Additional contact persons are only supported for Business and Agency accounts (got ${e.segment})`
      case 'InvalidStatusTransition':
        return `Cannot transition customer '${e.id}' from ${e.from} to ${e.to}`
      case 'NetInvoiceNotEligible':
        return `Customer '${e.id}' is not eligible for NetInvoice terms: ${e.reason}`
      case 'InvalidCreditTerms':
        return `Invalid credit terms: ${e.detail}`
      case 'InvalidCompanyIdentifier':
        return `Invalid company identifier: ${e.detail}`
      default:
        return absurd(e)
    }
  },
})

// Domain events

export type CustomerRegistered = {
  readonly _tag: 'CustomerRegistered'
  readonly customerId: CustomerId
  readonly segment: CustomerSegment
  readonly tier: CustomerTier
  readonly occurredAt: Instant
}
export type CustomerApproved = {
  readonly _tag: 'CustomerApproved'
  readonly customerId: CustomerId
  readonly occurredAt: Instant
}
export type CustomerTierChanged = {
  readonly _tag: 'CustomerTierChanged'
  readonly customerId: CustomerId
  readonly previousTier: CustomerTier
  readonly newTier: CustomerTier
  readonly occurredAt: Instant
}

export type CustomerNotFound = Case<CustomerError, 'NotFound'>
export type CustomerNotFoundByIdentifier = Case<CustomerError, 'NotFoundByIdentifier'>
