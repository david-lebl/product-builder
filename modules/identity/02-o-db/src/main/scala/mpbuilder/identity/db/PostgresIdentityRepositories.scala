package mpbuilder.identity
package db

import zio.prelude.Validation

import core.*
import com.augustnagro.magnum.*
import zio.*
import mpbuilder.platform.db.{Database, MigrationSet, SqlColumns}
import mpbuilder.platform.db.Frags
import mpbuilder.platform.db.Frags.++
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

/** Row shapes & column codecs of the `identity` schema (column names are the snake_case field names). */
private[identity] object IdentityRows:

  given DbCodec[SessionToken]   = SqlColumns.text("SessionToken")(SessionToken(_))(_.value)
  given DbCodec[OtpChallengeId] = SqlColumns.text("OtpChallengeId")(OtpChallengeId(_))(_.value)
  given DbCodec[AuthMethod]     = SqlColumns.enumName("AuthMethod", AuthMethod.values)

  /** The flattened `principal_*` column group shared by every identity table. */
  final case class PrincipalCols(
      kind: String,
      ref: String,
      name: NonEmptyString,
      email: EmailAddress,
      roles: Chunk[String]
  ):
    def toPrincipal: Principal = kind match
      case "Employee" =>
        Principal.Employee(
          SqlColumns.decoded("EmployeeId", EmployeeId(ref)),
          name,
          email,
          roles
            .map(r =>
              SqlColumns
                .decoded("EmployeeRole", Validation.fromOptionWith(r)(EmployeeRole.values.find(_.toString == r)))
            )
            .toSet
        )
      case _ => Principal.Customer(SqlColumns.decoded("CustomerId", CustomerId(ref)), name, email)

  object PrincipalCols:
    def apply(p: Principal): PrincipalCols = p match
      case Principal.Customer(id, name, email)        => PrincipalCols("Customer", id.value, name, email, Chunk.empty)
      case Principal.Employee(id, name, email, roles) =>
        PrincipalCols("Employee", id.value, name, email, Chunk.fromIterable(roles.toList.map(_.toString).sorted))

  final case class CredentialRow(
      email: EmailAddress,
      passwordHash: String,
      salt: String,
      principalKind: String,
      principalRef: String,
      principalName: NonEmptyString,
      principalEmail: EmailAddress,
      principalRoles: Chunk[String],
      isActive: Boolean
  ) derives DbCodec:
    def toDomain: PasswordCredential =
      PasswordCredential(
        email,
        passwordHash,
        salt,
        PrincipalCols(principalKind, principalRef, principalName, principalEmail, principalRoles).toPrincipal,
        isActive
      )

  final case class OtpRow(
      id: OtpChallengeId,
      principalKind: String,
      principalRef: String,
      principalName: NonEmptyString,
      principalEmail: EmailAddress,
      principalRoles: Chunk[String],
      codeHash: String,
      salt: String,
      maskedDestination: String,
      issuedAt: Instant,
      expiresAt: Instant,
      attempts: Int,
      maxAttempts: Int,
      consumed: Boolean
  ) derives DbCodec:
    def toDomain: OtpChallenge =
      OtpChallenge(
        id,
        PrincipalCols(principalKind, principalRef, principalName, principalEmail, principalRoles).toPrincipal,
        codeHash,
        salt,
        maskedDestination,
        issuedAt,
        expiresAt,
        attempts,
        maxAttempts,
        consumed
      )

  /** `subject_kind` / `subject_ref` identify the subject; guests have no principal columns and no method. */
  final case class SessionRow(
      token: SessionToken,
      subjectKind: String,
      subjectRef: String,
      principalName: Option[NonEmptyString],
      principalEmail: Option[EmailAddress],
      principalRoles: Chunk[String],
      method: Option[AuthMethod],
      issuedAt: Instant,
      expiresAt: Instant,
      revoked: Boolean
  ) derives DbCodec:
    def toDomain: StoredSession =
      val subject = (principalName, principalEmail, method) match
        case (Some(name), Some(email), Some(m)) =>
          SessionSubject.Authenticated(
            PrincipalCols(subjectKind, subjectRef, name, email, principalRoles).toPrincipal,
            m
          )
        case _ => SessionSubject.Guest(SqlColumns.decoded("GuestId", GuestId(subjectRef)))
      StoredSession(token, subject, issuedAt, expiresAt, revoked)

  object SessionRow:
    def apply(s: StoredSession): SessionRow = s.subject match
      case SessionSubject.Guest(id) =>
        SessionRow(s.token, "Guest", id.value, None, None, Chunk.empty, None, s.issuedAt, s.expiresAt, s.revoked)
      case SessionSubject.Authenticated(principal, m) =>
        val p = PrincipalCols(principal)
        SessionRow(
          s.token,
          p.kind,
          p.ref,
          Some(p.name),
          Some(p.email),
          p.roles,
          Some(m),
          s.issuedAt,
          s.expiresAt,
          s.revoked
        )

import IdentityRows.{given, *}

