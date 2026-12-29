package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.identity.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.shared.*

/** Codecs for the public `identity` model. */
object IdentityCodecs:
  given JsonValueCodec[SessionToken]   = stringOpaque("SessionToken")(SessionToken(_))(_.value)
  given JsonValueCodec[OtpChallengeId] = stringOpaque("OtpChallengeId")(OtpChallengeId(_))(_.value)
  given JsonValueCodec[OtpCode]        = stringOpaque("OtpCode")(OtpCode(_))(_.value)

  given JsonValueCodec[EmployeeRole]                               = derived
  given JsonValueCodec[Principal]                                  = derived
  given employeePrincipalCodec: JsonValueCodec[Principal.Employee] = derived
  given JsonValueCodec[LoginIdentifier]                            = derived
  given JsonValueCodec[AuthMethod]                                 = derived
  given JsonValueCodec[SessionSubject]                             = derived
  given JsonValueCodec[AuthSession]                                = derived
  given JsonValueCodec[OtpChallengeView]                           = derived
  given JsonValueCodec[StaffMemberView]                            = derived
  given JsonValueCodec[CreateStaffCmd]                             = derived
  given JsonValueCodec[IdentityError]                              = derived
