package mpbuilder.app
package dev

import mpbuilder.notifications.OrderPage
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import doobie.*
import doobie.implicits.*
import doobie.postgres.implicits.*
import doobie.generic.auto.*
import mpbuilder.testkit.*
import mpbuilder.platform.mail.SmtpSecurity

import java.nio.file.Paths

class DevConfigSpec extends CESpec:

  "MemoryConfig.fromEnv" - {
    "loads with zero environment variables using sensible local defaults" in {
      IO.pure(MemoryConfig.fromEnv(Map.empty)).map { res =>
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
        fileRes <- IO.pure(MemoryConfig.fromEnv(fileEnv))
        smtpRes <- IO.pure(MemoryConfig.fromEnv(smtpEnv))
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
      IO.pure(DevPostgresConfig.fromEnv(Map.empty)).map { res =>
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
      IO.pure(DevPostgresConfig.fromEnv(env)).map { res =>
        val cfg = res.toOption.get
        assert(cfg.db.url == "postgresql://127.0.0.1:5433/custom")
        assert(!cfg.seedDemoData)
        assert(cfg.mail.mode.isInstanceOf[DevMailMode.Smtp])
        assert(!cfg.toString.contains("local-secret"))
      }
    }

    "rejects invalid SEED_DEMO_DATA and unknown COMPANY_REGISTRY" in {
      for
        badSeed <- IO.pure(DevPostgresConfig.fromEnv(Map("SEED_DEMO_DATA" -> "nope")))
        badReg  <- IO.pure(DevPostgresConfig.fromEnv(Map("COMPANY_REGISTRY" -> "magic")))
      yield
        assert(badSeed.left.exists(_.contains("SEED_DEMO_DATA")))
        assert(badReg.left.exists(_.contains("COMPANY_REGISTRY")))
    }
  }
