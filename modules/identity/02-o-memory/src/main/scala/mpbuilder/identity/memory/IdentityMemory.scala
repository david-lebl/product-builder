package mpbuilder.identity.memory

import mpbuilder.identity.*
import mpbuilder.identity.core.*
import mpbuilder.shared.*

import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration.FiniteDuration

final class InMemoryCredentialRepository(ref: AtomicReference[Map[EmailAddress, PasswordCredential]])
    extends CredentialRepository:
  override def findByEmail(email: EmailAddress): Option[PasswordCredential] = ref.get().get(email)
  override def listAll: List[PasswordCredential]                            = ref.get().values.toList.sortBy(_.email.value)
  override def save(credential: PasswordCredential): Unit                   = ref.update(_ + (credential.email -> credential))

final class InMemoryOtpRepository(ref: AtomicReference[Map[OtpChallengeId, OtpChallenge]]) extends OtpRepository:
  override def findById(id: OtpChallengeId): Option[OtpChallenge] = ref.get().get(id)
  override def save(challenge: OtpChallenge): Unit                = ref.update(_ + (challenge.id -> challenge))

final class InMemorySessionRepository(ref: AtomicReference[Map[SessionToken, StoredSession]]) extends SessionRepository:
  override def findByToken(token: SessionToken): Option[StoredSession] = ref.get().get(token)
  override def save(session: StoredSession): Unit                      = ref.update(_ + (session.token -> session))
  override def revoke(token: SessionToken): Unit                       =
    ref.update(_.updatedWith(token)(_.map(_.copy(revoked = true))))
  override def deleteEnded(now: Instant): Int =
    ref.modify { all =>
      val (ended, kept) = all.partition((_, s) => s.revoked || s.expiresAt.isBefore(now))
      (ended.size, kept)
    }

/** Deterministic, sequential tokens & OTP codes: predictable demo sessions, NEVER for a real deployment. */
final class SequentialTokenGenerator(seq: AtomicReference[Long]) extends TokenGenerator:
  private def next(): Long = seq.updateAndGet(n => n + 1L)

  override def generateSessionToken: SessionToken     = SessionToken.unsafe(s"sess-token-${next()}")
  override def generateGuestId: GuestId               = GuestId.unsafe(s"guest-${next()}")
  override def generateOtpChallengeId: OtpChallengeId = OtpChallengeId.unsafe(s"otp-ch-${next()}")
  override def generateOtpCode: OtpCode =
    val n = next()
    OtpCode.unsafe(f"${(123456 + n) % 900000 + 100000}%06d")
  override def generateSalt: String = s"sample-salt-${next()}"

/** Remembers every sign-in code sent, so demo UIs & tests can read the 6-digit code of a challenge. */
final class InMemoryOtpInbox(ref: AtomicReference[Map[OtpChallengeId, OtpCode]]):

  def codeFor(challengeId: OtpChallengeId): Option[OtpCode] =
    ref.get().get(challengeId)

  /** OTP delivery recording each code in this inbox before forwarding it to `delegate` (e.g. the e-mail sender). */
  def recording(delegate: OtpDeliveryPort): OtpDeliveryPort =
    new OtpDeliveryPort:
      override def sendOtp(
          challengeId: OtpChallengeId,
          principal: Principal,
          code: OtpCode,
          language: Language,
          ttl: FiniteDuration
      ): Unit =
        ref.update(_ + (challengeId -> code))
        delegate.sendOtp(challengeId, principal, code, language, ttl)

/** In-memory identity adapter: repositories, the demo OTP inbox and the `IdentityService` over them. */
object IdentityMemory:

  final case class Repositories(
      credentials: InMemoryCredentialRepository,
      otps: InMemoryOtpRepository,
      sessions: InMemorySessionRepository
  )

  def repositories: Repositories =
    Repositories(
      new InMemoryCredentialRepository(new AtomicReference(Map.empty[EmailAddress, PasswordCredential])),
      new InMemoryOtpRepository(new AtomicReference(Map.empty[OtpChallengeId, OtpChallenge])),
      new InMemorySessionRepository(new AtomicReference(Map.empty[SessionToken, StoredSession]))
    )

  def otpInbox: InMemoryOtpInbox =
    new InMemoryOtpInbox(new AtomicReference(Map.empty[OtpChallengeId, OtpCode]))

  /** In-memory `IdentityService` with sequential demo tokens; customer accounts are resolved through `lookup` and
    * sign-in codes leave through `otpDelivery` (both cross-context ACLs supplied by the composition root).
    */
  def service(
      lookup: CustomerAccountLookupPort,
      otpDelivery: OtpDeliveryPort,
      eventBus: EventBus,
      config: IdentityConfig = IdentityConfig()
  ): IdentityService =
    val repos = repositories
    IdentityCoreLayers.make(
      repos.credentials,
      repos.otps,
      repos.sessions,
      lookup,
      otpDelivery,
      new SequentialTokenGenerator(new AtomicReference(1000L)),
      eventBus,
      config
    )
