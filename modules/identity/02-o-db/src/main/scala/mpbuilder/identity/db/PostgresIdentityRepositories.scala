package mpbuilder.identity
package db

import core.*
import cats.effect.*
import cats.syntax.all.*
import mpbuilder.platform.db.*
import mpbuilder.platform.db.SharedColumns.*
import mpbuilder.shared.*
import skunk.*
import skunk.codec.all.*
import skunk.data.Completion
import skunk.implicits.*

import java.time.Instant

/** Row shapes & column codecs of the `identity` schema (column names are the snake_case field names). */
private[identity] object IdentityRows:

  val sessionToken: Codec[SessionToken]     = SqlColumns.text("SessionToken")(SessionToken(_))(_.value)
  val otpChallengeId: Codec[OtpChallengeId] = SqlColumns.text("OtpChallengeId")(OtpChallengeId(_))(_.value)
  val authMethod: Codec[AuthMethod]         = SqlColumns.enumName("AuthMethod", AuthMethod.values)

  /** The flattened `principal_*` column group shared by every identity table. */
  final case class PrincipalCols(
      kind: String,
      ref: String,
      name: NonEmptyString,
      email: EmailAddress,
      roles: List[String]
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
      case Principal.Customer(id, name, email)        => PrincipalCols("Customer", id.value, name, email, Nil)
      case Principal.Employee(id, name, email, roles) =>
        PrincipalCols("Employee", id.value, name, email, List.from(roles.toList.map(_.toString).sorted))

  final case class CredentialRow(
      email: EmailAddress,
      passwordHash: String,
      salt: String,
      principalKind: String,
      principalRef: String,
      principalName: NonEmptyString,
      principalEmail: EmailAddress,
      principalRoles: List[String],
      isActive: Boolean
  ):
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
      principalRoles: List[String],
      codeHash: String,
      salt: String,
      maskedDestination: String,
      issuedAt: Instant,
      expiresAt: Instant,
      attempts: Int,
      maxAttempts: Int,
      consumed: Boolean
  ):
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
      principalRoles: List[String],
      method: Option[AuthMethod],
      issuedAt: Instant,
      expiresAt: Instant,
      revoked: Boolean
  ):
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
        SessionRow(s.token, "Guest", id.value, None, None, Nil, None, s.issuedAt, s.expiresAt, s.revoked)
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

  val credentialRowCodec: Codec[CredentialRow] =
    (emailAddress *: text *: text *: text *: text *: nonEmptyString *: emailAddress *: SqlColumns.textList *: bool)
      .to[CredentialRow]

  val otpRowCodec: Codec[OtpRow] =
    (otpChallengeId *: text *: text *: nonEmptyString *: emailAddress *: SqlColumns.textList *:
      text *: text *: text *: instant *: instant *: int4 *: int4 *: bool).to[OtpRow]

  val sessionRowCodec: Codec[SessionRow] =
    (sessionToken *: text *: text *: nonEmptyString.opt *: emailAddress.opt *: SqlColumns.textList *:
      authMethod.opt *: instant *: instant *: bool).to[SessionRow]

import IdentityRows.*

private[identity] final class PostgresCredentialRepository(db: Database) extends CredentialRepository:

  private val findByEmailQuery: Query[EmailAddress, CredentialRow] =
    sql"""SELECT email, password_hash, salt, principal_kind, principal_ref, principal_name, principal_email,
                 principal_roles, is_active
          FROM identity.password_credentials
          WHERE email = $emailAddress""".query(credentialRowCodec)

  private val listAllQuery: Query[Void, CredentialRow] =
    sql"""SELECT email, password_hash, salt, principal_kind, principal_ref, principal_name, principal_email,
                 principal_roles, is_active
          FROM identity.password_credentials
          ORDER BY email""".query(credentialRowCodec)

  private val saveCmd: Command[CredentialRow] =
    sql"""INSERT INTO identity.password_credentials
            (email, password_hash, salt, principal_kind, principal_ref, principal_name, principal_email,
             principal_roles, is_active)
          VALUES ($credentialRowCodec)
          ON CONFLICT (email) DO UPDATE SET
            password_hash   = EXCLUDED.password_hash,
            salt            = EXCLUDED.salt,
            principal_kind  = EXCLUDED.principal_kind,
            principal_ref   = EXCLUDED.principal_ref,
            principal_name  = EXCLUDED.principal_name,
            principal_email = EXCLUDED.principal_email,
            principal_roles = EXCLUDED.principal_roles,
            is_active       = EXCLUDED.is_active,
            updated_at      = now()""".command

  override def findByEmail(email: EmailAddress): IO[Option[PasswordCredential]] =
    db.run(_.option(findByEmailQuery)(email)).map(_.map(_.toDomain))

  override def listAll: IO[List[PasswordCredential]] =
    db.run(_.execute(listAllQuery)).map(_.map(_.toDomain))

  override def save(c: PasswordCredential): IO[Unit] =
    val p   = PrincipalCols(c.principal)
    val row = CredentialRow(c.email, c.passwordHash, c.salt, p.kind, p.ref, p.name, p.email, p.roles, c.isActive)
    db.tx(_.execute(saveCmd)(row)).void

