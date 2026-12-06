package mpbuilder.app
package dev

import kyo.*
import kyo.test.*
import mpbuilder.platform.mail.SmtpSecurity

import java.nio.file.Paths
import scala.io.Source

class DevConfigSpec extends Test[Any]:

  private val devHocon: String =
    // Read app-dev's own application.conf (ignoring backend/app's application.conf on the classpath)
    val urls = getClass.getClassLoader.getResources("application.conf")
    val contents = Iterator
      .continually(if urls.hasMoreElements then Some(urls.nextElement()) else None)
      .takeWhile(_.isDefined)
      .flatten
      .map { url =>
        val src = Source.fromURL(url, "UTF-8")
        try src.mkString
        finally src.close()
      }
      .toList
    contents.find(_.contains("dev-postgres")).getOrElse(sys.error("Could not find app-dev application.conf"))

  "MemoryConfig" - {
    "loads defaults and supports file / smtp mail and companyRegistry overrides" in {
      val fileEnv = Map(
        "PORT"             -> "8090",
        "COMPANY_REGISTRY" -> "sample",
        "MAIL"             -> "file",
        "MAIL_DIR"         -> "/tmp/dev-mail",
      )
      val mailpitEnv = Map(
        "MAIL"          -> "smtp",
        "SMTP_HOST"     -> "localhost",
        "SMTP_PORT"     -> "1025",
        "SMTP_SECURITY" -> "plain",
      )
      for
        defaults <- Abort.run[String](MemoryConfig.fromHocon(devHocon))
        fileCfg  <- Abort.run[String](MemoryConfig.fromHocon(devHocon, fileEnv))
        smtpCfg  <- Abort.run[String](MemoryConfig.fromHocon(devHocon, mailpitEnv))
      yield
        val d = defaults.value.getOrElse(fail(s"Unexpected defaults failure: $defaults"))
        assert(d.http.port == 8080)
        assert(d.companyRegistry == CompanyRegistryMode.Ares)
        assert(d.mail.mode == DevMailMode.Log)

        val f = fileCfg.value.getOrElse(fail(s"Unexpected file failure: $fileCfg"))
        assert(f.http.port == 8090)
        assert(f.companyRegistry == CompanyRegistryMode.Sample)
        assert(f.mail.mode == DevMailMode.File)
        assert(f.mail.fileDir == Paths.get("/tmp/dev-mail"))

        val s = smtpCfg.value.getOrElse(fail(s"Unexpected smtp failure: $smtpCfg"))
        assert(s.mail.mode == DevMailMode.Smtp)
        val smtp = s.mail.smtp.toSmtpConfig
        assert(smtp.host == "localhost")
        assert(smtp.port == 1025)
        assert(smtp.security == SmtpSecurity.Plain)
    }
  }

  "DevPostgresConfig" - {
    "loads local Postgres defaults, respects SEED_DEMO_DATA=false, and redacts password" in {
      val env = Map(
        "DATABASE_URL"      -> "postgresql://localhost:5433/printcraft",
        "DATABASE_PASSWORD" -> "dev-secret-pass",
        "SEED_DEMO_DATA"    -> "false",
      )
      Abort.run[String](DevPostgresConfig.fromHocon(devHocon, env)).map { res =>
        val cfg = res.value.getOrElse(fail(s"Unexpected failure: $res"))
        assert(cfg.db.url == "postgresql://localhost:5433/printcraft")
        assert(!cfg.seedDemoData)
        assert(!cfg.toString.contains("dev-secret-pass"))
        assert(cfg.toString.contains("password=***"))
      }
    }

    "rejects invalid SEED_DEMO_DATA or unknown companyRegistry" in {
      for
        badSeed <- Abort.run[String](DevPostgresConfig.fromHocon(devHocon, Map("SEED_DEMO_DATA" -> "maybe")))
        badReg  <- Abort.run[String](DevPostgresConfig.fromHocon(devHocon, Map("COMPANY_REGISTRY" -> "unknown")))
      yield
        assert(badSeed.isFailure)
        assert(badReg.isFailure)
    }
  }
