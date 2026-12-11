package mpbuilder.platform

import cats.data.EitherT
import cats.effect.*
import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import doobie.generic.auto.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*
import mpbuilder.platform.db.*

class PlatformSpec extends CESpec:

  "platform" - {
    "PostgreSQL (Doobie)" - {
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
          applied <- db.run(sql"SELECT count(*) FROM platform.schema_migrations".query[Long].unique)
        yield assert(applied == 1L)
      }

      "DbConfig turns both URL styles into a JDBC URL, preferring credentials embedded in the URL" in {
        val cfg = DbConfig("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss", 4)
        assert(cfg.jdbc == ("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss"))
        assert(DbConfig("postgresql://a:b%40c@h:1/d", "x", "y").jdbc == ("jdbc:postgresql://h:1/d", "a", "b@c"))
        assert(DbConfig("postgresql://h:1/d", "x", "y").jdbc == ("jdbc:postgresql://h:1/d", "x", "y"))
      }
    }
  }
