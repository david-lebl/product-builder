import { OtpChallengeId, OtpCode, Principal, SessionSubject, SessionToken } from '@mpb/identity-core'
import type { IdentityRepositories, OtpChallenge, PasswordCredential, StoredSession } from '@mpb/identity-core/ports'
import { createMemoryIdentityRepositories } from '@mpb/identity-memory'
import { testDatabase } from '@mpb/platform-db/testing'
import { CustomerId, Durations, EmailAddress, EmployeeId, GuestId, Instant, NonEmptyString } from '@mpb/shared'
import { afterEach, describe, expect, it } from 'vitest'
import { createPostgresIdentityRepositories, createSecureTokenGenerator, identityMigrations } from '../src/index.ts'

const now = Instant.unsafe('2026-01-10T10:00:00Z')
const inAnHour = Instant.plus(now, Durations.hours(1))
const employee = Principal.Employee(
  EmployeeId.unsafe('emp-9'),
  NonEmptyString.unsafe('Contract Tester'),
  EmailAddress.unsafe('tester@printshop.cz'),
  ['Admin', 'Prepress'],
)
const customer = Principal.Customer(
  CustomerId.unsafe('cust-1'),
  NonEmptyString.unsafe('Jan'),
  EmailAddress.unsafe('jan@example.cz'),
)

const closers: (() => Promise<void>)[] = []
afterEach(async () => {
  for (const close of closers.splice(0)) await close()
})
const postgres = async () => {
  const { db, close } = await testDatabase([identityMigrations])
  closers.push(close)
  return createPostgresIdentityRepositories(db)
}
const adapters: [string, () => Promise<IdentityRepositories>][] = [
  ['in-memory', async () => createMemoryIdentityRepositories()],
  ['postgres', postgres],
]

describe.each(adapters)('identity repository contract: %s', (_, fresh) => {
  it('credentials: save, find by e-mail, update in place, list', async () => {
    const { credentials } = await fresh()
    const credential: PasswordCredential = {
      email: employee.email,
      passwordHash: 'hash',
      salt: 'salt',
      principal: employee,
      isActive: true,
    }
    await credentials.save(credential)
    await credentials.save({ ...credential, email: customer.email, principal: customer })
    expect(await credentials.findByEmail(employee.email)).toEqual(credential)
    const updated = { ...credential, isActive: false, passwordHash: 'hash-2' }
    await credentials.save(updated)
    expect(await credentials.findByEmail(employee.email)).toEqual(updated)
    expect((await credentials.listAll()).map(c => c.email)).toEqual(['jan@example.cz', 'tester@printshop.cz'])
    expect(await credentials.findByEmail(EmailAddress.unsafe('nobody@example.cz'))).toBeUndefined()
  })

  it('OTP challenges: save, find, update attempts', async () => {
    const { otps } = await fresh()
    const challenge: OtpChallenge = {
      id: OtpChallengeId.unsafe('otp-1'),
      principal: customer,
      codeHash: 'codehash',
      salt: 'salt',
      maskedDestination: 'ja***@example.cz',
      issuedAt: now,
      expiresAt: Instant.plus(now, Durations.minutes(5)),
      attempts: 0,
      maxAttempts: 5,
      consumed: false,
    }
    await otps.save(challenge)
    await otps.save({ ...challenge, attempts: 2 })
    expect(await otps.findById(challenge.id)).toEqual({ ...challenge, attempts: 2 })
  })

  const session = (token: string, subject: SessionSubject, expiresAt: Instant): StoredSession => ({
    token: SessionToken.unsafe(token),
    subject,
    issuedAt: Instant.plus(now, -Durations.hours(2)),
    expiresAt,
    revoked: false,
  })

  it('sessions: save, find, revoke (authenticated and guest subjects)', async () => {
    const { sessions } = await fresh()
    const signedIn = session('tok-1', SessionSubject.Authenticated(employee, 'Password'), inAnHour)
    const guest = session('tok-2', SessionSubject.Guest(GuestId.unsafe('guest-1')), inAnHour)
    await sessions.save(signedIn)
    await sessions.save(guest)
    expect(await sessions.findByToken(signedIn.token)).toEqual(signedIn)
    expect(await sessions.findByToken(guest.token)).toEqual(guest)
    await sessions.revoke(signedIn.token)
    expect((await sessions.findByToken(signedIn.token))?.revoked).toBe(true)
    await sessions.revoke(SessionToken.unsafe('missing'))
  })

  it('sessions: deleteEnded removes revoked and expired sessions only', async () => {
    const { sessions } = await fresh()
    const guest = (token: string, expiresAt: Instant) =>
      session(token, SessionSubject.Guest(GuestId.unsafe(token)), expiresAt)
    await sessions.save(guest('live', inAnHour))
    await sessions.save(guest('expired', Instant.plus(now, -Durations.seconds(1))))
    await sessions.save(guest('revoked', inAnHour))
    await sessions.revoke(SessionToken.unsafe('revoked'))
    expect(await sessions.deleteEnded(now)).toBe(2)
    expect(await sessions.findByToken(SessionToken.unsafe('live'))).toBeDefined()
    expect(await sessions.findByToken(SessionToken.unsafe('expired'))).toBeUndefined()
    expect(await sessions.findByToken(SessionToken.unsafe('revoked'))).toBeUndefined()
  })
})

describe('secure token generator', () => {
  it('draws unguessable, well-formed values', () => {
    const tokens = createSecureTokenGenerator()
    expect(tokens.generateSessionToken()).toMatch(/^[\w-]{43}$/)
    expect(tokens.generateSessionToken()).not.toBe(tokens.generateSessionToken())
    expect(tokens.generateGuestId()).toMatch(/^guest-[0-9a-f-]{36}$/)
    expect(tokens.generateOtpChallengeId()).toMatch(/^otp-[0-9a-f-]{36}$/)
    expect(OtpCode.of(tokens.generateOtpCode()).ok).toBe(true)
    expect(tokens.generateSalt()).toMatch(/^[0-9a-f]{32}$/)
  })
})
