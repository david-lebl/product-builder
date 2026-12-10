package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.identity.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given

/** JSON codecs for the public `identity` model. */
object IdentityCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given JsonValueCodec[SessionSubject] = derived
  given JsonValueCodec[SessionToken]   = stringOpaque("SessionToken")(SessionToken(_))(_.value)
  given JsonValueCodec[OtpChallengeId] = stringOpaque("OtpChallengeId")(OtpChallengeId(_))(_.value)
  given JsonValueCodec[OtpCode]        = stringOpaque("OtpCode")(OtpCode(_))(_.value)

  given JsonValueCodec[EmployeeRole]     = derived
  given JsonValueCodec[Principal]        = derived
  given JsonValueCodec[LoginIdentifier]  = derived
  given JsonValueCodec[AuthMethod]       = derived
  given JsonValueCodec[AuthSession]      = derived
  given JsonValueCodec[OtpChallengeView] = derived
  given JsonValueCodec[StaffMemberView]  = derived
  given JsonValueCodec[CreateStaffCmd]   = derived
  given JsonValueCodec[IdentityError]    = derived
