package mpbuilder.identity.memory

import mpbuilder.identity.*
import mpbuilder.identity.core.*
import mpbuilder.shared.*
import kyo.*

import java.time.Instant

final class InMemoryCredentialRepository(ref: AtomicRef[Map[EmailAddress, PasswordCredential]])
    extends CredentialRepository:
  override def findByEmail(email: EmailAddress): Option[PasswordCredential] < Async = ref.get.map(_.get(email))
  override def listAll: List[PasswordCredential] < Async          = ref.get.map(_.values.toList.sortBy(_.email.value))
  override def save(credential: PasswordCredential): Unit < Async = ref.update(_ + (credential.email -> credential))

final class InMemoryOtpRepository(ref: AtomicRef[Map[OtpChallengeId, OtpChallenge]]) extends OtpRepository:
  override def findById(id: OtpChallengeId): Option[OtpChallenge] < Async = ref.get.map(_.get(id))
  override def save(challenge: OtpChallenge): Unit < Async                = ref.update(_ + (challenge.id -> challenge))

final class InMemorySessionRepository(ref: AtomicRef[Map[SessionToken, StoredSession]]) extends SessionRepository:
  override def findByToken(token: SessionToken): Option[StoredSession] < Async = ref.get.map(_.get(token))
  override def save(session: StoredSession): Unit < Async = ref.update(_ + (session.token -> session))
  override def revoke(token: SessionToken): Unit < Async  =
    ref.update(_.updatedWith(token)(_.map(_.copy(revoked = true))))
  override def deleteEnded(now: Instant): Int < Async =
    ref.modify { all =>
      val (ended, kept) = all.partition((_, s) => s.revoked || s.expiresAt.isBefore(now))
      (ended.size, kept)
    }

/** Deterministic, sequential tokens & OTP codes: predictable demo sessions, NEVER for a real deployment. */
final class SequentialTokenGenerator(seq: AtomicLong) extends TokenGenerator:
  override def generateSessionToken: SessionToken < Async =
    seq.incrementAndGet.map(n => SessionToken.unsafe(s"sess-token-$n"))
  override def generateGuestId: GuestId < Async =
    seq.incrementAndGet.map(n => GuestId.unsafe(s"guest-$n"))
  override def generateOtpChallengeId: OtpChallengeId < Async =
    seq.incrementAndGet.map(n => OtpChallengeId.unsafe(s"otp-ch-$n"))
  override def generateOtpCode: OtpCode < Async =
    seq.incrementAndGet.map(n => OtpCode.unsafe(f"${(123456 + n) % 900000 + 100000}%06d"))
  override def generateSalt: String < Async =
    seq.incrementAndGet.map(n => s"sample-salt-$n")

/** Remembers every sign-in code sent, so demo UIs & tests can read the 6-digit code of a challenge. */
final class InMemoryOtpInbox(ref: AtomicRef[Map[OtpChallengeId, OtpCode]]):

  def codeFor(challengeId: OtpChallengeId): Option[OtpCode] < Async =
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
      ): Unit < Async =
        ref.update(_ + (challengeId -> code)).andThen(delegate.sendOtp(challengeId, principal, code, language, ttl))

/** In-memory identity adapter: repositories, the demo OTP inbox and the `IdentityService` over them. */
object IdentityMemory:

  final case class Repositories(
      credentials: InMemoryCredentialRepository,
      otps: InMemoryOtpRepository,
      sessions: InMemorySessionRepository
  )

  def repositories: Repositories < Sync =
    for
      credentials <- AtomicRef.init(Map.empty[EmailAddress, PasswordCredential])
      otps        <- AtomicRef.init(Map.empty[OtpChallengeId, OtpChallenge])
      sessions    <- AtomicRef.init(Map.empty[SessionToken, StoredSession])
    yield Repositories(
      new InMemoryCredentialRepository(credentials),
      new InMemoryOtpRepository(otps),
      new InMemorySessionRepository(sessions)
    )

  def otpInbox: InMemoryOtpInbox < Sync =
    AtomicRef.init(Map.empty[OtpChallengeId, OtpCode]).map(new InMemoryOtpInbox(_))

  /** In-memory `IdentityService` with sequential demo tokens; customer accounts are resolved through `lookup` and
    * sign-in codes leave through `otpDelivery` (both cross-context ACLs supplied by the composition root).
    */
  def service(
      lookup: CustomerAccountLookupPort,
      otpDelivery: OtpDeliveryPort,
      eventBus: EventBus,
      config: IdentityConfig = IdentityConfig()
  ): IdentityService < Sync =
    for
      repos <- repositories
      seq   <- AtomicLong.init(1000L)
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
