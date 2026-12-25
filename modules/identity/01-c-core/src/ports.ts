import type { EmailAddress, GuestId, Instant, Language } from '@mpb/shared'
import type { LoginIdentifier, OtpChallengeId, OtpCode, Principal, SessionSubject, SessionToken } from './model.ts'

export type PasswordCredential = {
  readonly email: EmailAddress
  readonly passwordHash: string
  readonly salt: string
  readonly principal: Principal
  readonly isActive: boolean
}

export type OtpChallenge = {
  readonly id: OtpChallengeId
  readonly principal: Principal
  readonly codeHash: string
  readonly salt: string
  readonly maskedDestination: string
  readonly issuedAt: Instant
  readonly expiresAt: Instant
  readonly attempts: number
  readonly maxAttempts: number
  readonly consumed: boolean
}

export type StoredSession = {
  readonly token: SessionToken
  readonly subject: SessionSubject
  readonly issuedAt: Instant
  readonly expiresAt: Instant
  readonly revoked: boolean
}

export type CredentialRepository = {
  findByEmail(email: EmailAddress): Promise<PasswordCredential | undefined>
  /** Ordered by e-mail. */
  listAll(): Promise<PasswordCredential[]>
  save(credential: PasswordCredential): Promise<void>
}

export type OtpRepository = {
  findById(id: OtpChallengeId): Promise<OtpChallenge | undefined>
  save(challenge: OtpChallenge): Promise<void>
}

export type SessionRepository = {
  findByToken(token: SessionToken): Promise<StoredSession | undefined>
  save(session: StoredSession): Promise<void>
  revoke(token: SessionToken): Promise<void>
  /** Deletes sessions that are revoked or expired before `now`; returns how many. */
  deleteEnded(now: Instant): Promise<number>
}

export type IdentityRepositories = {
  readonly credentials: CredentialRepository
  readonly otps: OtpRepository
  readonly sessions: SessionRepository
}

/** Source of session tokens, ids, codes and salts: sequential in demos, cryptographically random in production. */
export type TokenGenerator = {
  generateSessionToken(): SessionToken
  generateGuestId(): GuestId
  generateOtpChallengeId(): OtpChallengeId
  generateOtpCode(): OtpCode
  generateSalt(): string
}

export type OtpDeliveryPort = {
  /** `ttl`: how long the code stays valid, in ms. */
  sendOtp(
    challengeId: OtpChallengeId,
    principal: Principal,
    code: OtpCode,
    language: Language,
    ttl: number,
  ): Promise<void>
}

export type ResolvedAccount = {
  readonly principal: Principal
  readonly isActive: boolean
  readonly inactiveReason?: string | undefined
}

/** Resolves customer accounts by e-mail / IČO / DIČ without depending on `customers`. */
export type CustomerAccountLookupPort = {
  resolveCustomer(identifier: LoginIdentifier): Promise<ResolvedAccount | undefined>
}
