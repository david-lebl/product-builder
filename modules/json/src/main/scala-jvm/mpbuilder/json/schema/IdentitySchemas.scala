package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.identity.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the public `identity` model. */
object IdentitySchemas:
  given Schema[SessionToken]   = stringOpaque("SessionToken")
  given Schema[OtpChallengeId] = stringOpaque("OtpChallengeId")
  given Schema[OtpCode]        = stringOpaque("OtpCode")

  given Schema[EmployeeRole]     = Schema.derived
  given Schema[Principal]        = Schema.derived
  given Schema[LoginIdentifier]  = Schema.derived
  given Schema[AuthMethod]       = Schema.derived
  given Schema[AuthSession]      = Schema.derived
  given Schema[OtpChallengeView] = Schema.derived
  given Schema[StaffMemberView]  = Schema.derived
  given Schema[CreateStaffCmd]   = Schema.derived
  given Schema[IdentityError]    = Schema.derived