private[identity] final class PostgresCredentialRepository(db: Database) extends CredentialRepository:

  private def select =
    sql"""SELECT email, password_hash, salt, principal_kind, principal_ref, principal_name, principal_email,
                 principal_roles, is_active
          FROM identity.password_credentials"""

  override def findByEmail(email: EmailAddress): UIO[Option[PasswordCredential]] =
    db.run((select ++ sql" WHERE email = $email").query[CredentialRow].run().headOption.map(_.toDomain))

  override def listAll: UIO[List[PasswordCredential]] =
    db.run((select ++ sql" ORDER BY email").query[CredentialRow].run().toList.map(_.toDomain))

  override def save(c: PasswordCredential): UIO[Unit] =
    val p = PrincipalCols(c.principal)
    db.tx(
      sql"""INSERT INTO identity.password_credentials
              (email, password_hash, salt, principal_kind, principal_ref, principal_name, principal_email,
               principal_roles, is_active)
            VALUES (${c.email}, ${c.passwordHash}, ${c.salt}, ${p.kind}, ${p.ref}, ${p.name}, ${p.email},
                    ${p.roles}, ${c.isActive})
            ON CONFLICT (email) DO UPDATE SET
              password_hash   = EXCLUDED.password_hash,
              salt            = EXCLUDED.salt,
              principal_kind  = EXCLUDED.principal_kind,
              principal_ref   = EXCLUDED.principal_ref,
              principal_name  = EXCLUDED.principal_name,
              principal_email = EXCLUDED.principal_email,
              principal_roles = EXCLUDED.principal_roles,
              is_active       = EXCLUDED.is_active,
              updated_at      = now()""".update.run()
    ).unit

private[identity] final class PostgresOtpRepository(db: Database) extends OtpRepository:

  override def findById(id: OtpChallengeId): UIO[Option[OtpChallenge]] =
    db.run(
      sql"""SELECT id, principal_kind, principal_ref, principal_name, principal_email, principal_roles,
                   code_hash, salt, masked_destination, issued_at, expires_at, attempts, max_attempts, consumed
            FROM identity.otp_challenges WHERE id = $id""".query[OtpRow].run().headOption.map(_.toDomain)
    )

  override def save(ch: OtpChallenge): UIO[Unit] =
    val p = PrincipalCols(ch.principal)
    db.tx(
      sql"""INSERT INTO identity.otp_challenges
              (id, principal_kind, principal_ref, principal_name, principal_email, principal_roles,
               code_hash, salt, masked_destination, issued_at, expires_at, attempts, max_attempts, consumed)
            VALUES (${ch.id}, ${p.kind}, ${p.ref}, ${p.name}, ${p.email}, ${p.roles},
                    ${ch.codeHash}, ${ch.salt}, ${ch.maskedDestination}, ${ch.issuedAt}, ${ch.expiresAt},
                    ${ch.attempts}, ${ch.maxAttempts}, ${ch.consumed})
            ON CONFLICT (id) DO UPDATE SET
              expires_at = EXCLUDED.expires_at,
              attempts   = EXCLUDED.attempts,
              consumed   = EXCLUDED.consumed""".update.run()
    ).unit

private[identity] final class PostgresSessionRepository(db: Database) extends SessionRepository:

  override def findByToken(token: SessionToken): UIO[Option[StoredSession]] =
    db.run(
      sql"""SELECT token, subject_kind, subject_ref, principal_name, principal_email, principal_roles,
                   method, issued_at, expires_at, revoked
            FROM identity.sessions WHERE token = $token""".query[SessionRow].run().headOption.map(_.toDomain)
    )

  override def save(s: StoredSession): UIO[Unit] =
    val r = SessionRow(s)
    db.tx(
      sql"""INSERT INTO identity.sessions
              (token, subject_kind, subject_ref, principal_name, principal_email, principal_roles,
               method, issued_at, expires_at, revoked)
            VALUES (${r.token}, ${r.subjectKind}, ${r.subjectRef}, ${r.principalName}, ${r.principalEmail},
                    ${r.principalRoles}, ${r.method}, ${r.issuedAt}, ${r.expiresAt}, ${r.revoked})
            ON CONFLICT (token) DO UPDATE SET
              expires_at = EXCLUDED.expires_at,
              revoked    = EXCLUDED.revoked""".update.run()
    ).unit

  override def revoke(token: SessionToken): UIO[Unit] =
    db.tx(sql"UPDATE identity.sessions SET revoked = TRUE WHERE token = $token".update.run()).unit

  override def deleteEnded(now: Instant): UIO[Int] =
    db.tx(sql"DELETE FROM identity.sessions WHERE revoked OR expires_at < $now".update.run()).map(_.toInt)

/** PostgreSQL-backed identity repositories. */
private[identity] final case class IdentityRepositories(
    credentials: CredentialRepository,
    otps: OtpRepository,
    sessions: SessionRepository
)

/** Public entry point used by the composition root (`apps/server/prod`). */
object IdentityDb:
  val migrations: MigrationSet = MigrationSet("identity", "V1__identity.sql")

  private[identity] def repositories(db: Database): IdentityRepositories =
    IdentityRepositories(
      new PostgresCredentialRepository(db),
      new PostgresOtpRepository(db),
      new PostgresSessionRepository(db)
    )
