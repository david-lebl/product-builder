package mpbuilder.app
package dev

import mpbuilder.notifications.OrderPage
import zio.*
import mpbuilder.testkit.ZSpec
import mpbuilder.platform.mail.SmtpSecurity

import java.nio.file.Paths

object DevConfigSpec extends ZSpec:

  /** `parse` is pure (`Either`); lifted so the checks read as one `for`. */
  extension [E, A](result: Either[E, A]) private def either: UIO[Either[E, A]] = ZIO.succeed(result)

  "MemoryConfig.fromEnv" - {
    "loads with zero environment variables using sensible local defaults" in {
      (MemoryConfig.fromEnv(Map.empty)).either.map { res =>
        val cfg = res.toOption.get
        assert(cfg.http.host == "0.0.0.0")
        assert(cfg.http.port == 8080)
        assert(cfg.http.corsOrigin == "*")
        assert(cfg.companyRegistry == CompanyRegistryMode.Ares)
        assert(cfg.mail.mode == DevMailMode.Log)
        assert(cfg.mail.allowSuffixes.isEmpty)
        assert(cfg.branding.orderUrl(OrderPage.Guest("k")).contains("http://localhost:3000/#/order/k"))
        assert(cfg == MemoryConfig())
      }
    }

    "supports file-drop mail, offline sample company registry, and SMTP overrides" in {
      val fileEnv = Map(
        "PORT"             -> "9090",
        "COMPANY_REGISTRY" -> "sample",
        "MAIL"             -> "file",
        "MAIL_DIR"         -> "/tmp/dev-mail"
      )
      val smtpEnv = Map(
        "MAIL"                -> "smtp",
        "SMTP_HOST"           -> "localhost",
        "SMTP_PORT"           -> "1025",
        "SMTP_SECURITY"       -> "plain",
        "SMTP_PASSWORD"       -> "dev-secret",
        "MAIL_ALLOW_SUFFIXES" -> "@Local.Test, dev@example.com",
        "STOREFRONT_URL"      -> "http://localhost:3000/"
      )
      for
        fileRes <- (MemoryConfig.fromEnv(fileEnv)).either
        smtpRes <- (MemoryConfig.fromEnv(smtpEnv)).either
      yield
        val f = fileRes.toOption.get
        assert(f.http.port == 9090)
        assert(f.companyRegistry == CompanyRegistryMode.Sample)
        assert(f.mail.mode == DevMailMode.File(Paths.get("/tmp/dev-mail")))

        val s = smtpRes.toOption.get
        assert(s.mail.allowSuffixes == List("@local.test", "dev@example.com"))
        assert(s.branding.orderUrl(OrderPage.Account).contains("http://localhost:3000/#/account"))
        assert(
          s.mail.mode == DevMailMode.Smtp(
            mpbuilder.platform.mail.SmtpConfig("localhost", 1025, SmtpSecurity.Plain, password = Some("dev-secret"))
          )
        )
        assert(!s.toString.contains("dev-secret"))
    }
  }

  "DevPostgresConfig.fromEnv" - {
    "loads with zero environment variables pointing to local docker-compose PostgreSQL" in {
      (DevPostgresConfig.fromEnv(Map.empty)).either.map { res =>
        val cfg = res.toOption.get
        assert(cfg.db.url == DevPostgresConfig.DefaultLocalDbUrl)
        assert(cfg.db.user == "printcraft")
        assert(cfg.db.password == "printcraft")
        assert(cfg.db.maxPoolSize == 10)
        assert(cfg.seedDemoData)
        assert(cfg.mail.mode == DevMailMode.Log)
        assert(cfg == DevPostgresConfig())
        assert(!cfg.toString.contains("password=printcraft"))
        assert(cfg.toString.contains("password=***"))
      }
    }

    "respects SEED_DEMO_DATA=false and custom DATABASE_URL / SMTP settings" in {
      val env = Map(
        "DATABASE_URL"      -> "postgresql://127.0.0.1:5433/custom",
        "DATABASE_PASSWORD" -> "local-secret",
        "SEED_DEMO_DATA"    -> "false",
        "MAIL"              -> "smtp",
        "SMTP_HOST"         -> "localhost",
        "SMTP_PORT"         -> "1025",
        "SMTP_SECURITY"     -> "plain"
      )
      (DevPostgresConfig.fromEnv(env)).either.map { res =>
        val cfg = res.toOption.get
        assert(cfg.db.url == "postgresql://127.0.0.1:5433/custom")
        assert(!cfg.seedDemoData)
        assert(cfg.mail.mode.isInstanceOf[DevMailMode.Smtp])
        assert(!cfg.toString.contains("local-secret"))
      }
    }

    "rejects invalid SEED_DEMO_DATA and unknown COMPANY_REGISTRY" in {
      for
        badSeed <- (DevPostgresConfig.fromEnv(Map("SEED_DEMO_DATA" -> "nope"))).either
        badReg  <- (DevPostgresConfig.fromEnv(Map("COMPANY_REGISTRY" -> "magic"))).either
      yield
        assert(badSeed.left.exists(_.contains("SEED_DEMO_DATA")))
        assert(badReg.left.exists(_.contains("COMPANY_REGISTRY")))
    }
  }
