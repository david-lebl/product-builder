package mpbuilder.identity

import mpbuilder.shared.*
import kyo.*
import java.time.Instant

// ── Context-local Opaque Types ───────────────────────────────────────────────

opaque type SessionToken = String
object SessionToken:
  def apply(raw: String): Validation[String, SessionToken] =
    val t = raw.trim
    if t.nonEmpty then Validation.succeed(t)
    else Validation.fail("SessionToken must not be empty")
  def unsafe(raw: String): SessionToken         = raw
  extension (t: SessionToken) def value: String = t

opaque type OtpChallengeId = String
object OtpChallengeId:
  def apply(raw: String): Validation[String, OtpChallengeId] =
    val t = raw.trim
    if t.nonEmpty then Validation.succeed(t)
    else Validation.fail("OtpChallengeId must not be empty")
  def unsafe(raw: String): OtpChallengeId          = raw
  extension (id: OtpChallengeId) def value: String = id

opaque type OtpCode = String
object OtpCode:
  private val Digits6                                 = "^\\d{6}$".r
  def apply(raw: String): Validation[String, OtpCode] =
    val t = raw.trim
    if Digits6.matches(t) then Validation.succeed(t)
    else Validation.fail(s"OtpCode must be exactly 6 digits, got '$raw'")
  def unsafe(raw: String): OtpCode         = raw
  extension (c: OtpCode) def value: String = c

// ── Principals & Authentication Models ───────────────────────────────────────

enum EmployeeRole:
  case Operator, Prepress, Manager, Admin

/** Authenticated actor — designed from day one to support both customers and employees. */
enum Principal:
  case Customer(customerId: CustomerId, displayName: NonEmptyString, email: EmailAddress)
  case Employee(employeeId: EmployeeId, displayName: NonEmptyString, email: EmailAddress, roles: Set[EmployeeRole])

  def email: EmailAddress
  def displayName: NonEmptyString

  def customerIdOpt: Option[CustomerId] = this match
    case Customer(id, _, _) => Some(id)
    case _                  => None

  def employeeIdOpt: Option[EmployeeId] = this match
    case Employee(id, _, _, _) => Some(id)
    case _                     => None

/** Identifiers accepted for passwordless OTP login (matching FE Email / IČO / DIČ flow). */
enum LoginIdentifier:
  case Email(email: EmailAddress)
  case CompanyRegNo(registrationNumber: NonEmptyString)
  case VatId(vatId: NonEmptyString)

enum AuthMethod:
  case Password, Otp

/** Who a session acts for: an anonymous guest (storefront visitors before signing in) or a signed-in principal. */
enum SessionSubject derives CanEqual:
  case Guest(guestId: GuestId)
  case Authenticated(principal: Principal, method: AuthMethod)

/** A bearer session. Every storefront client holds one (guest until sign-in); staff only ever hold authenticated ones. */
final case class AuthSession(
    token: SessionToken,
    subject: SessionSubject,
    issuedAt: Instant,
    expiresAt: Instant
):
  def principal: Option[Principal] = subject match
    case SessionSubject.Authenticated(p, _) => Some(p)
    case SessionSubject.Guest(_)            => None

  def customerId: Option[CustomerId] = principal.flatMap(_.customerIdOpt)

  def displayName: Option[NonEmptyString] = principal.map(_.displayName)

  def employee: Option[Principal.Employee] = principal.collect { case e: Principal.Employee => e }

  /** The storefront shopper this session acts for; `None` for staff, who never own carts or drafts. */
  def shopper: Option[Shopper] = subject match
    case SessionSubject.Guest(id)                                      => Some(Shopper.Guest(id))
    case SessionSubject.Authenticated(Principal.Customer(id, _, _), _) => Some(Shopper.Customer(id))
    case SessionSubject.Authenticated(_: Principal.Employee, _)        => None

final case class OtpChallengeView(
    challengeId: OtpChallengeId,
    principal: Principal,
    maskedDestination: String,
    expiresAt: Instant
)

final case class RegisterPasswordCmd(
    principal: Principal,
    email: EmailAddress,
    rawPassword: NonEmptyString
)

