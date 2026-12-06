package mpbuilder.app

import kyo.*
import kyo.test.*
import mpbuilder.platform.mail.SmtpSecurity
import mpbuilder.shared.EmailAddress

import java.nio.file.Paths
import scala.io.Source

class ProdConfigSpec extends Test[Any]:

  private val prodHocon: String =
    val stream = getClass.getClassLoader.getResourceAsStream("application.conf")
    require(stream != null, "application.conf resource must exist in backend/app")
    val src = Source.fromInputStream(stream, "UTF-8")
    try src.mkString
    finally src.close()

  private val requiredDbEnv: Map[String, String] = Map(
    "DATABASE_URL"      -> "postgresql://postgres:5432/printcraft",
    "DATABASE_USER"     -> "printcraft",
    "DATABASE_PASSWORD" -> "super-db-secret",
  )

  "ProdConfig" - {
    "loads staging/production docker-compose env vars with blank optional values and redacts secrets" in {
      val env = requiredDbEnv ++ Map(
        "HOST"                -> "0.0.0.0",
        "PORT"                -> "8080",
        "DATABASE_POOL_SIZE"  -> "16",
        "BLOB_DIR"            -> "/data/blobs",
        "BLOB_PUBLIC_BASE_URL" -> "/api/v1/blobs",
        "CORS_ORIGINS"        -> "*",
        "MAIL"                -> "smtp",
        "SMTP_HOST"           -> "smtp.resend.com",
        "SMTP_PORT"           -> "587",
        "SMTP_SECURITY"       -> "starttls",
        "SMTP_USER"           -> "resend",
        "SMTP_PASSWORD"       -> "re_super_secret",
        "MAIL_FROM"           -> "orders@staging.example.com",
        "MAIL_FROM_NAME"      -> "PrintCraft Staging",
        "MAIL_REPLY_TO"       -> "",
        "STOREFRONT_URL"      -> "   ",
        "MAIL_ALLOW_SUFFIXES" -> " @Company.CZ, tester@gmail.com , , @company.cz ",
      )
      Abort.run[String](ProdConfig.fromHocon(prodHocon, env)).map { res =>
        val cfg = res.value.getOrElse(fail(s"Unexpected failure: $res"))
        assert(cfg.http.host == "0.0.0.0")
        assert(cfg.http.port == 8080)
        assert(cfg.http.corsOrigin == "*")
        assert(cfg.db.url == "postgresql://postgres:5432/printcraft")
        assert(cfg.db.maxPoolSize == 16)
        assert(cfg.blobs.dir == Paths.get("/data/blobs"))
        assert(cfg.mail.mode == ProdMailMode.Smtp)
        assert(cfg.mail.from == EmailAddress.unsafe("orders@staging.example.com"))
        assert(cfg.mail.replyTo.isEmpty)
        assert(cfg.mail.allowSuffixes == List("@company.cz", "tester@gmail.com"))
        assert(cfg.branding.accountUrl.isEmpty)
        val smtp = cfg.mail.smtp.toSmtpConfig
        assert(smtp.host == "smtp.resend.com")
        assert(smtp.port == 587)
        assert(smtp.security == SmtpSecurity.StartTls)
        assert(smtp.username.contains("resend"))
        assert(smtp.password.contains("re_super_secret"))
        // Secrets must be redacted in toString
        val rendered = cfg.toString
        assert(!rendered.contains("super-db-secret"))
        assert(!rendered.contains("re_super_secret"))
        assert(rendered.contains("password=***"))
      }
    }

    "supports MAIL=log with blank SMTP_HOST and populates branding.accountUrl from STOREFRONT_URL" in {
      val env = requiredDbEnv ++ Map(
        "MAIL"           -> "log",
        "SMTP_HOST"      -> "",
        "STOREFRONT_URL" -> "https://staging.example.com/",
      )
      Abort.run[String](ProdConfig.fromHocon(prodHocon, env)).map { res =>
        val cfg = res.value.getOrElse(fail(s"Unexpected failure: $res"))
        assert(cfg.mail.mode == ProdMailMode.Log)
        assert(cfg.branding.accountUrl.contains("https://staging.example.com/#/account"))
      }
    }

    "applies default SMTP port per security mode when SMTP_PORT is omitted" in {
      for
        tls   <- Abort.run[String](ProdConfig.fromHocon(prodHocon, requiredDbEnv ++ Map("MAIL" -> "smtp", "SMTP_HOST" -> "h", "SMTP_SECURITY" -> "tls")))
        plain <- Abort.run[String](ProdConfig.fromHocon(prodHocon, requiredDbEnv ++ Map("MAIL" -> "smtp", "SMTP_HOST" -> "h", "SMTP_SECURITY" -> "plain")))
      yield
        assert(tls.value.get.mail.smtp.toSmtpConfig.port == 465)
        assert(plain.value.get.mail.smtp.toSmtpConfig.port == 25)
    }

    "rejects missing DATABASE_URL, missing SMTP_HOST when MAIL=smtp, dev-only MAIL=file, bad port, and multi-origin CORS" in {
      for
        noDb       <- Abort.run[String](ProdConfig.fromHocon(prodHocon, Map.empty))
        noSmtpHost <- Abort.run[String](ProdConfig.fromHocon(prodHocon, requiredDbEnv ++ Map("MAIL" -> "smtp")))
        fileMail   <- Abort.run[String](ProdConfig.fromHocon(prodHocon, requiredDbEnv ++ Map("MAIL" -> "file")))
        badPort    <- Abort.run[String](ProdConfig.fromHocon(prodHocon, requiredDbEnv ++ Map("PORT" -> "70000")))
        multiCors  <- Abort.run[String](ProdConfig.fromHocon(prodHocon, requiredDbEnv ++ Map("CORS_ORIGINS" -> "https://a.cz,https://b.cz")))
      yield
        assert(noDb.isFailure)
        assert(noSmtpHost.isFailure)
        assert(fileMail.isFailure)
        assert(badPort.isFailure)
        assert(multiCors.isFailure)
    }
  }
