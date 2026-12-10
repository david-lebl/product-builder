package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.customers.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given

/** JSON codecs for the public `customers` model. */
object CustomerCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given JsonValueCodec[CustomerActor]              = derived
  given JsonValueCodec[CustomerStatus]             = derived
  given JsonValueCodec[CompanyProfile]             = derived
  given JsonValueCodec[ContactPerson]              = derived
  given JsonValueCodec[PaymentTerms]               = derived
  given JsonValueCodec[CustomerAuditEntry]         = derived
  given JsonValueCodec[AccountNote]                = derived
  given JsonValueCodec[CustomerView]               = derived
  given JsonValueCodec[CustomerFilter]             = derived
  given JsonValueCodec[RegisterCustomerCmd]        = derived
  given JsonValueCodec[UpdateCustomerProfileCmd]   = derived
  given JsonValueCodec[UpdateCustomerAddressesCmd] = derived
  given JsonValueCodec[CustomerIdentifier]         = derived
  given JsonValueCodec[CustomerError]              = derived
  given JsonValueCodec[RegisteredCompany]          = derived
  given JsonValueCodec[CompanyLookupError]         = derived