private[identity] final class PostgresOtpRepository(db: Database) extends OtpRepository:

  private val findByIdQuery: Query[OtpChallengeId, OtpRow] =
    sql"""SELECT id, principal_kind, principal_ref, principal_name, principal_email, principal_roles,
                 code_hash, salt, masked_destination, issued_at, expires_at, attempts, max_attempts, consumed
          FROM identity.otp_challenges WHERE id = $otpChallengeId""".query(otpRowCodec)

  private val saveCmd: Command[OtpRow] =
    sql"""INSERT INTO identity.otp_challenges
            (id, principal_kind, principal_ref, principal_name, principal_email, principal_roles,
             code_hash, salt, masked_destination, issued_at, expires_at, attempts, max_attempts, consumed)
          VALUES ($otpRowCodec)
          ON CONFLICT (id) DO UPDATE SET
            expires_at = EXCLUDED.expires_at,
            attempts   = EXCLUDED.attempts,
            consumed   = EXCLUDED.consumed""".command

  override def findById(id: OtpChallengeId): IO[Option[OtpChallenge]] =
    db.run(_.option(findByIdQuery)(id)).map(_.map(_.toDomain))

  override def save(ch: OtpChallenge): IO[Unit] =
    val p   = PrincipalCols(ch.principal)
    val row = OtpRow(
      ch.id,
      p.kind,
      p.ref,
      p.name,
      p.email,
      p.roles,
      ch.codeHash,
      ch.salt,
      ch.maskedDestination,
      ch.issuedAt,
      ch.expiresAt,
      ch.attempts,
      ch.maxAttempts,
      ch.consumed
    )
    db.tx(_.execute(saveCmd)(row)).void

private[identity] final class PostgresSessionRepository(db: Database) extends SessionRepository:

  private val findByTokenQuery: Query[SessionToken, SessionRow] =
    sql"""SELECT token, subject_kind, subject_ref, principal_name, principal_email, principal_roles,
                 method, issued_at, expires_at, revoked
          FROM identity.sessions WHERE token = $sessionToken""".query(sessionRowCodec)

  private val saveCmd: Command[SessionRow] =
    sql"""INSERT INTO identity.sessions
            (token, subject_kind, subject_ref, principal_name, principal_email, principal_roles,
             method, issued_at, expires_at, revoked)
          VALUES ($sessionRowCodec)
          ON CONFLICT (token) DO UPDATE SET
            expires_at = EXCLUDED.expires_at,
            revoked    = EXCLUDED.revoked""".command

  private val revokeCmd: Command[SessionToken] =
    sql"UPDATE identity.sessions SET revoked = TRUE WHERE token = $sessionToken".command

  private val deleteEndedCmd: Command[Instant] =
    sql"DELETE FROM identity.sessions WHERE revoked OR expires_at < $instant".command

  override def findByToken(token: SessionToken): IO[Option[StoredSession]] =
    db.run(_.option(findByTokenQuery)(token)).map(_.map(_.toDomain))

  override def save(s: StoredSession): IO[Unit] =
    db.tx(_.execute(saveCmd)(SessionRow(s))).void

  override def revoke(token: SessionToken): IO[Unit] =
    db.tx(_.execute(revokeCmd)(token)).void

  override def deleteEnded(now: Instant): IO[Int] =
    db.tx(_.execute(deleteEndedCmd)(now)).map {
      case Completion.Insert(n) => n
      case Completion.Update(n) => n
      case Completion.Delete(n) => n
      case _                    => 0
    }

/** PostgreSQL-backed identity repositories. */
private[identity] final case class IdentityRepositories(
    credentials: CredentialRepository,
    otps: OtpRepository,
    sessions: SessionRepository
)

/** Public entry point used by the composition root (`apps/server/prod`). */
object IdentityDb:
  val migrations: MigrationSet =
    MigrationSet.fromEmbedded("identity", EmbeddedMigrations.scripts, "V1__identity.sql")

  private[identity] def repositories(db: Database): IdentityRepositories =
    IdentityRepositories(
      new PostgresCredentialRepository(db),
      new PostgresOtpRepository(db),
      new PostgresSessionRepository(db)
    )
