package mpbuilder.platform

import kyo.*
import kyo.test.*
import mpbuilder.platform.db.*
import mpbuilder.shared.*

class PlatformSpec extends Test[Any]:

  "platform" - {
    "PostgreSQL (kyo-sql)" - {
      "platform migrations create a restart-safe id sequence starting at 10000" in {
        for
          db <- PostgresTestSupport.database(Nil)
          seq = new PostgresIdSequence(db)
          a <- seq.next
          b <- seq.next
        yield
          assert(a == 10000L)
          assert(b == 10001L)
      }

      "migrations are recorded once and are idempotent on re-run" in {
        for
          db      <- PostgresTestSupport.database(Nil)
          _       <- Migrations.run(db, List(Migrations.platform))
          applied <- db.run(sql"SELECT count(*) FROM platform.schema_migrations".as[Long].run.map(_.head))
        yield assert(applied == 2L)
      }

      "Database.tx binds app.actor transaction-locally without leaking across pooled connections" in {
        val emp = Actor.Employee(EmployeeId.unsafe("emp-42"), NonEmptyString.unsafe("Ada"))
        for
          db   <- PostgresTestSupport.database(Nil)
          inTx <- CallContext.run(CallContext(emp)) {
            db.tx(sql"SELECT current_setting('app.actor', true)".as[Option[String]].run.map(_.head))
          }
          after <- db.run(sql"SELECT current_setting('app.actor', true)".as[Option[String]].run.map(_.head))
        yield
          assert(inTx.contains("employee:emp-42"))
          assert(after.forall(_.isEmpty))
      }

      "platform.record_audit() captures INSERT, UPDATE (non-noop), DELETE with actor and strips secrets" in {
        val staff = Actor.Employee(EmployeeId.unsafe("emp-1"), NonEmptyString.unsafe("Ada"))
        val cust  = Actor.Customer(CustomerId.unsafe("cust-7"), NonEmptyString.unsafe("Jan"))
        for
          db <- PostgresTestSupport.database(Nil)
          _  <- CallContext.asSystem("test") {
            db.tx {
              DB.executeRaw(
                """CREATE TABLE platform.audit_probe (
                  |  id            TEXT PRIMARY KEY,
                  |  label         TEXT NOT NULL,
                  |  password_hash TEXT,
                  |  salt          TEXT
                  |);
                  |CREATE TRIGGER audit_probe_trg
                  |  AFTER INSERT OR UPDATE OR DELETE ON platform.audit_probe
                  |  FOR EACH ROW EXECUTE FUNCTION platform.record_audit();""".stripMargin
              )
            }
          }
          _ <- CallContext.run(CallContext(staff)) {
            db.tx(
              sql"INSERT INTO platform.audit_probe (id, label, password_hash, salt) VALUES ('p-1', 'v1', 'secret-hash', 'secret-salt')".execute
            )
          }
          // No-op UPDATE should not emit an audit row
          _ <- CallContext.run(CallContext(cust)) {
            db.tx(sql"UPDATE platform.audit_probe SET label = 'v1' WHERE id = 'p-1'".execute)
          }
          // Real UPDATE should emit an audit row attributed to `cust`
          _ <- CallContext.run(CallContext(cust)) {
            db.tx(sql"UPDATE platform.audit_probe SET label = 'v2' WHERE id = 'p-1'".execute)
          }
          _ <- CallContext.run(CallContext(staff)) {
            db.tx(sql"DELETE FROM platform.audit_probe WHERE id = 'p-1'".execute)
          }
          entries <- DbAuditLog.forRow(db, "platform", "audit_probe", "p-1")
          rawJson <- db.run(
            sql"SELECT COALESCE(new_data::text, '') || COALESCE(old_data::text, '') FROM platform.audit_log WHERE table_name = 'audit_probe'"
              .as[String]
              .run
              .map(_.mkString)
          )
        yield
          assert(
            entries.map(e => (e.operation, e.actor)) == List(
              ("INSERT", "employee:emp-1"),
              ("UPDATE", "customer:cust-7"),
              ("DELETE", "employee:emp-1")
            )
          )
          assert(!rawJson.contains("secret-hash"))
          assert(!rawJson.contains("secret-salt"))
      }

      "DbConfig turns legacy JDBC URLs into kyo-sql URLs with credentials" in {
        val cfg = DbConfig("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss", 4)
        assert(cfg.connectionUrl == "postgresql://user:p%40ss@localhost:5432/printcraft")
        assert(DbConfig("postgresql://a:b@h:1/d", "x", "y").connectionUrl == "postgresql://a:b@h:1/d")
      }
    }
  }
