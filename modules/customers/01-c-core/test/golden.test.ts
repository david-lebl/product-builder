import { checkRoundTrip, golden } from '@mpb/golden'
import { describe, expect, it } from 'vitest'
import * as Customers from '../src/index.ts'

const types = {
  AccountNote: Customers.AccountNote,
  CompanyLookupError: Customers.CompanyLookupError,
  CompanyProfile: Customers.CompanyProfile,
  ContactPerson: Customers.ContactPerson,
  CustomerActor: Customers.CustomerActor,
  CustomerAuditEntry: Customers.CustomerAuditEntry,
  CustomerError: Customers.CustomerError,
  CustomerFilter: Customers.CustomerFilter,
  CustomerIdentifier: Customers.CustomerIdentifier,
  CustomerStatus: Customers.CustomerStatus,
  CustomerView: Customers.CustomerView,
  PaymentTerms: Customers.PaymentTerms,
  RegisterCustomerCmd: Customers.RegisterCustomerCmd,
  RegisteredCompany: Customers.RegisteredCompany,
  UpdateCustomerAddressesCmd: Customers.UpdateCustomerAddressesCmd,
  UpdateCustomerProfileCmd: Customers.UpdateCustomerProfileCmd,
}

describe('customers golden values', () => {
  it.each(Object.entries(types))('%s round-trips', (name, schema) => {
    expect(checkRoundTrip(`customers/${name}`, schema).mismatches).toEqual([])
  })
  it('error messages match', () => {
    for (const { value, message } of golden<{ value: Customers.CustomerError; message: string }[]>(
      'customers/CustomerError.messages',
    ))
      expect(Customers.CustomerError.message(value)).toBe(message)
    for (const { value, message } of golden<{ value: Customers.CompanyLookupError; message: string }[]>(
      'customers/CompanyLookupError.messages',
    ))
      expect(Customers.CompanyLookupError.message(value)).toBe(message)
  })
})
