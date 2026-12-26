package mpbuilder.platform
package db

import cats.effect.*
import mpbuilder.testkit.*
import skunk.codec.all.int8
import skunk.implicits.*

class DbPlatformSpec extends CESpec:

  "platform" - {
    "PostgreSQL (Skunk)" - {
      "platform migrations create a restart-safe id sequence starting at 10000" in {
        for
          db <- PostgresTestSupport.database(Nil).scoped
          seq = new PostgresIdSequence(db)
          a <- seq.next
          b <- seq.next
        yield
          assert(a == 10000L)
          assert(b == 10001L)
      }

      "migrations are recorded once and are idempotent on re-run" in {
        for
          db      <- PostgresTestSupport.database(Nil).scoped
          _       <- Migrations.run(db, List(Migrations.platform)).ok
          applied <- db.run(_.unique(sql"SELECT count(*) FROM platform.schema_migrations".query(int8)))
        yield assert(applied == 1L)
      }

      "DbConfig parses both URL styles, preferring credentials embedded in the URL" in {
        val cfg = DbConfig("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss", 4)
        assert(cfg.jdbc == ("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss"))
        assert(DbConfig("postgresql://a:b%40c@h:1/d", "x", "y").jdbc == ("jdbc:postgresql://h:1/d", "a", "b@c"))
        assert(DbConfig("postgresql://h:1/d", "x", "y").jdbc == ("jdbc:postgresql://h:1/d", "x", "y"))
        val p = DbConfig("postgresql://a:b%40c@h:5433/d", "x", "y").parsed
        assert(p.host == "h" && p.port == 5433 && p.database == "d" && p.user == "a" && p.password == "b@c")
      }
    }
  }
