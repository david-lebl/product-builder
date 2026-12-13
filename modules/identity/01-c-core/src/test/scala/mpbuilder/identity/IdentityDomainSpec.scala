package mpbuilder.identity

import mpbuilder.identity.core.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*
import java.time.Instant

class IdentityDomainSpec extends CESpec:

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

  private final class RecordingOtpDelivery(ref: Ref[IO, Map[OtpChallengeId, OtpCode]]) extends OtpDeliveryPort:
    override def sendOtp(
        challengeId: OtpChallengeId,
        principal: Principal,
        code: OtpCode,
        language: Language,
        ttl: Duration
    ): IO[Unit] =
      ref.update(_ + (challengeId -> code))
    def codeFor(challengeId: OtpChallengeId): IO[Option[OtpCode]] =
      ref.get.map(_.get(challengeId))

  private final case class Fixture(svc: IdentityService, bus: EventBus, delivery: RecordingOtpDelivery)

  private val t0 = java.time.Instant.parse("2026-04-01T10:00:00Z")

  /** Runs `f` against a fresh in-memory identity service with a controlled clock starting at `t0`. */
  private def withFixture(
      config: IdentityConfig =
        IdentityConfig(otpTtl = 5.minutes, otpMaxAttempts = 3, sessionTtl = 1.hour, guestSessionTtl = 30.days)
  )(f: (Fixture, ManualClock) => Any): IO[Unit] =
    ManualClock.run(t0) { clock =>
      for
        bus      <- EventBus.init
        delivery <- IO.ref(Map.empty[OtpChallengeId, OtpCode]).map(new RecordingOtpDelivery(_))
        credRef  <- IO.ref(Map.empty[EmailAddress, PasswordCredential])
        otpRef   <- IO.ref(Map.empty[OtpChallengeId, OtpChallenge])
        sessRef  <- IO.ref(Map.empty[SessionToken, StoredSession])
        counter  <- IO.ref[Long](0L)
        creds = new CredentialRepository:
          override def findByEmail(email: EmailAddress): IO[Option[PasswordCredential]] =
            credRef.get.map(_.get(email))
          override def save(credential: PasswordCredential): IO[Unit] =
            credRef.update(_ + (credential.email -> credential))
        otps = new OtpRepository:
          override def findById(id: OtpChallengeId): IO[Option[OtpChallenge]] = otpRef.get.map(_.get(id))
          override def save(challenge: OtpChallenge): IO[Unit]                =
            otpRef.update(_ + (challenge.id -> challenge))
        sessions = new SessionRepository:
          override def findByToken(token: SessionToken): IO[Option[StoredSession]] = sessRef.get.map(_.get(token))
          override def save(session: StoredSession): IO[Unit]                      =
            sessRef.update(_ + (session.token -> session))
          override def revoke(token: SessionToken): IO[Unit] =
            sessRef.update(_.updatedWith(token)(_.map(_.copy(revoked = true))))
          override def deleteEnded(now: Instant): IO[Int] =
            sessRef.modify { all =>
              val (ended, kept) = all.partition((_, s) => s.revoked || s.expiresAt.isBefore(now))
              (kept, ended.size)
            }
        lookup = new CustomerAccountLookupPort:
          override def resolveCustomer(identifier: LoginIdentifier): IO[Option[ResolvedAccount]] =
            identifier match
              case LoginIdentifier.Email(e) if e == customerPrincipal.email =>
                IO.pure(Some(ResolvedAccount(customerPrincipal, isActive = true)))
              case LoginIdentifier.CompanyRegNo(r) if r.value == "12345601" =>
                IO.pure(Some(ResolvedAccount(customerPrincipal, isActive = true)))
              case LoginIdentifier.VatId(v) if v.value == "CZ12345601" =>
                IO.pure(Some(ResolvedAccount(customerPrincipal, isActive = true)))
              case LoginIdentifier.Email(e) if e == suspendedPrincipal.email =>
                IO.pure(
                  Some(
                    ResolvedAccount(suspendedPrincipal, isActive = false, inactiveReason = Some("Account is Suspended"))
                  )
                )
              case _ => IO.pure(None)
        tokens = new TokenGenerator:
          override def generateSessionToken: IO[SessionToken] =
            counter.updateAndGet(_ + 1).map(n => SessionToken.unsafe(s"tok-$n"))
          override def generateGuestId: IO[GuestId] =
            counter.updateAndGet(_ + 1).map(n => GuestId.unsafe(s"guest-$n"))
          override def generateOtpChallengeId: IO[OtpChallengeId] =
            counter.updateAndGet(_ + 1).map(n => OtpChallengeId.unsafe(s"otp-$n"))
          override def generateOtpCode: IO[OtpCode] =
            counter.updateAndGet(_ + 1).map(n => OtpCode.unsafe(f"${(100000 + n) % 1000000}%06d"))
          override def generateSalt: IO[String] =
            counter.updateAndGet(_ + 1).map(n => s"salt-$n")
        svc = IdentityCoreLayers.make(creds, otps, sessions, lookup, delivery, tokens, bus, config)
        out <- CESpec.asIO(f(Fixture(svc, bus, delivery), clock))
      yield out
    }

  "IdentityDomainSpec" - {
    "supports email+password login for both Customer and Employee principals, and validates/revokes sessions" in {
      withFixture() { (fx, _) =>
        val svc = fx.svc
        for
          queue <- fx.bus.subscribe.liftE
          _     <- svc.registerPasswordCredential(
            RegisterPasswordCmd(customerPrincipal, customerPrincipal.email, NonEmptyString.unsafe("secret123"))
          )
          _ <- svc.registerPasswordCredential(
            RegisterPasswordCmd(employeePrincipal, employeePrincipal.email, NonEmptyString.unsafe("empPass!"))
          )
          badLogin  <- svc.loginWithPassword(customerPrincipal.email, NonEmptyString.unsafe("wrong")).either.liftE
          custSess  <- svc.loginWithPassword(customerPrincipal.email, NonEmptyString.unsafe("secret123"))
          empSess   <- svc.loginWithPassword(employeePrincipal.email, NonEmptyString.unsafe("empPass!"))
          validated <- svc.validateSession(custSess.token)
          _         <- svc.logout(custSess.token).liftE
          revoked   <- svc.validateSession(custSess.token).either.liftE
          events    <- queue.drain.liftE
          ev1 = events(0)
          ev2 = events(1)
          ev3 = events(2)
        yield {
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
    }

    "supports agency OTP login by IČO / DIČ, rejects inactive accounts, and enforces single-use + attempt limits" in {
      withFixture() { (fx, clock) =>
        val svc      = fx.svc
        val delivery = fx.delivery
        for
          suspendedRes <- svc.requestCustomerOtp(LoginIdentifier.Email(suspendedPrincipal.email)).either.liftE
          chIco        <- svc.requestCustomerOtp(LoginIdentifier.CompanyRegNo(NonEmptyString.unsafe("12345601")))
          codeOpt      <- delivery.codeFor(chIco.challengeId).liftE
          wrongAttempt <- svc.verifyOtp(chIco.challengeId, OtpCode.unsafe("000000")).either.liftE
          session      <- svc.verifyOtp(chIco.challengeId, codeOpt.get)
          replay       <- svc.verifyOtp(chIco.challengeId, codeOpt.get).either.liftE
          // Second challenge via VAT ID (DIČ) to test expiry
          chVat   <- svc.requestCustomerOtp(LoginIdentifier.VatId(NonEmptyString.unsafe("CZ12345601")))
          vatCode <- delivery.codeFor(chVat.challengeId).liftE
          _       <- clock.advance(6.minutes).liftE
          expired <- svc.verifyOtp(chVat.challengeId, vatCode.get).either.liftE
        yield {
          assert(suspendedRes.isLeft)
          assert(chIco.maskedDestination == "ja***@printshoppro.cz")
          assert(wrongAttempt == Left(IdentityError.OtpInvalid(2)))
          assert(session.subject == SessionSubject.Authenticated(customerPrincipal, AuthMethod.Otp))
          assert(replay == Left(IdentityError.OtpAlreadyUsed(chIco.challengeId)))
          assert(expired == Left(IdentityError.OtpExpired(chVat.challengeId)))
        }
      }
    }

    "session expires after configured TTL" in {
      withFixture() { (fx, clock) =>
        val svc = fx.svc
        for
          _ <- svc.registerPasswordCredential(
            RegisterPasswordCmd(customerPrincipal, customerPrincipal.email, NonEmptyString.unsafe("pass123"))
          )
          sess <- svc.loginWithPassword(customerPrincipal.email, NonEmptyString.unsafe("pass123"))
          _    <- clock.advance(2.hours).liftE
          res  <- svc.validateSession(sess.token).either.liftE
        yield assert(res == Left(IdentityError.SessionExpired))
      }
    }

    "guest sessions get a fresh guest id each, outlive signed-in sessions, and log no login events" in {
      withFixture() { (fx, clock) =>
        val svc = fx.svc
        for
          queue     <- fx.bus.subscribe.liftE
          a         <- svc.startGuestSession.liftE
          b         <- svc.startGuestSession.liftE
          _         <- clock.advance(29.days).liftE
          stillOk   <- svc.validateSession(a.token)
          _         <- clock.advance(2.days).liftE
          expired   <- svc.validateSession(a.token).either.liftE
          _         <- svc.logout(b.token).liftE
          loggedOut <- svc.validateSession(b.token).either.liftE
          events    <- queue.drain.liftE
        yield {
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
  }
