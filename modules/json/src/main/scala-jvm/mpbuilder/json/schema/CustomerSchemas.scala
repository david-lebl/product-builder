package mpbuilder.json.schema

import zio.schema.*
import mpbuilder.customers.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.shared.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the public `customers` model. */
object CustomerSchemas:
  given Schema[CustomerStatus]             = DeriveSchema.gen
  given Schema[CompanyProfile]             = DeriveSchema.gen
  given Schema[ContactPerson]              = DeriveSchema.gen
  given Schema[PaymentTerms]               = DeriveSchema.gen
  given Schema[CustomerAuditEntry]         = DeriveSchema.gen
  given Schema[AccountNote]                = DeriveSchema.gen
  given Schema[CustomerView]               = DeriveSchema.gen
  given Schema[CustomerFilter]             = DeriveSchema.gen
  given Schema[RegisterCustomerCmd]        = DeriveSchema.gen
  given Schema[UpdateCustomerProfileCmd]   = DeriveSchema.gen
  given Schema[UpdateCustomerAddressesCmd] = DeriveSchema.gen
  given Schema[CustomerIdentifier]         = DeriveSchema.gen
  given Schema[CustomerError]              = DeriveSchema.gen
  given Schema[RegisteredCompany]          = DeriveSchema.gen
  given Schema[CompanyLookupError]         = DeriveSchema.gen
