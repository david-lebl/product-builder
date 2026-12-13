package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.customers.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the public `customers` model. */
object CustomerSchemas:
  given Schema[CustomerStatus]             = Schema.derived
  given Schema[CompanyProfile]             = Schema.derived
  given Schema[ContactPerson]              = Schema.derived
  given Schema[PaymentTerms]               = Schema.derived
  given Schema[CustomerAuditEntry]         = Schema.derived
  given Schema[AccountNote]                = Schema.derived
  given Schema[CustomerView]               = Schema.derived
  given Schema[CustomerFilter]             = Schema.derived
  given Schema[RegisterCustomerCmd]        = Schema.derived
  given Schema[UpdateCustomerProfileCmd]   = Schema.derived
  given Schema[UpdateCustomerAddressesCmd] = Schema.derived
  given Schema[CustomerIdentifier]         = Schema.derived
  given Schema[CustomerError]              = Schema.derived
  given Schema[RegisteredCompany]          = Schema.derived
  given Schema[CompanyLookupError]         = Schema.derived
