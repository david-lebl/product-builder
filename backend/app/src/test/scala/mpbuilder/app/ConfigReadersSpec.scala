package mpbuilder.app

import kyo.*
import kyo.test.Test
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{SmtpConfig, SmtpSecurity}

class ConfigReadersSpec extends Test[Any]:

  "ConfigReaders.smtp" - {
    "applies default ports per security mode" in {
      for
        startTls <- Abort.run[String](ConfigReaders.smtp.parse(Map("SMTP_HOST" -> "smtp.example.test")))
        tls      <- Abort.run[String](
          ConfigReaders.smtp.parse(Map("SMTP_HOST" -> "smtp.example.test", "SMTP_SECURITY" -> "smtps"))
        )
        plain <- Abort.run[String](
          ConfigReaders.smtp.parse(Map("SMTP_HOST" -> "localhost", "SMTP_SECURITY" -> "plain", "SMTP_PORT" -> "1025"))
        )
      yield
        assert(startTls.value.contains(SmtpConfig("smtp.example.test", 587, SmtpSecurity.StartTls)))
        assert(tls.value.contains(SmtpConfig("smtp.example.test", 465, SmtpSecurity.Tls)))
        assert(plain.value.contains(SmtpConfig("localhost", 1025, SmtpSecurity.Plain)))
    }

    "reads credentials and redacts the password in toString" in {
      val env =
        Map("SMTP_HOST" -> "h", "SMTP_PORT" -> "2525", "SMTP_USER" -> "mailer", "SMTP_PASSWORD" -> "super-secret")
      Abort.run[String](ConfigReaders.smtp.parse(env)).map { res =>
        val cfg = res.value.get
        assert(cfg.port == 2525)
        assert(cfg.username.contains("mailer"))
        assert(cfg.password.contains("super-secret"))
        assert(!cfg.toString.contains("super-secret"))
      }
    }

    "reports missing host, invalid port and unknown security together" in {
      Abort.run[String](ConfigReaders.smtp.parse(Map("SMTP_PORT" -> "70000", "SMTP_SECURITY" -> "ssl2"))).map { res =>
        val msg = res.failure.get
        assert(msg.contains("SMTP_HOST"))
        assert(msg.contains("SMTP_PORT"))
        assert(msg.contains("SMTP_SECURITY"))
      }
    }
  }

  "ConfigReaders.db" - {
    "requires DATABASE_URL unless a local default is given, validates the pool size, redacts passwords" in {
      for
        missing <- Abort.run[String](ConfigReaders.db().parse(Map.empty))
        badPool <- Abort.run[String](
          ConfigReaders.db().parse(Map("DATABASE_URL" -> "postgresql://h:5432/db", "DATABASE_POOL_SIZE" -> "0"))
        )
        full <- Abort.run[String](
          ConfigReaders
            .db()
            .parse(
              Map(
                "DATABASE_URL"       -> "postgresql://db:5432/printcraft",
                "DATABASE_USER"      -> "app",
                "DATABASE_PASSWORD"  -> "s3cr3t!",
                "DATABASE_POOL_SIZE" -> "16"
              )
            )
        )
        local <- Abort.run[String](
          ConfigReaders.db(defaultUrl = Some("postgresql://localhost:5432/printcraft")).parse(Map.empty)
        )
      yield
        assert(missing.failure.exists(_.contains("DATABASE_URL")))
        assert(badPool.failure.exists(_.contains("DATABASE_POOL_SIZE")))
        assert(full.value.contains(DbConfig("postgresql://db:5432/printcraft", "app", "s3cr3t!", 16)))
        assert(!full.value.get.toString.contains("s3cr3t!"))
        assert(local.value.exists(_.url == "postgresql://localhost:5432/printcraft"))
    }

    "DbConfig.toString also redacts inline credentials embedded in the URL" in {
      val cfg = DbConfig("postgresql://admin:topsecret@db:5432/app", "admin", "topsecret")
      assert(!cfg.toString.contains("topsecret"))
      assert(cfg.toString.contains("postgresql://admin:***@db:5432/app"))
    }
  }
