package mpbuilder.platform

import kyo.*
import kyo.test.*
import mpbuilder.platform.db.*

class PlatformSpec extends Test[Any]:

  "platform" - {
    "PostgreSQL (kyo-sql)" - {
      "platform migrations create a restart-safe id sequence starting at 10000" in {
        for
          db <- PostgresTestSupport.database(Nil)
          seq = new PostgresIdSequence(db)
          a  <- seq.next
          b  <- seq.next
        yield
          assert(a == 10000L)
          assert(b == 10001L)
      }

      "migrations are recorded once and are idempotent on re-run" in {
        for
          db      <- PostgresTestSupport.database(Nil)
          _       <- Migrations.run(db, List(Migrations.platform))
          applied <- db.run(sql"SELECT count(*) FROM platform.schema_migrations".as[Long].run.map(_.head))
        yield assert(applied == 1L)
      }

      "DbConfig turns legacy JDBC URLs into kyo-sql URLs with credentials" in {
        val cfg = DbConfig("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss", 4)
        assert(cfg.connectionUrl == "postgresql://user:p%40ss@localhost:5432/printcraft")
        assert(DbConfig("postgresql://a:b@h:1/d", "x", "y").connectionUrl == "postgresql://a:b@h:1/d")
      }
    }
  }
