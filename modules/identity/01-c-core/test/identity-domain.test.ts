import {
  CustomerId,
  createEventBus,
  Durations,
  EmailAddress,
  EmployeeId,
  GuestId,
  Instant,
  NonEmptyString,
  Result,
} from '@mpb/shared'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  AuthSession,
  createIdentityService,
  LoginIdentifier,
  OtpChallengeId,
  OtpCode,
  Principal,
  SessionSubject,
  SessionToken,
} from '../src/index.ts'
import type { IdentityRepositories, OtpChallenge, PasswordCredential, StoredSession } from '../src/ports.ts'
import { maskEmail, SecretHasher } from '../src/secret-hasher.ts'

const text = NonEmptyString.unsafe
const customer = Principal.Customer(
  CustomerId.unsafe('cust-1'),
  text('Jan Novák'),
  EmailAddress.unsafe('jan@printshoppro.cz'),
)
const employee = Principal.Employee(
  EmployeeId.unsafe('emp-1'),
  text('Admin Operator'),
  EmailAddress.unsafe('admin@printshop.cz'),
  ['Admin', 'Operator'],
)
const suspended = Principal.Customer(
  CustomerId.unsafe('cust-susp'),
  text('Karel Malý'),
  EmailAddress.unsafe('karel@suspendedco.cz'),
)

const t0 = Instant.unsafe('2026-04-01T10:00:00Z')
const advance = (ms: number) => vi.setSystemTime(Date.now() + ms)

const repositoriesStub = (): IdentityRepositories => {
  const credentials = new Map<string, PasswordCredential>()
  const otps = new Map<string, OtpChallenge>()
  const sessions = new Map<string, StoredSession>()
  return {
    credentials: {
      findByEmail: async email => credentials.get(email),
      listAll: async () => [...credentials.values()],
      save: async c => void credentials.set(c.email, c),
    },
    otps: { findById: async id => otps.get(id), save: async o => void otps.set(o.id, o) },
    sessions: {
      findByToken: async token => sessions.get(token),
      save: async s => void sessions.set(s.token, s),
      revoke: async token => {
        const s = sessions.get(token)
        if (s) sessions.set(token, { ...s, revoked: true })
      },
      deleteEnded: async now => {
        const ended = [...sessions.values()].filter(s => s.revoked || s.expiresAt < now)
        for (const s of ended) sessions.delete(s.token)
        return ended.length
      },
    },
  }
}

const fixture = () => {
  const eventBus = createEventBus()
  const codes = new Map<string, OtpCode>()
  let n = 0
  const service = createIdentityService({
    ...repositoriesStub(),
    customerLookup: {
      resolveCustomer: async id => {
        if (id._tag === 'Email' && id.email === suspended.email)
          return { principal: suspended, isActive: false, inactiveReason: 'Account is Suspended' }
        const known =
          (id._tag === 'Email' && id.email === customer.email) ||
          (id._tag === 'CompanyRegNo' && id.registrationNumber === '12345601') ||
          (id._tag === 'VatId' && id.vatId === 'CZ12345601')
        return known ? { principal: customer, isActive: true } : undefined
      },
    },
    otpDelivery: { sendOtp: async (id, _, code) => void codes.set(id, code) },
    tokens: {
      generateSessionToken: () => SessionToken.unsafe(`tok-${++n}`),
      generateGuestId: () => GuestId.unsafe(`guest-${++n}`),
      generateOtpChallengeId: () => OtpChallengeId.unsafe(`otp-${++n}`),
      generateOtpCode: () => OtpCode.unsafe(String(100000 + ++n)),
      generateSalt: () => `salt-${++n}`,
    },
    eventBus,
    config: { otpMaxAttempts: 3, sessionTtl: Durations.hours(1) },
  })
  return { service, codes, events: eventBus.subscribe() }
}

const failure = (error: object) => ({ ok: false, error })

