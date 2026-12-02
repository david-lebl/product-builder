package mpbuilder.identity
package db

import core.*
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.shared.*
import kyo.*
import kyo.test.*

import java.time.Instant

/** The SAME behavioural contract runs against the in-memory and the PostgreSQL adapters. */
class IdentityRepositoryContractSpec extends Test[Any]:

  private type Fresh = IdentityRepositories < (Async & Scope & Abort[Throwable])

  private val now = Instant.parse("2026-01-10T10:00:00Z")
  private val employee = Principal.Employee(
    EmployeeId.unsafe("emp-9"), NonEmptyString.unsafe("Contract Tester"), EmailAddress.unsafe("tester@printshop.cz"),
    Set(EmployeeRole.Admin, EmployeeRole.Prepress),
  )
  private val customer = Principal.Customer(CustomerId.unsafe("cust-1"), NonEmptyString.unsafe("Jan"), EmailAddress.unsafe("jan@example.cz"))

  private def inMemory: Fresh =
    for
      c <- AtomicRef.init(Map.empty[EmailAddress, PasswordCredential])
      o <- AtomicRef.init(Map.empty[OtpChallengeId, OtpChallenge])
      s <- AtomicRef.init(Map.empty[SessionToken, StoredSession])
    yield IdentityRepositories(
      new CredentialRepository:
        def findByEmail(e: EmailAddress): Option[PasswordCredential] < Async = c.get.map(_.get(e))
        override def listAll: List[PasswordCredential] < Async               = c.get.map(_.values.toList.sortBy(_.email.value))
        def save(x: PasswordCredential): Unit < Async                        = c.update(_ + (x.email -> x))
      ,
      new OtpRepository:
        def findById(id: OtpChallengeId): Option[OtpChallenge] < Async = o.get.map(_.get(id))
        def save(x: OtpChallenge): Unit < Async                        = o.update(_ + (x.id -> x))
      ,
      new SessionRepository:
        def findByToken(t: SessionToken): Option[StoredSession] < Async = s.get.map(_.get(t))
        def save(x: StoredSession): Unit < Async                        = s.update(_ + (x.token -> x))
        def revoke(t: SessionToken): Unit < Async                       = s.update(_.updatedWith(t)(_.map(_.copy(revoked = true))))
        def deleteEnded(cutoff: Instant): Int < Async =
          s.getAndUpdate(_.filterNot((_, sess) => sess.isEndedAt(cutoff)))
            .map(_.values.count(_.isEndedAt(cutoff)))
    )

  private def postgres: Fresh = PostgresTestSupport.database(List(IdentityDb.migrations)).map(IdentityDb.repositories)

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "credentials: save, find by email, update in place, list" in {
        for
          repo  <- fresh.map(_.credentials)
          cred   = PasswordCredential(employee.email, "hash", "salt", employee)
          _     <- repo.save(cred)
          _     <- repo.save(PasswordCredential(customer.email, "h2", "s2", customer))
          found <- repo.findByEmail(employee.email)
          _     <- repo.save(cred.copy(isActive = false, passwordHash = "hash-2"))
          upd   <- repo.findByEmail(employee.email)
          all   <- repo.listAll
          none  <- repo.findByEmail(EmailAddress.unsafe("nobody@example.cz"))
        yield
          assert(found.contains(cred))
          assert(upd.exists(c => !c.isActive && c.passwordHash == "hash-2"))
          assert(all.map(_.email.value) == List("jan@example.cz", "tester@printshop.cz"))
          assert(none.isEmpty)
      }

      "otp challenges: save, find, update attempts" in {
        for
          repo <- fresh.map(_.otps)
          ch    = OtpChallenge(OtpChallengeId.unsafe("otp-1"), customer, "codehash", "salt", "ja***@example.cz", now, now.plusSeconds(300))
          _    <- repo.save(ch)
          _    <- repo.save(ch.copy(attempts = 2))
          back <- repo.findById(ch.id)
        yield assert(back.contains(ch.copy(attempts = 2)))
      }

      "sessions: save, find, revoke" in {
        for
          repo <- fresh.map(_.sessions)
          sess = StoredSession(
            SessionToken.unsafe("tok-1"),
            SessionSubject.Authenticated(employee, AuthMethod.Password),
            now,
            now.plusSeconds(3600),
          )
          _    <- repo.save(sess)
          a    <- repo.findByToken(sess.token)
          _    <- repo.revoke(sess.token)
          b    <- repo.findByToken(sess.token)
          _    <- repo.revoke(SessionToken.unsafe("missing"))
        yield
          assert(a.contains(sess))
          assert(b.exists(_.revoked))
      }

      "guest sessions: save, find, revoke" in {
        for
          repo  <- fresh.map(_.sessions)
          guest  = StoredSession(
                     SessionToken.unsafe("guest-tok-1"),
                     SessionSubject.Guest(GuestId.unsafe("guest-42")),
                     now,
                     now.plusSeconds(86400L * 30),
                   )
          _     <- repo.save(guest)
          found <- repo.findByToken(guest.token)
          _     <- repo.revoke(guest.token)
          rev   <- repo.findByToken(guest.token)
        yield
          assert(found.contains(guest))
          assert(rev.exists(_.revoked))
      }

      "sessions: deleteEnded removes revoked and expired sessions while keeping active ones" in {
        for
          repo <- fresh.map(_.sessions)
          cutoff = now.plusSeconds(3600)
          revokedAuth = StoredSession(
                          SessionToken.unsafe("tok-rev"),
                          SessionSubject.Authenticated(customer, AuthMethod.Password),
                          now,
                          now.plusSeconds(7200),
                          revoked = true,
                        )
          expiredGuest = StoredSession(
                           SessionToken.unsafe("tok-exp-guest"),
                           SessionSubject.Guest(GuestId.unsafe("guest-exp")),
                           now,
                           cutoff.minusSeconds(1),
                         )
          boundaryExpired = StoredSession(
                              SessionToken.unsafe("tok-boundary"),
                              SessionSubject.Guest(GuestId.unsafe("guest-bnd")),
                              now,
                              cutoff,
                            )
          activeAuth = StoredSession(
                         SessionToken.unsafe("tok-act-auth"),
                         SessionSubject.Authenticated(employee, AuthMethod.Password),
                         now,
                         cutoff.plusSeconds(60),
                       )
          activeGuest = StoredSession(
                          SessionToken.unsafe("tok-act-guest"),
                          SessionSubject.Guest(GuestId.unsafe("guest-act")),
                          now,
                          cutoff.plusSeconds(86400),
                        )
          _       <- repo.save(revokedAuth)
          _       <- repo.save(expiredGuest)
          _       <- repo.save(boundaryExpired)
          _       <- repo.save(activeAuth)
          _       <- repo.save(activeGuest)
          deleted <- repo.deleteEnded(cutoff)
          r1      <- repo.findByToken(revokedAuth.token)
          r2      <- repo.findByToken(expiredGuest.token)
          r3      <- repo.findByToken(boundaryExpired.token)
          a1      <- repo.findByToken(activeAuth.token)
          a2      <- repo.findByToken(activeGuest.token)
        yield
          assert(deleted == 3)
          assert(r1.isEmpty && r2.isEmpty && r3.isEmpty)
          assert(a1.contains(activeAuth))
          assert(a2.contains(activeGuest))
      }
    }

  "Identity repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
