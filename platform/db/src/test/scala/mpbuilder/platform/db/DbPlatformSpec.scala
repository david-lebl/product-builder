package mpbuilder.platform
package db

import com.augustnagro.magnum.*
import mpbuilder.shared.*
import mpbuilder.testkit.*
import ox.*

class DbPlatformSpec extends OxSpec:

  "platform" - {
    "PostgreSQL (Magnum / JDBC)" - {
      "platform migrations create a restart-safe id sequence starting at 10000" in {
        supervised {
          val db  = PostgresTestSupport.database(Nil)
          val seq = new PostgresIdSequence(db)
          val a   = seq.next()
          val b   = seq.next()
          assert(a == 10000L)
          assert(b == 10001L)
        }
      }

      "migrations are recorded once and are idempotent on re-run" in {
        supervised {
          val db      = PostgresTestSupport.database(Nil)
          Migrations.run(db, List(Migrations.platform)).orDieAny
          val applied = db.run(sql"SELECT count(*) FROM platform.schema_migrations".query[Long].run().head)
          assert(applied == 1L)
        }
      }

      "DbConfig accepts postgresql:// and jdbc: URLs, taking credentials from the URL when present" in {
        val cfg = DbConfig("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss", 4)
        assert(cfg.jdbc == ("jdbc:postgresql://localhost:5432/printcraft", "user", "p@ss"))
        assert(DbConfig("postgresql://a:b%40c@h:1/d", "x", "y").jdbc == ("jdbc:postgresql://h:1/d", "a", "b@c"))
        assert(!cfg.toString.contains("p@ss"))
      }
    }
  }
