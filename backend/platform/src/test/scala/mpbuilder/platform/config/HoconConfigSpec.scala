package mpbuilder.platform
package config

import kyo.*
import kyo.test.*
import mpbuilder.platform.config.ConfigCodecs.given
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{SmtpConfig, SmtpSecurity}
import mpbuilder.shared.EmailAddress

import java.nio.file.{Path, Paths}

class HoconConfigSpec extends Test[Any]:

  final case class SampleCfg(
      host: String,
      port: Int,
      enabled: Boolean,
      email: EmailAddress,
      replyTo: Option[EmailAddress],
      dataDir: Path,
      timeout: Duration,
      tags: List[String],
      db: DbConfig,
      smtp: SmtpConfig,
  )

  private given Schema[SampleCfg] = Schema.derived

  private val baseHocon =
    """app {
      |  host = "0.0.0.0"
      |  host = ${?HOST}
      |  port = 8080
      |  port = ${?PORT}
      |  enabled = true
      |  enabled = ${?ENABLED}
      |  email = "orders@printcraft.demo"
      |  email = ${?MAIL_FROM}
      |  replyTo = null
      |  replyTo = ${?MAIL_REPLY_TO}
      |  dataDir = "./data/blobs"
      |  dataDir = ${?DATA_DIR}
      |  timeout = "20s"
      |  timeout = ${?TIMEOUT}
      |  tags = []
      |  tags = ${?TAGS}
      |  db {
      |    url = "postgresql://localhost:5432/printcraft"
      |    url = ${?DATABASE_URL}
      |    user = "printcraft"
      |    user = ${?DATABASE_USER}
      |    password = "secret-db-password"
      |    password = ${?DATABASE_PASSWORD}
      |    maxPoolSize = 10
      |    maxPoolSize = ${?DATABASE_POOL_SIZE}
      |  }
      |  smtp {
      |    host = "smtp.example.test"
      |    host = ${?SMTP_HOST}
      |    port = 587
      |    port = ${?SMTP_PORT}
      |    security = "starttls"
      |    security = ${?SMTP_SECURITY}
      |    username = null
      |    username = ${?SMTP_USER}
      |    password = null
      |    password = ${?SMTP_PASSWORD}
      |    timeout = "15s"
      |  }
      |}
      |""".stripMargin

  "HoconConfig" - {
    "decodes defaults, typed opaques, Path, Duration, DbConfig and SmtpConfig" in {
      Abort.run[String](HoconConfig.fromString[SampleCfg](baseHocon, path = "app")).map { res =>
        val cfg = res.value.getOrElse(fail(s"Unexpected failure: $res"))
        assert(cfg.host == "0.0.0.0")
        assert(cfg.port == 8080)
        assert(cfg.enabled)
        assert(cfg.email == EmailAddress.unsafe("orders@printcraft.demo"))
        assert(cfg.replyTo.isEmpty)
        assert(cfg.dataDir == Paths.get("./data/blobs"))
        assert(cfg.timeout == 20.seconds)
        assert(cfg.tags.isEmpty)
        assert(cfg.db.url == "postgresql://localhost:5432/printcraft")
        assert(cfg.db.maxPoolSize == 10)
        assert(!cfg.db.toString.contains("secret-db-password"))
        assert(cfg.db.toString.contains("password=***"))
        assert(cfg.smtp == SmtpConfig("smtp.example.test", 587, SmtpSecurity.StartTls, None, None, 15.seconds))
      }
    }

    "coerces ${?ENV_VAR} strings into numbers, booleans, Options (blank -> None), and comma-separated lists" in {
      val env = Map(
        "HOST"               -> "127.0.0.1",
        "PORT"               -> "9090",
        "ENABLED"            -> "false",
        "MAIL_FROM"          -> "billing@staging.cz",
        "MAIL_REPLY_TO"      -> "   ", // docker-compose empty var -> None
        "TAGS"               -> " @company.cz, tester@gmail.com , , @other.cz ",
        "DATABASE_POOL_SIZE" -> "25",
        "SMTP_PORT"          -> "465",
        "SMTP_SECURITY"      -> "tls",
        "SMTP_USER"          -> "resend",
        "SMTP_PASSWORD"      -> "re_secret",
      )
      Abort.run[String](HoconConfig.fromString[SampleCfg](baseHocon, env = env, path = "app")).map { res =>
        val cfg = res.value.getOrElse(fail(s"Unexpected failure: $res"))
        assert(cfg.host == "127.0.0.1")
        assert(cfg.port == 9090)
        assert(!cfg.enabled)
        assert(cfg.email == EmailAddress.unsafe("billing@staging.cz"))
        assert(cfg.replyTo.isEmpty)
        assert(cfg.tags == List("@company.cz", "tester@gmail.com", "@other.cz"))
        assert(cfg.db.maxPoolSize == 25)
        assert(cfg.smtp.port == 465)
        assert(cfg.smtp.security == SmtpSecurity.Tls)
        assert(cfg.smtp.username.contains("resend"))
        assert(cfg.smtp.password.contains("re_secret"))
      }
    }

    "fails with clear errors on missing section, invalid port, invalid email, invalid security, or non-numeric int" in {
      for
        missingSec  <- Abort.run[String](HoconConfig.fromString[SampleCfg](baseHocon, path = "nonexistent"))
        badPort     <- Abort.run[String](HoconConfig.fromString[SampleCfg](baseHocon, env = Map("PORT" -> "abc"), path = "app"))
        badSmtpPort <- Abort.run[String](HoconConfig.fromString[SampleCfg](baseHocon, env = Map("SMTP_PORT" -> "99999"), path = "app"))
        badEmail    <- Abort.run[String](HoconConfig.fromString[SampleCfg](baseHocon, env = Map("MAIL_FROM" -> "not-an-email"), path = "app"))
        badSec      <- Abort.run[String](HoconConfig.fromString[SampleCfg](baseHocon, env = Map("SMTP_SECURITY" -> "ssl2"), path = "app"))
        badPool     <- Abort.run[String](HoconConfig.fromString[SampleCfg](baseHocon, env = Map("DATABASE_POOL_SIZE" -> "0"), path = "app"))
      yield
        assert(missingSec.isFailure)
        assert(badPort.isFailure)
        assert(badSmtpPort.isFailure)
        assert(badEmail.isFailure)
        assert(badSec.isFailure)
        assert(badPool.isFailure)
    }
  }
