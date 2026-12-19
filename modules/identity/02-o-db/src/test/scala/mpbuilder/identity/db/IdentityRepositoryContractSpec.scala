package mpbuilder.identity
package db

import core.*
import mpbuilder.identity.memory.IdentityMemory
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.shared.*
import mpbuilder.testkit.OxSpec
import ox.{Ox, supervised}

import java.time.Instant

/** The SAME behavioural contract runs against the in-memory and the PostgreSQL adapters. */
class IdentityRepositoryContractSpec extends OxSpec:

  private type Fresh = Ox ?=> IdentityRepositories

  private val now      = Instant.parse("2026-01-10T10:00:00Z")
  private val employee = Principal.Employee(
    EmployeeId.unsafe("emp-9"),
    NonEmptyString.unsafe("Contract Tester"),
    EmailAddress.unsafe("tester@printshop.cz"),
    Set(EmployeeRole.Admin, EmployeeRole.Prepress)
  )
  private val customer =
    Principal.Customer(CustomerId.unsafe("cust-1"), NonEmptyString.unsafe("Jan"), EmailAddress.unsafe("jan@example.cz"))

  private def inMemory: Fresh =
    val r = IdentityMemory.repositories
    IdentityRepositories(r.credentials, r.otps, r.sessions)

  private def postgres: Fresh = IdentityDb.repositories(PostgresTestSupport.database(List(IdentityDb.migrations)))

  private def contract(label: String, make: Fresh): Unit =
    def fresh(using Ox): IdentityRepositories = make
    label - {
      "credentials: save, find by email, update in place, list" in supervised {
        val repo  = fresh.credentials
        val cred  = PasswordCredential(employee.email, "hash", "salt", employee)
        repo.save(cred)
        repo.save(PasswordCredential(customer.email, "h2", "s2", customer))
        val found = repo.findByEmail(employee.email)
        repo.save(cred.copy(isActive = false, passwordHash = "hash-2"))
        val upd   = repo.findByEmail(employee.email)
        val all   = repo.listAll
        val none  = repo.findByEmail(EmailAddress.unsafe("nobody@example.cz"))
        assert(found.contains(cred))
        assert(upd.exists(c => !c.isActive && c.passwordHash == "hash-2"))
        assert(all.map(_.email.value) == List("jan@example.cz", "tester@printshop.cz"))
        assert(none.isEmpty)
      }

      "otp challenges: save, find, update attempts" in supervised {
        val repo = fresh.otps
        val ch   = OtpChallenge(
          OtpChallengeId.unsafe("otp-1"),
          customer,
          "codehash",
          "salt",
          "ja***@example.cz",
          now,
          now.plusSeconds(300)
        )
        repo.save(ch)
        repo.save(ch.copy(attempts = 2))
        val back = repo.findById(ch.id)
        assert(back.contains(ch.copy(attempts = 2)))
      }

      "sessions: save, find, revoke (authenticated and guest subjects)" in supervised {
        val repo = fresh.sessions
        val sess = StoredSession(
          SessionToken.unsafe("tok-1"),
          SessionSubject.Authenticated(employee, AuthMethod.Password),
          now,
          now.plusSeconds(3600)
        )
        val guest = StoredSession(
          SessionToken.unsafe("tok-2"),
          SessionSubject.Guest(GuestId.unsafe("guest-1")),
          now,
          now.plusSeconds(3600)
        )
        repo.save(sess)
        repo.save(guest)
        val a = repo.findByToken(sess.token)
        val g = repo.findByToken(guest.token)
        repo.revoke(sess.token)
        val b = repo.findByToken(sess.token)
        repo.revoke(SessionToken.unsafe("missing"))
        assert(a.contains(sess))
        assert(g.contains(guest))
        assert(b.exists(_.revoked))
      }

      "sessions: deleteEnded removes revoked and expired sessions only" in supervised {
        def guest(tok: String, expires: Instant) =
          StoredSession(
            SessionToken.unsafe(tok),
            SessionSubject.Guest(GuestId.unsafe(tok)),
            now.minusSeconds(7200),
            expires
          )
        val repo = fresh.sessions
        repo.save(guest("live", now.plusSeconds(3600)))
        repo.save(guest("expired", now.minusSeconds(1)))
        repo.save(guest("revoked", now.plusSeconds(3600)))
        repo.revoke(SessionToken.unsafe("revoked"))
        val deleted = repo.deleteEnded(now)
        val live    = repo.findByToken(SessionToken.unsafe("live"))
        val expired = repo.findByToken(SessionToken.unsafe("expired"))
        val revoked = repo.findByToken(SessionToken.unsafe("revoked"))
        assert(deleted == 2)
        assert(live.isDefined && expired.isEmpty && revoked.isEmpty)
      }
    }

  "Identity repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