describe('identity service', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'], now: new Date(t0) })
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('signs customers and employees in by password, validates and revokes sessions', async () => {
    const { service, events } = fixture()
    const register = (principal: Principal, rawPassword: string) =>
      service.registerPasswordCredential({ principal, email: principal.email, rawPassword: text(rawPassword) })
    await register(customer, 'secret123')
    await register(employee, 'empPass!')
    expect(await register(customer, 'again')).toEqual(
      failure({ _tag: 'CredentialAlreadyExists', email: customer.email }),
    )
    expect(await service.loginWithPassword(customer.email, text('wrong'))).toEqual(
      failure({ _tag: 'InvalidCredentials' }),
    )
    const session = Result.orThrow(await service.loginWithPassword(customer.email, text('secret123')))
    const staff = Result.orThrow(await service.loginWithPassword(employee.email, text('empPass!')))
    expect(session.subject).toEqual(SessionSubject.Authenticated(customer, 'Password'))
    expect(AuthSession.principal(staff)).toEqual(employee)
    expect(AuthSession.employee(staff)?.employeeId).toBe('emp-1')
    expect(AuthSession.shopper(staff)).toBeUndefined()
    expect(AuthSession.shopper(session)).toEqual({ _tag: 'Customer', customerId: 'cust-1' })
    expect(await service.validateSession(session.token)).toEqual({ ok: true, value: session })
    await service.logout(session.token)
    expect(await service.validateSession(session.token)).toEqual(failure({ _tag: 'SessionNotFound' }))
    expect(events.drain().map(e => e._tag)).toEqual(['UserLoggedIn', 'UserLoggedIn', 'UserLoggedOut'])
  })

  it('signs agencies in by OTP via IČO / DIČ, rejects inactive accounts, enforces single use and expiry', async () => {
    const { service, codes } = fixture()
    expect(await service.requestCustomerOtp(LoginIdentifier.Email(suspended.email))).toEqual(
      failure({ _tag: 'AccountNotActive', reason: 'Account is Suspended' }),
    )
    const { challengeId, maskedDestination } = Result.orThrow(
      await service.requestCustomerOtp(LoginIdentifier.CompanyRegNo(text('12345601'))),
    )
    expect(maskedDestination).toBe('ja***@printshoppro.cz')
    const code = codes.get(challengeId)!
    expect(await service.verifyOtp(challengeId, OtpCode.unsafe('000000'))).toEqual(
      failure({ _tag: 'OtpInvalid', remainingAttempts: 2 }),
    )
    expect(Result.orThrow(await service.verifyOtp(challengeId, code)).subject).toEqual(
      SessionSubject.Authenticated(customer, 'Otp'),
    )
    expect(await service.verifyOtp(challengeId, code)).toEqual(failure({ _tag: 'OtpAlreadyUsed', challengeId }))

    const byVat = Result.orThrow(await service.requestCustomerOtp(LoginIdentifier.VatId(text('CZ12345601'))))
    advance(Durations.minutes(6))
    expect(await service.verifyOtp(byVat.challengeId, codes.get(byVat.challengeId)!)).toEqual(
      failure({ _tag: 'OtpExpired', challengeId: byVat.challengeId }),
    )
  })

  it('locks an OTP challenge after too many wrong codes', async () => {
    const { service, codes } = fixture()
    const { challengeId } = Result.orThrow(await service.requestCustomerOtp(LoginIdentifier.Email(customer.email)))
    const wrong = () => service.verifyOtp(challengeId, OtpCode.unsafe('000000'))
    await wrong()
    await wrong()
    const locked = failure({ _tag: 'OtpTooManyAttempts', challengeId })
    expect(await wrong()).toEqual(locked)
    expect(await service.verifyOtp(challengeId, codes.get(challengeId)!)).toEqual(locked)
  })

  it('sessions expire after the configured TTL', async () => {
    const { service } = fixture()
    await service.registerPasswordCredential({
      principal: customer,
      email: customer.email,
      rawPassword: text('pass123'),
    })
    const { token } = Result.orThrow(await service.loginWithPassword(customer.email, text('pass123')))
    advance(Durations.hours(2))
    expect(await service.validateSession(token)).toEqual(failure({ _tag: 'SessionExpired' }))
    expect(await service.purgeEndedSessions()).toBe(1)
  })

  it('guest sessions get a guest id each, outlive signed-in sessions and log no events', async () => {
    const { service, events } = fixture()
    const a = await service.startGuestSession()
    const b = await service.startGuestSession()
    expect(a.subject._tag).toBe('Guest')
    expect(a.subject).not.toEqual(b.subject)
    expect(a.token).not.toBe(b.token)
    expect([AuthSession.principal(a), AuthSession.customerId(a), AuthSession.employee(a)]).toEqual([
      undefined,
      undefined,
      undefined,
    ])
    expect(a.expiresAt).toBe(Instant.plus(t0, Durations.days(30)))
    advance(Durations.days(29))
    expect(await service.validateSession(a.token)).toMatchObject({ ok: true, value: { subject: a.subject } })
    advance(Durations.days(2))
    expect(await service.validateSession(a.token)).toEqual(failure({ _tag: 'SessionExpired' }))
    await service.logout(b.token)
    expect(await service.validateSession(b.token)).toEqual(failure({ _tag: 'SessionNotFound' }))
    expect(events.drain()).toEqual([])
  })

  it('manages the staff directory', async () => {
    const { service } = fixture()
    const { employeeId, displayName, email } = employee
    const cmd = { employeeId, displayName, email, roles: employee.roles, initialPassword: text('first') }
    const created = { employeeId, displayName, email, roles: employee.roles, isActive: true }
    expect(await service.createStaffMember(cmd)).toEqual({ ok: true, value: created })
    await service.registerPasswordCredential({ principal: customer, email: customer.email, rawPassword: text('x') })
    expect(await service.updateStaffRoles(employeeId, ['Prepress'])).toMatchObject({ value: { roles: ['Prepress'] } })
    await service.setStaffActive(employeeId, false)
    expect(await service.listStaffMembers()).toEqual([{ ...created, roles: ['Prepress'], isActive: false }])
    expect(await service.loginWithPassword(email, text('first'))).toEqual(
      failure({ _tag: 'AccountNotActive', reason: 'Account is disabled' }),
    )
    await service.setStaffActive(employeeId, true)
    await service.resetPassword(email, text('second'))
    expect(await service.loginWithPassword(email, text('first'))).toMatchObject({ ok: false })
    expect(await service.loginWithPassword(email, text('second'))).toMatchObject({ ok: true })
    const missing = EmployeeId.unsafe('emp-missing')
    expect(await service.setStaffActive(missing, true)).toEqual(failure({ _tag: 'StaffNotFound', employeeId: missing }))
  })
})

describe('secrets', () => {
  it('hashes as hex SHA-256 of "<salt>:<secret>" and verifies', () => {
    const hash = SecretHasher.hash('heslo', 'salt')
    expect(hash).toBe('27c1415b0458fc4c01e27d6695eb294da6ad1252002932d12e072f3339873a22')
    expect(SecretHasher.verify('heslo', 'salt', hash)).toBe(true)
    expect(SecretHasher.verify('Heslo', 'salt', hash)).toBe(false)
    expect(SecretHasher.verify('heslo', 'salt', '')).toBe(false)
  })
  it('masks e-mails', () => {
    expect(['jan@a.cz', 'ab@a.cz', '@a.cz'].map(e => maskEmail(EmailAddress.unsafe(e)))).toEqual([
      'ja***@a.cz',
      'a***@a.cz',
      '***',
    ])
  })
})
