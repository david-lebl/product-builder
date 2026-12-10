package mpbuilder.json.schema

import zio.schema.*
import mpbuilder.identity.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.shared.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the public `identity` model. */
object IdentitySchemas:
  given Schema[SessionToken]   = stringOpaque("SessionToken")(SessionToken(_))(_.value)
  given Schema[OtpChallengeId] = stringOpaque("OtpChallengeId")(OtpChallengeId(_))(_.value)
  given Schema[OtpCode]        = stringOpaque("OtpCode")(OtpCode(_))(_.value)

  given Schema[EmployeeRole]     = DeriveSchema.gen
  given Schema[Principal]        = DeriveSchema.gen
  given Schema[LoginIdentifier]  = DeriveSchema.gen
  given Schema[AuthMethod]       = DeriveSchema.gen
  given Schema[AuthSession]      = DeriveSchema.gen
  given Schema[OtpChallengeView] = DeriveSchema.gen
  given Schema[StaffMemberView]  = DeriveSchema.gen
  given Schema[CreateStaffCmd]   = DeriveSchema.gen
  given Schema[IdentityError]    = DeriveSchema.gen
