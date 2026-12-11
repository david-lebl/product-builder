package mpbuilder.identity.memory

import mpbuilder.identity.*
import mpbuilder.identity.core.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

import java.time.Instant

final class InMemoryCredentialRepository(ref: Ref[IO, Map[EmailAddress, PasswordCredential]])
    extends CredentialRepository:
  override def findByEmail(email: EmailAddress): IO[Option[PasswordCredential]] = ref.get.map(_.get(email))
  override def listAll: IO[List[PasswordCredential]]          = ref.get.map(_.values.toList.sortBy(_.email.value))
  override def save(credential: PasswordCredential): IO[Unit] = ref.update(_ + (credential.email -> credential))

final class InMemoryOtpRepository(ref: Ref[IO, Map[OtpChallengeId, OtpChallenge]]) extends OtpRepository:
  override def findById(id: OtpChallengeId): IO[Option[OtpChallenge]] = ref.get.map(_.get(id))
  override def save(challenge: OtpChallenge): IO[Unit]                = ref.update(_ + (challenge.id -> challenge))

final class InMemorySessionRepository(ref: Ref[IO, Map[SessionToken, StoredSession]]) extends SessionRepository:
  override def findByToken(token: SessionToken): IO[Option[StoredSession]] = ref.get.map(_.get(token))
  override def save(session: StoredSession): IO[Unit]                      = ref.update(_ + (session.token -> session))
  override def revoke(token: SessionToken): IO[Unit]                       =
    ref.update(_.updatedWith(token)(_.map(_.copy(revoked = true))))
  override def deleteEnded(now: Instant): IO[Int] =
    ref.modify { all =>
      val (ended, kept) = all.partition((_, s) => s.revoked || s.expiresAt.isBefore(now))
      (kept, ended.size)
    }

/** Deterministic, sequential tokens & OTP codes: predictable demo sessions, NEVER for a real deployment. */
final class SequentialTokenGenerator(seq: Ref[IO, Long]) extends TokenGenerator:
  override def generateSessionToken: IO[SessionToken] =
    seq.updateAndGet(_ + 1).map(n => SessionToken.unsafe(s"sess-token-$n"))
  override def generateGuestId: IO[GuestId] =
    seq.updateAndGet(_ + 1).map(n => GuestId.unsafe(s"guest-$n"))
  override def generateOtpChallengeId: IO[OtpChallengeId] =
    seq.updateAndGet(_ + 1).map(n => OtpChallengeId.unsafe(s"otp-ch-$n"))
  override def generateOtpCode: IO[OtpCode] =
    seq.updateAndGet(_ + 1).map(n => OtpCode.unsafe(f"${(123456 + n) % 900000 + 100000}%06d"))
  override def generateSalt: IO[String] =
    seq.updateAndGet(_ + 1).map(n => s"sample-salt-$n")

/** Remembers every sign-in code sent, so demo UIs & tests can read the 6-digit code of a challenge. */
final class InMemoryOtpInbox(ref: Ref[IO, Map[OtpChallengeId, OtpCode]]):

  def codeFor(challengeId: OtpChallengeId): IO[Option[OtpCode]] =
    ref.get.map(_.get(challengeId))

  /** OTP delivery recording each code in this inbox before forwarding it to `delegate` (e.g. the e-mail sender). */
  def recording(delegate: OtpDeliveryPort): OtpDeliveryPort =
    new OtpDeliveryPort:
      override def sendOtp(
          challengeId: OtpChallengeId,
          principal: Principal,
          code: OtpCode,
          language: Language,
          ttl: Duration
      ): IO[Unit] =
        ref
          .update(_ + (challengeId -> code))
          .flatMap(_ => delegate.sendOtp(challengeId, principal, code, language, ttl))

/** In-memory identity adapter: repositories, the demo OTP inbox and the `IdentityService` over them. */
object IdentityMemory:

  final case class Repositories(
      credentials: InMemoryCredentialRepository,
      otps: InMemoryOtpRepository,
      sessions: InMemorySessionRepository
  )

  def repositories: IO[Repositories] =
    for
      credentials <- IO.ref(Map.empty[EmailAddress, PasswordCredential])
      otps        <- IO.ref(Map.empty[OtpChallengeId, OtpChallenge])
      sessions    <- IO.ref(Map.empty[SessionToken, StoredSession])
    yield Repositories(
      new InMemoryCredentialRepository(credentials),
      new InMemoryOtpRepository(otps),
      new InMemorySessionRepository(sessions)
    )

  def otpInbox: IO[InMemoryOtpInbox] =
    IO.ref(Map.empty[OtpChallengeId, OtpCode]).map(new InMemoryOtpInbox(_))

  /** In-memory `IdentityService` with sequential demo tokens; customer accounts are resolved through `lookup` and
    * sign-in codes leave through `otpDelivery` (both cross-context ACLs supplied by the composition root).
    */
  def service(
      lookup: CustomerAccountLookupPort,
      otpDelivery: OtpDeliveryPort,
      eventBus: EventBus,
      config: IdentityConfig = IdentityConfig()
  ): IO[IdentityService] =
    for
      repos <- repositories
      seq   <- IO.ref[Long](1000L)
    yield IdentityCoreLayers.make(
      repos.credentials,
      repos.otps,
      repos.sessions,
      lookup,
      otpDelivery,
      new SequentialTokenGenerator(seq),
      eventBus,
      config
    )
