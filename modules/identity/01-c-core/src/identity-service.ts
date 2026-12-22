import {
  type AsyncResult,
  Durations,
  type EmailAddress,
  type EmployeeId,
  type EventBus,
  err,
  Instant,
  type Language,
  type NonEmptyString,
  ok,
} from '@mpb/shared'
import {
  type AuthMethod,
  type AuthSession,
  type CreateStaffCmd,
  type EmployeePrincipal,
  type EmployeeRole,
  type IdentityError,
  LoginIdentifier,
  type OtpChallengeId,
  type OtpChallengeView,
  type OtpCode,
  type OtpRequested,
  Principal,
  type RegisterPasswordCmd,
  SessionSubject,
  type SessionToken,
  type StaffMemberView,
  type UserLoggedIn,
  type UserLoggedOut,
} from './model.ts'
import type {
  CustomerAccountLookupPort,
  IdentityRepositories,
  OtpChallenge,
  OtpDeliveryPort,
  PasswordCredential,
  StoredSession,
  TokenGenerator,
} from './ports.ts'
import { maskEmail, SecretHasher } from './secret-hasher.ts'

/** Public API of the identity context. */
export type IdentityService = {
  /** Starts an anonymous session for a new storefront visitor (fresh `GuestId`, guest TTL). */
  startGuestSession(): Promise<AuthSession>
  registerPasswordCredential(cmd: RegisterPasswordCmd): AsyncResult<void, IdentityError>
  loginWithPassword(email: EmailAddress, rawPassword: NonEmptyString): AsyncResult<AuthSession, IdentityError>
  /** `language` (of the message carrying the code) defaults to English. */
  requestCustomerOtp(identifier: LoginIdentifier, language?: Language): AsyncResult<OtpChallengeView, IdentityError>
  verifyOtp(challengeId: OtpChallengeId, code: OtpCode): AsyncResult<AuthSession, IdentityError>
  validateSession(token: SessionToken): AsyncResult<AuthSession, IdentityError>
  logout(token: SessionToken): Promise<void>
  /** Deletes expired and revoked sessions (every guest visit leaves one); returns how many. Run periodically. */
  purgeEndedSessions(): Promise<number>

  // Staff directory management
  /** Ordered by employee id. */
  listStaffMembers(): Promise<StaffMemberView[]>
  createStaffMember(cmd: CreateStaffCmd): AsyncResult<StaffMemberView, IdentityError>
  updateStaffRoles(employeeId: EmployeeId, roles: readonly EmployeeRole[]): AsyncResult<StaffMemberView, IdentityError>
  setStaffActive(employeeId: EmployeeId, isActive: boolean): AsyncResult<StaffMemberView, IdentityError>
  resetPassword(email: EmailAddress, newRawPassword: NonEmptyString): AsyncResult<void, IdentityError>
}

/** TTLs in ms. */
export type IdentityConfig = {
  readonly otpTtl: number
  readonly otpMaxAttempts: number
  readonly sessionTtl: number
  /** Guests keep their cart and drafts between visits, so their sessions live longer than signed-in ones. */
  readonly guestSessionTtl: number
}
export const defaultIdentityConfig: IdentityConfig = {
  otpTtl: Durations.minutes(5),
  otpMaxAttempts: 5,
  sessionTtl: Durations.hours(24),
  guestSessionTtl: Durations.days(30),
}

export type IdentityServiceDeps = IdentityRepositories & {
  readonly customerLookup: CustomerAccountLookupPort
  readonly otpDelivery: OtpDeliveryPort
  readonly tokens: TokenGenerator
  readonly eventBus: EventBus
  readonly config?: Partial<IdentityConfig> | undefined
}

type StaffCredential = PasswordCredential & { readonly principal: EmployeePrincipal }
const isStaff = (c: PasswordCredential): c is StaffCredential => c.principal._tag === 'Employee'

const staffView = ({ email, isActive, principal: p }: StaffCredential): StaffMemberView => ({
  employeeId: p.employeeId,
  displayName: p.displayName,
  email,
  roles: p.roles,
  isActive,
})

const publicSession = ({ token, subject, issuedAt, expiresAt }: StoredSession): AuthSession => ({
  token,
  subject,
  issuedAt,
  expiresAt,
})

