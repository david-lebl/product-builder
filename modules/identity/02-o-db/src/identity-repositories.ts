import {
  type AuthMethod,
  type EmployeeRole,
  type OtpChallengeId,
  Principal,
  SessionSubject,
  type SessionToken,
} from '@mpb/identity-core'
import type {
  CredentialRepository,
  IdentityRepositories,
  OtpRepository,
  PasswordCredential,
  SessionRepository,
} from '@mpb/identity-core/ports'
import type { Database, Sql } from '@mpb/platform-db'
import { CustomerId, type EmailAddress, EmployeeId, GuestId, Instant, type NonEmptyString } from '@mpb/shared'

/** The `principal_*` column group snapshotted by every identity table. */
type PrincipalRow = {
  principal_kind: Principal['_tag']
  principal_ref: string
  principal_name: NonEmptyString
  principal_email: EmailAddress
  principal_roles: EmployeeRole[]
}

const principalColumns = (p: Principal): PrincipalRow => ({
  principal_kind: p._tag,
  principal_ref: p._tag === 'Customer' ? p.customerId : p.employeeId,
  principal_name: p.displayName,
  principal_email: p.email,
  principal_roles: p._tag === 'Customer' ? [] : [...p.roles].sort(),
})

const toPrincipal = (r: PrincipalRow): Principal =>
  r.principal_kind === 'Employee'
    ? Principal.Employee(EmployeeId.unsafe(r.principal_ref), r.principal_name, r.principal_email, r.principal_roles)
    : Principal.Customer(CustomerId.unsafe(r.principal_ref), r.principal_name, r.principal_email)

type CredentialRow = PrincipalRow & { email: EmailAddress; password_hash: string; salt: string; is_active: boolean }

type OtpRow = PrincipalRow & {
  id: OtpChallengeId
  code_hash: string
  salt: string
  masked_destination: string
  issued_at: Date
  expires_at: Date
  attempts: number
  max_attempts: number
  consumed: boolean
}

/** `subject_kind` / `subject_ref` identify the subject; guests have no principal columns and no method. */
type SessionRow = Omit<PrincipalRow, 'principal_kind' | 'principal_ref' | 'principal_name' | 'principal_email'> & {
  token: SessionToken
  subject_kind: 'Guest' | Principal['_tag']
  subject_ref: string
  principal_name: NonEmptyString | null
  principal_email: EmailAddress | null
  method: AuthMethod | null
  issued_at: Date
  expires_at: Date
  revoked: boolean
}

const subjectColumns = (s: SessionSubject) => {
  if (s._tag === 'Guest')
    return {
      subject_kind: s._tag,
      subject_ref: s.guestId,
      principal_name: null,
      principal_email: null,
      principal_roles: [],
      method: null,
    }
  const { principal_kind, principal_ref, ...principal } = principalColumns(s.principal)
  return { subject_kind: principal_kind, subject_ref: principal_ref, ...principal, method: s.method }
}

const toSubject = (r: SessionRow): SessionSubject =>
  r.subject_kind === 'Guest'
    ? SessionSubject.Guest(GuestId.unsafe(r.subject_ref))
    : SessionSubject.Authenticated(
        toPrincipal({
          principal_kind: r.subject_kind,
          principal_ref: r.subject_ref,
          principal_name: r.principal_name!,
          principal_email: r.principal_email!,
          principal_roles: r.principal_roles,
        }),
        r.method!,
      )

const toCredential = (r: CredentialRow): PasswordCredential => ({
  email: r.email,
  passwordHash: r.password_hash,
  salt: r.salt,
  principal: toPrincipal(r),
  isActive: r.is_active,
})

const selectCredential = (sql: Sql) => sql`
  SELECT email, password_hash, salt, principal_kind, principal_ref, principal_name, principal_email, principal_roles,
         is_active
  FROM identity.password_credentials`

const credentialRepository = (db: Database): CredentialRepository => ({
  async findByEmail(email) {
    const [row] = await db.run(sql => sql<CredentialRow[]>`${selectCredential(sql)} WHERE email = ${email}`)
    return row && toCredential(row)
  },
  listAll: async () =>
    (await db.run(sql => sql<CredentialRow[]>`${selectCredential(sql)} ORDER BY email COLLATE "C"`)).map(toCredential),
  async save(c) {
    const row = {
      password_hash: c.passwordHash,
      salt: c.salt,
      ...principalColumns(c.principal),
      is_active: c.isActive,
    }
    await db.run(
      sql => sql`
        INSERT INTO identity.password_credentials ${sql({ email: c.email, ...row })}
        ON CONFLICT (email) DO UPDATE SET ${sql(row)}, updated_at = now()`,
    )
  },
})

const otpRepository = (db: Database): OtpRepository => ({
  async findById(id) {
    const [row] = await db.run(
      sql => sql<OtpRow[]>`
        SELECT id, principal_kind, principal_ref, principal_name, principal_email, principal_roles, code_hash, salt,
               masked_destination, issued_at, expires_at, attempts, max_attempts, consumed
        FROM identity.otp_challenges WHERE id = ${id}`,
    )
    return (
      row && {
        id: row.id,
        principal: toPrincipal(row),
        codeHash: row.code_hash,
        salt: row.salt,
        maskedDestination: row.masked_destination,
        issuedAt: Instant.fromDate(row.issued_at),
        expiresAt: Instant.fromDate(row.expires_at),
        attempts: row.attempts,
        maxAttempts: row.max_attempts,
        consumed: row.consumed,
      }
    )
  },
  async save(o) {
    const row = {
      id: o.id,
      ...principalColumns(o.principal),
      code_hash: o.codeHash,
      salt: o.salt,
      masked_destination: o.maskedDestination,
      issued_at: o.issuedAt,
      expires_at: o.expiresAt,
      attempts: o.attempts,
      max_attempts: o.maxAttempts,
      consumed: o.consumed,
    }
    await db.run(
      sql => sql`
        INSERT INTO identity.otp_challenges ${sql(row)}
        ON CONFLICT (id) DO UPDATE SET ${sql(row, 'expires_at', 'attempts', 'consumed')}`,
    )
  },
})

const sessionRepository = (db: Database): SessionRepository => ({
  async findByToken(token) {
    const [row] = await db.run(
      sql => sql<SessionRow[]>`
        SELECT token, subject_kind, subject_ref, principal_name, principal_email, principal_roles, method, issued_at,
               expires_at, revoked
        FROM identity.sessions WHERE token = ${token}`,
    )
    return (
      row && {
        token: row.token,
        subject: toSubject(row),
        issuedAt: Instant.fromDate(row.issued_at),
        expiresAt: Instant.fromDate(row.expires_at),
        revoked: row.revoked,
      }
    )
  },
  async save(s) {
    const row = {
      token: s.token,
      ...subjectColumns(s.subject),
      issued_at: s.issuedAt,
      expires_at: s.expiresAt,
      revoked: s.revoked,
    }
    await db.run(
      sql => sql`
        INSERT INTO identity.sessions ${sql(row)}
        ON CONFLICT (token) DO UPDATE SET ${sql(row, 'expires_at', 'revoked')}`,
    )
  },
  async revoke(token) {
    await db.run(sql => sql`UPDATE identity.sessions SET revoked = TRUE WHERE token = ${token}`)
  },
  deleteEnded: async now =>
    (await db.run(sql => sql`DELETE FROM identity.sessions WHERE revoked OR expires_at < ${now}`)).count,
})

export const createPostgresIdentityRepositories = (db: Database): IdentityRepositories => ({
  credentials: credentialRepository(db),
  otps: otpRepository(db),
  sessions: sessionRepository(db),
})
