package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.identity.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.json.JsonSupport.given

/** Codecs for the public `identity` model. */
object IdentityCodecs:
  given Codec[SessionToken]   = stringOpaque("SessionToken")(SessionToken(_))(_.value)
  given Codec[OtpChallengeId] = stringOpaque("OtpChallengeId")(OtpChallengeId(_))(_.value)
  given Codec[OtpCode]        = stringOpaque("OtpCode")(OtpCode(_))(_.value)

  given Codec[EmployeeRole]                               = ConfiguredCodec.derived
  given Codec[Principal]                                  = ConfiguredCodec.derived
  given employeePrincipalCodec: Codec[Principal.Employee] = ConfiguredCodec.derived
  given Codec[LoginIdentifier]                            = ConfiguredCodec.derived
  given Codec[AuthMethod]                                 = ConfiguredCodec.derived
  given Codec[SessionSubject]                             = ConfiguredCodec.derived
  given Codec[AuthSession]                                = ConfiguredCodec.derived
  given Codec[OtpChallengeView]                           = ConfiguredCodec.derived
  given Codec[StaffMemberView]                            = ConfiguredCodec.derived
  given Codec[CreateStaffCmd]                             = ConfiguredCodec.derived
  given Codec[IdentityError]                              = ConfiguredCodec.derived
