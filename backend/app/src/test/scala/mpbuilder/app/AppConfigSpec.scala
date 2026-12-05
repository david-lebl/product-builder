package mpbuilder.app

import kyo.*
import kyo.test.Test
import mpbuilder.platform.mail.SmtpSecurity

class AppConfigSpec extends Test[Any]:

  "AppConfig.load" - {
    "parses MAIL_ALLOW_SUFFIXES and ignores blank optional env vars from docker-compose" in {
      val env = Map(
        "MAIL"                -> "smtp",
        "SMTP_HOST"           -> "smtp.resend.com",
        "SMTP_PORT"           -> "587",
        "SMTP_SECURITY"       -> "starttls",
        "SMTP_USER"           -> "resend",
        "SMTP_PASSWORD"       -> "secret",
        "MAIL_FROM"           -> "orders@staging.example.com",
        "MAIL_REPLY_TO"       -> "",
        "STOREFRONT_URL"      -> "   ",
        "MAIL_ALLOW_SUFFIXES" -> " @Company.CZ, tester@gmail.com , , @company.cz ",
      )
      Abort.run[String](AppConfig.load(Nil, env)).map { res =>
        val cfg = res.value.get
        assert(cfg.mailAllowSuffixes == List("@company.cz", "tester@gmail.com"))
        assert(cfg.emailEnvelope.replyTo.isEmpty)
        assert(cfg.branding.accountUrl.isEmpty)
        cfg.mail match
          case MailMode.Smtp(smtp) =>
            assert(smtp.host == "smtp.resend.com")
            assert(smtp.port == 587)
            assert(smtp.security == SmtpSecurity.StartTls)
            assert(smtp.username.contains("resend"))
            assert(smtp.password.contains("secret"))
          case other =>
            fail(s"Expected MailMode.Smtp, got $other")
      }
    }

    "allows CLI flag --mail-allow-suffixes to override env and populates accountUrl from STOREFRONT_URL" in {
      val env = Map(
        "MAIL_ALLOW_SUFFIXES" -> "@env.example",
        "STOREFRONT_URL"      -> "https://staging.example.com/",
      )
      Abort.run[String](AppConfig.load(Seq("--mail-allow-suffixes=@cli.example"), env)).map { res =>
        val cfg = res.value.get
        assert(cfg.mailAllowSuffixes == List("@cli.example"))
        assert(cfg.branding.accountUrl.contains("https://staging.example.com/#/account"))
      }
    }
  }
