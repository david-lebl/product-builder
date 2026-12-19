package mpbuilder.identity

import mpbuilder.identity.core.*
import mpbuilder.shared.*
import mpbuilder.testkit.{ManualClock, OxSpec}
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration.*

class IdentityDomainSpec extends OxSpec:

  private val customerPrincipal = Principal.Customer(
    customerId = CustomerId.unsafe("cust-1"),
    displayName = NonEmptyString.unsafe("Jan Novák"),
    email = EmailAddress.unsafe("jan@printshoppro.cz")
  )

  private val employeePrincipal = Principal.Employee(
    employeeId = EmployeeId.unsafe("emp-1"),
    displayName = NonEmptyString.unsafe("Admin Operator"),
    email = EmailAddress.unsafe("admin@printshop.cz"),
    roles = Set(EmployeeRole.Admin, EmployeeRole.Operator)
  )

  private val suspendedPrincipal = Principal.Customer(
    customerId = CustomerId.unsafe("cust-susp"),
    displayName = NonEmptyString.unsafe("Karel Malý"),
    email = EmailAddress.unsafe("karel@suspendedco.cz")
  )

  private final class RecordingOtpDelivery(ref: AtomicReference[Map[OtpChallengeId, OtpCode]]) extends OtpDeliveryPort:
    override def sendOtp(
        challengeId: OtpChallengeId,
        principal: Principal,
        code: OtpCode,
        language: Language,
        ttl: FiniteDuration
    ): Unit =
      ref.update(_ + (challengeId -> code))
    def codeFor(challengeId: OtpChallengeId): Option[OtpCode] =
      ref.get().get(challengeId)

  private final case class Fixture(svc: IdentityService, bus: EventBus, delivery: RecordingOtpDelivery)

  private val t0 = java.time.Instant.parse("2026-04-01T10:00:00Z")

  /** Runs `f` against a fresh in-memory identity service with a controlled clock starting at `t0`. */
  private def withFixture[A](
      config: IdentityConfig =
        IdentityConfig(otpTtl = 5.minutes, otpMaxAttempts = 3, sessionTtl = 1.hour, guestSessionTtl = 30.days)
  )(f: (Fixture, ManualClock) => A): A =
    ManualClock.run(t0) { clock =>
      val bus      = EventBus.init()
      val delivery = new RecordingOtpDelivery(new AtomicReference(Map.empty[OtpChallengeId, OtpCode]))
      val credRef  = new AtomicReference(Map.empty[EmailAddress, PasswordCredential])
      val otpRef   = new AtomicReference(Map.empty[OtpChallengeId, OtpChallenge])
      val sessRef  = new AtomicReference(Map.empty[SessionToken, StoredSession])
      val counter  = new AtomicReference(0L)
      val creds    = new CredentialRepository:
        override def findByEmail(email: EmailAddress): Option[PasswordCredential] = credRef.get().get(email)
        override def save(credential: PasswordCredential): Unit                   =
          credRef.update(_ + (credential.email -> credential))
      val otps = new OtpRepository:
        override def findById(id: OtpChallengeId): Option[OtpChallenge] = otpRef.get().get(id)
        override def save(challenge: OtpChallenge): Unit                = otpRef.update(_ + (challenge.id -> challenge))
      val sessions = new SessionRepository:
        override def findByToken(token: SessionToken): Option[StoredSession] = sessRef.get().get(token)
        override def save(session: StoredSession): Unit                      = sessRef.update(_ + (session.token -> session))
        override def revoke(token: SessionToken): Unit                       =
          sessRef.update(_.updatedWith(token)(_.map(_.copy(revoked = true))))
        override def deleteEnded(now: Instant): Int =
          sessRef.modify { all =>
            val (ended, kept) = all.partition((_, s) => s.revoked || s.expiresAt.isBefore(now))
            (ended.size, kept)
          }
      val lookup = new CustomerAccountLookupPort:
        override def resolveCustomer(identifier: LoginIdentifier): Option[ResolvedAccount] =
          identifier match
            case LoginIdentifier.Email(e) if e == customerPrincipal.email =>
              Some(ResolvedAccount(customerPrincipal, isActive = true))
            case LoginIdentifier.CompanyRegNo(r) if r.value == "12345601" =>
              Some(ResolvedAccount(customerPrincipal, isActive = true))
            case LoginIdentifier.VatId(v) if v.value == "CZ12345601" =>
              Some(ResolvedAccount(customerPrincipal, isActive = true))
            case LoginIdentifier.Email(e) if e == suspendedPrincipal.email =>
              Some(
                ResolvedAccount(suspendedPrincipal, isActive = false, inactiveReason = Some("Account is Suspended"))
              )
            case _ => None
      val tokens = new TokenGenerator:
        private def next(): Long                            = counter.updateAndGet(n => n + 1L)
        override def generateSessionToken: SessionToken     = SessionToken.unsafe(s"tok-${next()}")
        override def generateGuestId: GuestId               = GuestId.unsafe(s"guest-${next()}")
        override def generateOtpChallengeId: OtpChallengeId = OtpChallengeId.unsafe(s"otp-${next()}")
        override def generateOtpCode: OtpCode =
          val n = next()
          OtpCode.unsafe(f"${(100000 + n) % 1000000}%06d")
        override def generateSalt: String = s"salt-${next()}"
      val svc = IdentityCoreLayers.make(creds, otps, sessions, lookup, delivery, tokens, bus, config)
      f(Fixture(svc, bus, delivery), clock)
    }

  "IdentityDomainSpec" - {
    "supports email+password login for both Customer and Employee principals, and validates/revokes sessions" in {
      withFixture() { (fx, _) =>
        val svc   = fx.svc
        val queue = autoClose(fx.bus.subscribe())
        svc
          .registerPasswordCredential(
            RegisterPasswordCmd(customerPrincipal, customerPrincipal.email, NonEmptyString.unsafe("secret123"))
          )
          .orDieAny
        svc
          .registerPasswordCredential(
            RegisterPasswordCmd(employeePrincipal, employeePrincipal.email, NonEmptyString.unsafe("empPass!"))
          )
          .orDieAny
        val badLogin  = svc.loginWithPassword(customerPrincipal.email, NonEmptyString.unsafe("wrong"))
        val custSess  = svc.loginWithPassword(customerPrincipal.email, NonEmptyString.unsafe("secret123")).orDieAny
        val empSess   = svc.loginWithPassword(employeePrincipal.email, NonEmptyString.unsafe("empPass!")).orDieAny
        val validated = svc.validateSession(custSess.token).orDieAny
        svc.logout(custSess.token)
        val revoked = svc.validateSession(custSess.token)
        val events  = queue.drain()
        val ev1     = events(0)
        val ev2     = events(1)
        val ev3     = events(2)
        assert(badLogin == Left(IdentityError.InvalidCredentials))
        assert(custSess.subject == SessionSubject.Authenticated(customerPrincipal, AuthMethod.Password))
        assert(empSess.principal == Some(employeePrincipal))
        assert(empSess.employee.map(_.employeeId) == Some(EmployeeId.unsafe("emp-1")))
        assert(validated.token == custSess.token)
        assert(revoked == Left(IdentityError.SessionNotFound))
        assert(ev1.isInstanceOf[UserLoggedIn])
        assert(ev2.isInstanceOf[UserLoggedIn])
        assert(ev3.isInstanceOf[UserLoggedOut])
      }
    }

    "supports agency OTP login by IČO / DIČ, rejects inactive accounts, and enforces single-use + attempt limits" in {
      withFixture() { (fx, clock) =>
        val svc          = fx.svc
        val delivery     = fx.delivery
        val suspendedRes = svc.requestCustomerOtp(LoginIdentifier.Email(suspendedPrincipal.email))
        val chIco        = svc.requestCustomerOtp(LoginIdentifier.CompanyRegNo(NonEmptyString.unsafe("12345601"))).orDieAny
        val codeOpt      = delivery.codeFor(chIco.challengeId)
        val wrongAttempt = svc.verifyOtp(chIco.challengeId, OtpCode.unsafe("000000"))
        val session      = svc.verifyOtp(chIco.challengeId, codeOpt.get).orDieAny
        val replay       = svc.verifyOtp(chIco.challengeId, codeOpt.get)
        // Second challenge via VAT ID (DIČ) to test expiry
        val chVat   = svc.requestCustomerOtp(LoginIdentifier.VatId(NonEmptyString.unsafe("CZ12345601"))).orDieAny
        val vatCode = delivery.codeFor(chVat.challengeId)
        clock.advance(6.minutes)
        val expired = svc.verifyOtp(chVat.challengeId, vatCode.get)
        assert(suspendedRes.isLeft)
        assert(chIco.maskedDestination == "ja***@printshoppro.cz")
        assert(wrongAttempt == Left(IdentityError.OtpInvalid(2)))
        assert(session.subject == SessionSubject.Authenticated(customerPrincipal, AuthMethod.Otp))
        assert(replay == Left(IdentityError.OtpAlreadyUsed(chIco.challengeId)))
        assert(expired == Left(IdentityError.OtpExpired(chVat.challengeId)))
      }
    }

    "session expires after configured TTL" in {
      withFixture() { (fx, clock) =>
        val svc = fx.svc
        svc
          .registerPasswordCredential(
            RegisterPasswordCmd(customerPrincipal, customerPrincipal.email, NonEmptyString.unsafe("pass123"))
          )
          .orDieAny
        val sess = svc.loginWithPassword(customerPrincipal.email, NonEmptyString.unsafe("pass123")).orDieAny
        clock.advance(2.hours)
        val res = svc.validateSession(sess.token)
        assert(res == Left(IdentityError.SessionExpired))
      }
    }

    "guest sessions get a fresh guest id each, outlive signed-in sessions, and log no login events" in {
      withFixture() { (fx, clock) =>
        val svc   = fx.svc
        val queue = autoClose(fx.bus.subscribe())
        val a     = svc.startGuestSession
        val b     = svc.startGuestSession
        clock.advance(29.days)
        val stillOk = svc.validateSession(a.token).orDieAny
        clock.advance(2.days)
        val expired = svc.validateSession(a.token)
        svc.logout(b.token)
        val loggedOut = svc.validateSession(b.token)
        val events    = queue.drain()
        assert(a.subject.isInstanceOf[SessionSubject.Guest])
        assert(a.subject != b.subject && a.token != b.token)
        assert(a.principal.isEmpty && a.customerId.isEmpty && a.employee.isEmpty)
        assert(a.expiresAt == t0.plusSeconds(30L * 24 * 3600))
        assert(stillOk.subject == a.subject)
        assert(expired == Left(IdentityError.SessionExpired))
        assert(loggedOut == Left(IdentityError.SessionNotFound))
        assert(events.isEmpty)
      }
    }
  }
