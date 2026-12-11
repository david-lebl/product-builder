package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.customers.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.json.JsonSupport.given

/** Codecs for the public `customers` model. */
object CustomerCodecs:
  given Codec[CustomerStatus]             = ConfiguredCodec.derived
  given Codec[CompanyProfile]             = ConfiguredCodec.derived
  given Codec[ContactPerson]              = ConfiguredCodec.derived
  given Codec[PaymentTerms]               = ConfiguredCodec.derived
  given Codec[CustomerActor]              = ConfiguredCodec.derived
  given Codec[CustomerAuditEntry]         = ConfiguredCodec.derived
  given Codec[AccountNote]                = ConfiguredCodec.derived
  given Codec[CustomerView]               = ConfiguredCodec.derived
  given Codec[CustomerFilter]             = ConfiguredCodec.derived
  given Codec[RegisterCustomerCmd]        = ConfiguredCodec.derived
  given Codec[UpdateCustomerProfileCmd]   = ConfiguredCodec.derived
  given Codec[UpdateCustomerAddressesCmd] = ConfiguredCodec.derived
  given Codec[CustomerIdentifier]         = ConfiguredCodec.derived
  given Codec[CustomerError]              = ConfiguredCodec.derived
  given Codec[RegisteredCompany]          = ConfiguredCodec.derived
  given Codec[CompanyLookupError]         = ConfiguredCodec.derived
