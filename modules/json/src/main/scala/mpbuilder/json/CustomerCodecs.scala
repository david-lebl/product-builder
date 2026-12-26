package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.customers.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.shared.*

/** Codecs for the public `customers` model. */
object CustomerCodecs:
  given JsonValueCodec[CustomerStatus]             = derived
  given JsonValueCodec[CompanyProfile]             = derived
  given JsonValueCodec[ContactPerson]              = derived
  given JsonValueCodec[PaymentTerms]               = derived
  given JsonValueCodec[CustomerActor]              = derived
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
