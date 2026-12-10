package mpbuilder.identity.memory

import mpbuilder.identity.*
import mpbuilder.identity.core.*
import mpbuilder.shared.*
import zio.*

import java.time.Instant

final class InMemoryCredentialRepository(ref: Ref[Map[EmailAddress, PasswordCredential]]) extends CredentialRepository:
  override def findByEmail(email: EmailAddress): UIO[Option[PasswordCredential]] = ref.get.map(_.get(email))
  override def listAll: UIO[List[PasswordCredential]]          = ref.get.map(_.values.toList.sortBy(_.email.value))
  override def save(credential: PasswordCredential): UIO[Unit] = ref.update(_ + (credential.email -> credential))

final class InMemoryOtpRepository(ref: Ref[Map[OtpChallengeId, OtpChallenge]]) extends OtpRepository:
  override def findById(id: OtpChallengeId): UIO[Option[OtpChallenge]] = ref.get.map(_.get(id))
  override def save(challenge: OtpChallenge): UIO[Unit]                = ref.update(_ + (challenge.id -> challenge))

final class InMemorySessionRepository(ref: Ref[Map[SessionToken, StoredSession]]) extends SessionRepository:
  override def findByToken(token: SessionToken): UIO[Option[StoredSession]] = ref.get.map(_.get(token))
  override def save(session: StoredSession): UIO[Unit]                      = ref.update(_ + (session.token -> session))
  override def revoke(token: SessionToken): UIO[Unit]                       =
    ref.update(_.updatedWith(token)(_.map(_.copy(revoked = true))))
  override def deleteEnded(now: Instant): UIO[Int] =
    ref.modify { all =>
      val (ended, kept) = all.partition((_, s) => s.revoked || s.expiresAt.isBefore(now))
      (ended.size, kept)
    }

/** Deterministic, sequential tokens & OTP codes: predictable demo sessions, NEVER for a real deployment. */
final class SequentialTokenGenerator(seq: Ref[Long]) extends TokenGenerator:
  override def generateSessionToken: UIO[SessionToken] =
    seq.updateAndGet(_ + 1).map(n => SessionToken.unsafe(s"sess-token-$n"))
  override def generateGuestId: UIO[GuestId] =
    seq.updateAndGet(_ + 1).map(n => GuestId.unsafe(s"guest-$n"))
  override def generateOtpChallengeId: UIO[OtpChallengeId] =
    seq.updateAndGet(_ + 1).map(n => OtpChallengeId.unsafe(s"otp-ch-$n"))
  override def generateOtpCode: UIO[OtpCode] =
    seq.updateAndGet(_ + 1).map(n => OtpCode.unsafe(f"${(123456 + n) % 900000 + 100000}%06d"))
  override def generateSalt: UIO[String] =
    seq.updateAndGet(_ + 1).map(n => s"sample-salt-$n")

/** Remembers every sign-in code sent, so demo UIs & tests can read the 6-digit code of a challenge. */
final class InMemoryOtpInbox(ref: Ref[Map[OtpChallengeId, OtpCode]]):

  def codeFor(challengeId: OtpChallengeId): UIO[Option[OtpCode]] =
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
      ): UIO[Unit] =
        ref.update(_ + (challengeId -> code)).zipRight(delegate.sendOtp(challengeId, principal, code, language, ttl))

/** In-memory identity adapter: repositories, the demo OTP inbox and the `IdentityService` over them. */
object IdentityMemory:

  final case class Repositories(
      credentials: InMemoryCredentialRepository,
      otps: InMemoryOtpRepository,
      sessions: InMemorySessionRepository
  )

  def repositories: UIO[Repositories] =
    for
      credentials <- Ref.make(Map.empty[EmailAddress, PasswordCredential])
      otps        <- Ref.make(Map.empty[OtpChallengeId, OtpChallenge])
      sessions    <- Ref.make(Map.empty[SessionToken, StoredSession])
    yield Repositories(
      new InMemoryCredentialRepository(credentials),
      new InMemoryOtpRepository(otps),
      new InMemorySessionRepository(sessions)
    )

  def otpInbox: UIO[InMemoryOtpInbox] =
    Ref.make(Map.empty[OtpChallengeId, OtpCode]).map(new InMemoryOtpInbox(_))

  /** In-memory `IdentityService` with sequential demo tokens; customer accounts are resolved through `lookup` and
    * sign-in codes leave through `otpDelivery` (both cross-context ACLs supplied by the composition root).
    */
  def service(
      lookup: CustomerAccountLookupPort,
      otpDelivery: OtpDeliveryPort,
      eventBus: EventBus,
      config: IdentityConfig = IdentityConfig()
  ): UIO[IdentityService] =
    for
      repos <- repositories
      seq   <- Ref.make(1000L)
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
