package mpbuilder.platform

import zio.*
import mpbuilder.testkit.ZSpec
import com.augustnagro.magnum.*
import mpbuilder.platform.db.*

object PlatformSpec extends ZSpec:

  "platform" - {
    "PostgreSQL (Magnum / JDBC)" - {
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
          applied <- db.run(sql"SELECT count(*) FROM platform.schema_migrations".query[Long].run().head)
        yield assert(applied == 1L)
      }

      "DbConfig accepts postgresql:// and jdbc: URLs, taking credentials from the URL when present" in {
        val cfg = DbConfig("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss", 4)
        assert(cfg.jdbc == ("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss"))
        assert(DbConfig("postgresql://a:b%40c@h:1/d", "x", "y").jdbc == ("jdbc:postgresql://h:1/d", "a", "b@c"))
        assert(!cfg.toString.contains("p@ss"))
      }
    }
  }