export function createIdentityService(deps: IdentityServiceDeps): IdentityService {
  const { credentials, otps, sessions, customerLookup, otpDelivery, tokens, eventBus } = deps
  const config: IdentityConfig = { ...defaultIdentityConfig, ...deps.config }
  const publish = (event: OtpRequested | UserLoggedIn | UserLoggedOut) => eventBus.publish(event)

  const storeSession = async (subject: SessionSubject, now: Instant, ttl: number): Promise<AuthSession> => {
    const token = tokens.generateSessionToken()
    const session: StoredSession = { token, subject, issuedAt: now, expiresAt: Instant.plus(now, ttl), revoked: false }
    await sessions.save(session)
    return publicSession(session)
  }

  const issueSession = async (principal: Principal, method: AuthMethod, now: Instant): Promise<AuthSession> => {
    const session = await storeSession(SessionSubject.Authenticated(principal, method), now, config.sessionTtl)
    await publish({ _tag: 'UserLoggedIn', principal, method, occurredAt: now })
    return session
  }

  const registerPasswordCredential: IdentityService['registerPasswordCredential'] = async cmd => {
    if (await credentials.findByEmail(cmd.email)) return err({ _tag: 'CredentialAlreadyExists', email: cmd.email })
    const salt = tokens.generateSalt()
    const passwordHash = SecretHasher.hash(cmd.rawPassword, salt)
    await credentials.save({ email: cmd.email, passwordHash, salt, principal: cmd.principal, isActive: true })
    return ok()
  }

  const updateStaff = async (
    employeeId: EmployeeId,
    change: (credential: StaffCredential) => StaffCredential,
  ): AsyncResult<StaffMemberView, IdentityError> => {
    const all = await credentials.listAll()
    const found = all.filter(isStaff).find(c => c.principal.employeeId === employeeId)
    if (!found) return err({ _tag: 'StaffNotFound', employeeId })
    const updated = change(found)
    await credentials.save(updated)
    return ok(staffView(updated))
  }

  return {
    startGuestSession: () =>
      storeSession(SessionSubject.Guest(tokens.generateGuestId()), Instant.now(), config.guestSessionTtl),

    registerPasswordCredential,

    async loginWithPassword(email, rawPassword) {
      const now = Instant.now()
      const credential = await credentials.findByEmail(email)
      if (!credential) return err({ _tag: 'InvalidCredentials' })
      if (!credential.isActive) return err({ _tag: 'AccountNotActive', reason: 'Account is disabled' })
      if (!SecretHasher.verify(rawPassword, credential.salt, credential.passwordHash))
        return err({ _tag: 'InvalidCredentials' })
      return ok(await issueSession(credential.principal, 'Password', now))
    },

    async requestCustomerOtp(identifier, language = 'En') {
      const now = Instant.now()
      const account = await customerLookup.resolveCustomer(identifier)
      if (!account) return err({ _tag: 'AccountNotFound', identifier })
      if (!account.isActive)
        return err({ _tag: 'AccountNotActive', reason: account.inactiveReason ?? 'Account not active' })
      const { principal } = account
      const id = tokens.generateOtpChallengeId()
      const code = tokens.generateOtpCode()
      const salt = tokens.generateSalt()
      const challenge: OtpChallenge = {
        id,
        principal,
        codeHash: SecretHasher.hash(code, salt),
        salt,
        maskedDestination: maskEmail(principal.email),
        issuedAt: now,
        expiresAt: Instant.plus(now, config.otpTtl),
        attempts: 0,
        maxAttempts: config.otpMaxAttempts,
        consumed: false,
      }
      await otps.save(challenge)
      await otpDelivery.sendOtp(id, principal, code, language, config.otpTtl)
      await publish({ _tag: 'OtpRequested', challengeId: id, principal, occurredAt: now })
      const { maskedDestination, expiresAt } = challenge
      return ok({ challengeId: id, principal, maskedDestination, expiresAt })
    },

    async verifyOtp(challengeId, code) {
      const now = Instant.now()
      const challenge = await otps.findById(challengeId)
      if (!challenge) return err({ _tag: 'OtpChallengeNotFound', challengeId })
      if (challenge.consumed) return err({ _tag: 'OtpAlreadyUsed', challengeId })
      if (Instant.isAfter(now, challenge.expiresAt)) return err({ _tag: 'OtpExpired', challengeId })
      if (challenge.attempts >= challenge.maxAttempts) return err({ _tag: 'OtpTooManyAttempts', challengeId })
      if (SecretHasher.verify(code, challenge.salt, challenge.codeHash)) {
        await otps.save({ ...challenge, consumed: true })
        return ok(await issueSession(challenge.principal, 'Otp', now))
      }
      const attempts = challenge.attempts + 1
      await otps.save({ ...challenge, attempts })
      const remainingAttempts = Math.max(0, challenge.maxAttempts - attempts)
      return err(
        remainingAttempts === 0
          ? { _tag: 'OtpTooManyAttempts', challengeId }
          : { _tag: 'OtpInvalid', remainingAttempts },
      )
    },

    async validateSession(token) {
      const now = Instant.now()
      const session = await sessions.findByToken(token)
      if (!session || session.revoked) return err({ _tag: 'SessionNotFound' })
      if (Instant.isAfter(now, session.expiresAt)) return err({ _tag: 'SessionExpired' })
      return ok(publicSession(session))
    },

    async logout(token) {
      const occurredAt = Instant.now()
      const session = await sessions.findByToken(token)
      await sessions.revoke(token)
      if (session && !session.revoked && session.subject._tag === 'Authenticated')
        await publish({ _tag: 'UserLoggedOut', principal: session.subject.principal, occurredAt })
    },

    purgeEndedSessions: () => sessions.deleteEnded(Instant.now()),

    async listStaffMembers() {
      const staff = (await credentials.listAll()).filter(isStaff).map(staffView)
      return staff.sort((a, b) => (a.employeeId < b.employeeId ? -1 : a.employeeId > b.employeeId ? 1 : 0))
    },

    async createStaffMember({ employeeId, displayName, email, roles, initialPassword }) {
      const principal = Principal.Employee(employeeId, displayName, email, roles)
      const registered = await registerPasswordCredential({ principal, email, rawPassword: initialPassword })
      if (!registered.ok) return registered
      return ok({ employeeId, displayName, email, roles: principal.roles, isActive: true })
    },

    updateStaffRoles: (employeeId, roles) =>
      updateStaff(employeeId, c => ({ ...c, principal: { ...c.principal, roles: [...new Set(roles)] } })),

    setStaffActive: (employeeId, isActive) => updateStaff(employeeId, c => ({ ...c, isActive })),

    async resetPassword(email, newRawPassword) {
      const credential = await credentials.findByEmail(email)
      if (!credential) return err({ _tag: 'AccountNotFound', identifier: LoginIdentifier.Email(email) })
      const salt = tokens.generateSalt()
      await credentials.save({ ...credential, passwordHash: SecretHasher.hash(newRawPassword, salt), salt })
      return ok()
    },
  }
}
