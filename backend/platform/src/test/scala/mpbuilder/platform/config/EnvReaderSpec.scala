package mpbuilder.platform
package config

import kyo.*
import kyo.test.Test
import mpbuilder.platform.db.DbConfig
import mpbuilder.shared.EmailAddress

import java.nio.file.Paths

class EnvReaderSpec extends Test[Any]:

  "EnvReader" - {
    "treats missing and blank values as unset" in {
      val env = Map("A" -> "  ", "B" -> "", "C" -> "  hello  ")
      for
        a <- Abort.run[String](EnvReader.optional("A").parse(env))
        b <- Abort.run[String](EnvReader.optional("B").parse(env))
        c <- Abort.run[String](EnvReader.optional("C").parse(env))
        d <- Abort.run[String](EnvReader.optional("D").parse(env))
        w <- Abort.run[String](EnvReader.withDefault("A", "fallback").parse(env))
      yield
        assert(a.value.contains(None))
        assert(b.value.contains(None))
        assert(c.value.contains(Some("hello")))
        assert(d.value.contains(None))
        assert(w.value.contains("fallback"))
    }

    "parses typed combinators (int, positiveInt, port, boolean, path, email, csv, oneOf)" in {
      val env = Map(
        "NUM"   -> "42",
        "PORT"  -> "8080",
        "FLAG"  -> "YES",
        "DIR"   -> "/var/data/blobs",
        "MAIL"  -> "ops@example.cz",
        "LIST"  -> " @Example.CZ , user@test.io , , @example.cz ",
        "LEVEL" -> "WARN",
      )
      val reader = EnvReader.map7(
        EnvReader.positiveInt("NUM", 1),
        EnvReader.port("PORT", 80),
        EnvReader.boolean("FLAG", false),
        EnvReader.path("DIR", "./fallback"),
        EnvReader.email("MAIL", EmailAddress.unsafe("default@example.cz")),
        EnvReader.csv("LIST", lowercase = true),
        EnvReader.oneOf("LEVEL", "info")("debug" -> "debug", "info" -> "info", "warn" -> "warn"),
      )((_, _, _, _, _, _, _))

      Abort.run[String](reader.parse(env)).map { res =>
        val (num, port, flag, dir, mail, list, level) = res.value.get
        assert(num == 42)
        assert(port == 8080)
        assert(flag)
        assert(dir == Paths.get("/var/data/blobs"))
        assert(mail == EmailAddress.unsafe("ops@example.cz"))
        assert(list == List("@example.cz", "user@test.io"))
        assert(level == "warn")
      }
    }

    "accumulates errors across independent fields" in {
      val reader = EnvReader.map4(
        EnvReader.required("DB_URL"),
        EnvReader.port("PORT", 8080),
        EnvReader.boolean("SEED", true),
        EnvReader.emailOpt("REPLY_TO"),
      )((_, _, _, _))

      val env = Map(
        "PORT"     -> "99999",
        "SEED"     -> "maybe",
        "REPLY_TO" -> "not-an-email",
      )
      Abort.run[String](reader.parse(env)).map { res =>
        val msg = res.failure.get
        assert(msg.contains("DB_URL"))
        assert(msg.contains("PORT"))
        assert(msg.contains("SEED"))
        assert(msg.contains("REPLY_TO"))
      }
    }

    "DbConfig.reader requires DATABASE_URL by default, supports local default, and redacts passwords in toString" in {
      for
        missing <- Abort.run[String](DbConfig.fromEnv(Map.empty))
        badPool <- Abort.run[String](DbConfig.fromEnv(Map("DATABASE_URL" -> "postgresql://h:5432/db", "DATABASE_POOL_SIZE" -> "0")))
        prod    <- Abort.run[String](
                     DbConfig.fromEnv(
                       Map(
                         "DATABASE_URL"       -> "postgresql://db:5432/printcraft",
                         "DATABASE_USER"      -> "app",
                         "DATABASE_PASSWORD"  -> "s3cr3t!",
                         "DATABASE_POOL_SIZE" -> "16",
                       )
                     )
                   )
        local   <- Abort.run[String](DbConfig.reader(defaultUrl = Some("postgresql://localhost:5432/printcraft")).parse(Map.empty))
      yield
        assert(missing.failure.exists(_.contains("DATABASE_URL")))
        assert(badPool.failure.exists(_.contains("DATABASE_POOL_SIZE")))
        val cfg = prod.value.get
        assert(cfg.url == "postgresql://db:5432/printcraft")
        assert(cfg.user == "app")
        assert(cfg.password == "s3cr3t!")
        assert(cfg.maxPoolSize == 16)
        assert(!cfg.toString.contains("s3cr3t!"))
        assert(cfg.toString.contains("password=***"))
        assert(local.value.exists(_.url == "postgresql://localhost:5432/printcraft"))
    }

    "DbConfig.toString also redacts inline credentials embedded in DATABASE_URL" in {
      val cfg = DbConfig("postgresql://admin:topsecret@db:5432/app", "admin", "topsecret")
      assert(!cfg.toString.contains("topsecret"))
      assert(cfg.toString.contains("postgresql://admin:***@db:5432/app"))
    }
  }
