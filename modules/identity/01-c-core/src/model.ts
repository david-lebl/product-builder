import {
  absurd,
  type Brand,
  CustomerId,
  EmailAddress,
  EmployeeId,
  err,
  GuestId,
  Instant,
  idType,
  list,
  NonEmptyString,
  ok,
  Shopper,
  stringType,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

export type SessionToken = Brand<string, 'SessionToken'>
export const SessionToken = idType<SessionToken>('SessionToken')

export type OtpChallengeId = Brand<string, 'OtpChallengeId'>
export const OtpChallengeId = idType<OtpChallengeId>('OtpChallengeId')

export type OtpCode = Brand<string, 'OtpCode'>
export const OtpCode = stringType<OtpCode>(raw => {
  const t = raw.trim()
  return /^[0-9]{6}$/.test(t) ? ok(t) : err(`OtpCode must be exactly 6 digits, got '${raw}'`)
})

export const EmployeeRole = z.enum(['Operator', 'Prepress', 'Manager', 'Admin'])
export type EmployeeRole = z.infer<typeof EmployeeRole>

const customerPrincipal = variant('Customer', {
  customerId: CustomerId,
  displayName: NonEmptyString,
  email: EmailAddress,
})
const employeePrincipal = variant('Employee', {
  employeeId: EmployeeId,
  displayName: NonEmptyString,
  email: EmailAddress,
  /** A set. */
  roles: list(EmployeeRole),
})
const principal = tagged(customerPrincipal, employeePrincipal)
/** An authenticated actor: a customer or an employee. */
export type Principal = z.infer<typeof principal>
export type CustomerPrincipal = z.infer<typeof customerPrincipal>
export type EmployeePrincipal = z.infer<typeof employeePrincipal>
export const Principal = Object.assign(principal, {
  Customer: (customerId: CustomerId, displayName: NonEmptyString, email: EmailAddress): CustomerPrincipal => ({
    _tag: 'Customer',
    customerId,
    displayName,
    email,
  }),
  Employee: (
    employeeId: EmployeeId,
    displayName: NonEmptyString,
    email: EmailAddress,
    roles: readonly EmployeeRole[],
  ): EmployeePrincipal => ({ _tag: 'Employee', employeeId, displayName, email, roles: [...new Set(roles)] }),
  customerIdOpt: (p: Principal): CustomerId | undefined => (p._tag === 'Customer' ? p.customerId : undefined),
  employeeIdOpt: (p: Principal): EmployeeId | undefined => (p._tag === 'Employee' ? p.employeeId : undefined),
})

const loginIdentifier = tagged(
  variant('Email', { email: EmailAddress }),
  variant('CompanyRegNo', { registrationNumber: NonEmptyString }),
  variant('VatId', { vatId: NonEmptyString }),
)
/** What a customer may type to sign in with a one-time code: e-mail, IČO or DIČ. */
export type LoginIdentifier = z.infer<typeof loginIdentifier>
export const LoginIdentifier = Object.assign(loginIdentifier, {
  Email: (email: EmailAddress): LoginIdentifier => ({ _tag: 'Email', email }),
  CompanyRegNo: (registrationNumber: NonEmptyString): LoginIdentifier => ({ _tag: 'CompanyRegNo', registrationNumber }),
  VatId: (vatId: NonEmptyString): LoginIdentifier => ({ _tag: 'VatId', vatId }),
  show: (i: LoginIdentifier): string => {
    switch (i._tag) {
      case 'Email':
        return `Email(${i.email})`
      case 'CompanyRegNo':
        return `CompanyRegNo(${i.registrationNumber})`
      case 'VatId':
        return `VatId(${i.vatId})`
      default:
        return absurd(i)
    }
  },
})

export const AuthMethod = z.enum(['Password', 'Otp'])
export type AuthMethod = z.infer<typeof AuthMethod>

const sessionSubject = tagged(
  variant('Guest', { guestId: GuestId }),
  variant('Authenticated', { principal: Principal, method: AuthMethod }),
)
/** Who a session acts for: an anonymous storefront guest or a signed-in principal. */
export type SessionSubject = z.infer<typeof sessionSubject>
export const SessionSubject = Object.assign(sessionSubject, {
  Guest: (guestId: GuestId): SessionSubject => ({ _tag: 'Guest', guestId }),
  Authenticated: (principal: Principal, method: AuthMethod): SessionSubject => ({
    _tag: 'Authenticated',
    principal,
    method,
  }),
})

const authSession = z.object({
  token: SessionToken,
  subject: SessionSubject,
  issuedAt: Instant,
  expiresAt: Instant,
})
/** A bearer session. Every storefront client holds one (guest until sign-in); staff only hold authenticated ones. */
export type AuthSession = z.infer<typeof authSession>
const principalOf = (s: AuthSession): Principal | undefined =>
  s.subject._tag === 'Authenticated' ? s.subject.principal : undefined
export const AuthSession = Object.assign(authSession, {
  principal: principalOf,
  customerId: (s: AuthSession): CustomerId | undefined => {
    const p = principalOf(s)
    return p && Principal.customerIdOpt(p)
  },
  displayName: (s: AuthSession): NonEmptyString | undefined => principalOf(s)?.displayName,
  employee: (s: AuthSession): EmployeePrincipal | undefined => {
    const p = principalOf(s)
    return p?._tag === 'Employee' ? p : undefined
  },
  /** The storefront shopper this session acts for; absent for staff, who never own carts or drafts. */
  shopper: (s: AuthSession): Shopper | undefined => {
    if (s.subject._tag === 'Guest') return Shopper.Guest(s.subject.guestId)
    const p = s.subject.principal
    return p._tag === 'Customer' ? Shopper.Customer(p.customerId) : undefined
  },
})

export const OtpChallengeView = z.object({
  challengeId: OtpChallengeId,
  principal: Principal,
  maskedDestination: z.string(),
  expiresAt: Instant,
})
export type OtpChallengeView = z.infer<typeof OtpChallengeView>

export type RegisterPasswordCmd = {
  readonly principal: Principal
  readonly email: EmailAddress
  readonly rawPassword: NonEmptyString
}

export const StaffMemberView = z.object({
  employeeId: EmployeeId,
  displayName: NonEmptyString,
  email: EmailAddress,
  roles: list(EmployeeRole),
  isActive: z.boolean(),
})
export type StaffMemberView = z.infer<typeof StaffMemberView>

export const CreateStaffCmd = z.object({
  employeeId: EmployeeId,
  displayName: NonEmptyString,
  email: EmailAddress,
  roles: list(EmployeeRole),
  initialPassword: NonEmptyString,
})
export type CreateStaffCmd = z.infer<typeof CreateStaffCmd>

const identityError = tagged(
  variant('InvalidCredentials'),
  variant('AccountNotActive', { reason: z.string() }),
  variant('AccountNotFound', { identifier: LoginIdentifier }),
  variant('CredentialAlreadyExists', { email: EmailAddress }),
  variant('StaffNotFound', { employeeId: EmployeeId }),
  variant('OtpChallengeNotFound', { challengeId: OtpChallengeId }),
  variant('OtpExpired', { challengeId: OtpChallengeId }),
  variant('OtpAlreadyUsed', { challengeId: OtpChallengeId }),
  variant('OtpInvalid', { remainingAttempts: z.int() }),
  variant('OtpTooManyAttempts', { challengeId: OtpChallengeId }),
  variant('SessionNotFound'),
  variant('SessionExpired'),
)
export type IdentityError = z.infer<typeof identityError>
export const IdentityError = Object.assign(identityError, {
  message: (e: IdentityError): string => {
    switch (e._tag) {
      case 'InvalidCredentials':
        return 'Invalid email or password'
      case 'AccountNotActive':
        return `Account is not active: ${e.reason}`
      case 'AccountNotFound':
        return `No account found for identifier ${LoginIdentifier.show(e.identifier)}`
      case 'CredentialAlreadyExists':
        return `Credentials already exist for '${e.email}'`
      case 'StaffNotFound':
        return `Staff member '${e.employeeId}' not found`
      case 'OtpChallengeNotFound':
        return `OTP challenge '${e.challengeId}' not found`
      case 'OtpExpired':
        return `OTP challenge '${e.challengeId}' has expired`
      case 'OtpAlreadyUsed':
        return `OTP challenge '${e.challengeId}' has already been used`
      case 'OtpInvalid':
        return `Invalid OTP code (${e.remainingAttempts} attempts remaining)`
      case 'OtpTooManyAttempts':
        return `Too many failed OTP attempts for challenge '${e.challengeId}'`
      case 'SessionNotFound':
        return 'Session not found or has been revoked'
      case 'SessionExpired':
        return 'Session has expired'
      default:
        return absurd(e)
    }
  },
})

// Domain events

export type OtpRequested = {
  readonly _tag: 'OtpRequested'
  readonly challengeId: OtpChallengeId
  readonly principal: Principal
  readonly occurredAt: Instant
}
export type UserLoggedIn = {
  readonly _tag: 'UserLoggedIn'
  readonly principal: Principal
  readonly method: AuthMethod
  readonly occurredAt: Instant
}
export type UserLoggedOut = {
  readonly _tag: 'UserLoggedOut'
  readonly principal: Principal
  readonly occurredAt: Instant
}