final case class StaffMemberView(
    employeeId: EmployeeId,
    displayName: NonEmptyString,
    email: EmailAddress,
    roles: Set[EmployeeRole],
    isActive: Boolean
)

final case class CreateStaffCmd(
    employeeId: EmployeeId,
    displayName: NonEmptyString,
    email: EmailAddress,
    roles: Set[EmployeeRole],
    initialPassword: NonEmptyString
)

// ── Errors ───────────────────────────────────────────────────────────────────

enum IdentityError(val message: String):
  case InvalidCredentials               extends IdentityError("Invalid email or password")
  case AccountNotActive(reason: String) extends IdentityError(s"Account is not active: $reason")
  case AccountNotFound(identifier: LoginIdentifier)
      extends IdentityError(s"No account found for identifier $identifier")
  case CredentialAlreadyExists(email: EmailAddress)
      extends IdentityError(s"Credentials already exist for '${email.value}'")
  case StaffNotFound(employeeId: EmployeeId) extends IdentityError(s"Staff member '${employeeId.value}' not found")
  case OtpChallengeNotFound(challengeId: OtpChallengeId)
      extends IdentityError(s"OTP challenge '${challengeId.value}' not found")
  case OtpExpired(challengeId: OtpChallengeId)
      extends IdentityError(s"OTP challenge '${challengeId.value}' has expired")
  case OtpAlreadyUsed(challengeId: OtpChallengeId)
      extends IdentityError(s"OTP challenge '${challengeId.value}' has already been used")
  case OtpInvalid(remainingAttempts: Int)
      extends IdentityError(s"Invalid OTP code ($remainingAttempts attempts remaining)")
  case OtpTooManyAttempts(challengeId: OtpChallengeId)
      extends IdentityError(s"Too many failed OTP attempts for challenge '${challengeId.value}'")
  case SessionNotFound extends IdentityError("Session not found or has been revoked")
  case SessionExpired  extends IdentityError("Session has expired")

// ── Domain Events ────────────────────────────────────────────────────────────

final case class OtpRequested(
    challengeId: OtpChallengeId,
    principal: Principal,
    occurredAt: Instant
) extends DomainEvent

final case class UserLoggedIn(
    principal: Principal,
    method: AuthMethod,
    occurredAt: Instant
) extends DomainEvent

final case class UserLoggedOut(
    principal: Principal,
    occurredAt: Instant
) extends DomainEvent

// ── Public Inbound Port (Module API) ─────────────────────────────────────────

trait IdentityService:
  /** Starts an anonymous session for a new storefront visitor (fresh [[GuestId]], guest TTL). */
  def startGuestSession: AuthSession < Async
  def registerPasswordCredential(cmd: RegisterPasswordCmd): Unit < (Async & Abort[IdentityError])
  def loginWithPassword(email: EmailAddress, rawPassword: NonEmptyString): AuthSession < (Async & Abort[IdentityError])
  def requestCustomerOtp(
      identifier: LoginIdentifier,
      language: Language = Language.En
  ): OtpChallengeView < (Async & Abort[IdentityError])
  def verifyOtp(challengeId: OtpChallengeId, code: OtpCode): AuthSession < (Async & Abort[IdentityError])
  def validateSession(token: SessionToken): AuthSession < (Async & Abort[IdentityError])
  def logout(token: SessionToken): Unit < Async

  /** Deletes expired and revoked sessions (every guest visit leaves one); returns how many. Run periodically. */
  def purgeEndedSessions: Int < Async

  // ── Staff directory management ─────────────────────────────────────────────
  def listStaffMembers: List[StaffMemberView] < Async
  def createStaffMember(cmd: CreateStaffCmd): StaffMemberView < (Async & Abort[IdentityError])
  def updateStaffRoles(
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): StaffMemberView < (Async & Abort[IdentityError])
  def setStaffActive(employeeId: EmployeeId, isActive: Boolean): StaffMemberView < (Async & Abort[IdentityError])
  def resetPassword(email: EmailAddress, newRawPassword: NonEmptyString): Unit < (Async & Abort[IdentityError])
