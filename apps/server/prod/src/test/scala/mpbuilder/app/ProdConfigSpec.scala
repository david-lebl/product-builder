package mpbuilder.app

import mpbuilder.notifications.OrderPage
import zio.*
import mpbuilder.testkit.ZSpec
import mpbuilder.platform.mail.SmtpSecurity

import java.nio.file.Paths

object ProdConfigSpec extends ZSpec:

  /** `parse` is pure (`Either`); lifted so the checks read as one `for`. */
  extension [E, A](result: Either[E, A]) private def either: UIO[Either[E, A]] = ZIO.succeed(result)

  private val baseEnv = Map("DATABASE_URL" -> "postgresql://postgres:5432/printcraft")

  "ProdConfig.fromEnv" - {
    "loads minimal required environment with clean production defaults" in {
      (ProdConfig.fromEnv(baseEnv)).either.map { res =>
        val cfg = res.toOption.get
        assert(cfg.http.host == "0.0.0.0")
        assert(cfg.http.port == 8080)
        assert(cfg.http.corsOrigin == "*")
        assert(cfg.db.url == "postgresql://postgres:5432/printcraft")
        assert(cfg.db.maxPoolSize == 10)
        assert(cfg.blobs == BlobConfig(BlobStorageMode.File(Paths.get("./data/blobs"))))
        assert(cfg.mail.mode == ProdMailMode.Log)
        assert(cfg.mail.allowSuffixes.isEmpty)
        assert(cfg.branding.storefrontUrl.isEmpty)
      }
    }

    "parses full staging/prod docker-compose environment and ignores blank optional vars" in {
      val env = Map(
        "HOST"                -> "0.0.0.0",
        "PORT"                -> "8080",
        "DATABASE_URL"        -> "postgresql://postgres:5432/printcraft",
        "DATABASE_USER"       -> "printcraft",
        "DATABASE_PASSWORD"   -> "db-super-secret",
        "DATABASE_POOL_SIZE"  -> "16",
        "BLOB_DIR"            -> "/data/blobs",
        "CORS_ORIGINS"        -> "https://shop.example.com",
        "MAIL"                -> "smtp",
        "SMTP_HOST"           -> "smtp.resend.com",
        "SMTP_PORT"           -> "587",
        "SMTP_SECURITY"       -> "starttls",
        "SMTP_USER"           -> "resend",
        "SMTP_PASSWORD"       -> "smtp-super-secret",
        "MAIL_FROM"           -> "orders@staging.example.com",
        "MAIL_FROM_NAME"      -> "PrintCraft Staging",
        "MAIL_REPLY_TO"       -> "",
        "STOREFRONT_URL"      -> "   ",
        "MAIL_ALLOW_SUFFIXES" -> " @Company.CZ, tester@gmail.com , , @company.cz "
      )
      (ProdConfig.fromEnv(env)).either.map { res =>
        val cfg = res.toOption.get
        assert(cfg.http.corsOrigin == "https://shop.example.com")
        assert(cfg.db.maxPoolSize == 16)
        assert(cfg.blobs.mode == BlobStorageMode.File(Paths.get("/data/blobs")))
        assert(cfg.mail.allowSuffixes == List("@company.cz", "tester@gmail.com"))
        assert(cfg.mail.envelope.from.email.value == "orders@staging.example.com")
        assert(cfg.mail.envelope.from.name.contains("PrintCraft Staging"))
        assert(cfg.mail.envelope.replyTo.isEmpty)
        assert(cfg.branding.storefrontUrl.isEmpty)
        cfg.mail.mode match
          case ProdMailMode.Smtp(smtp) =>
            assert(smtp.host == "smtp.resend.com")
            assert(smtp.port == 587)
            assert(smtp.security == SmtpSecurity.StartTls)
            assert(smtp.username.contains("resend"))
            assert(smtp.password.contains("smtp-super-secret"))
          case other =>
            fail(s"Expected ProdMailMode.Smtp, got $other")
        // Both DB and SMTP secrets must be redacted in toString
        val rendered = cfg.toString
        assert(!rendered.contains("db-super-secret"))
        assert(!rendered.contains("smtp-super-secret"))
        assert(rendered.contains("password=***"))
      }
    }

    "populates branding storefrontUrl from STOREFRONT_URL" in {
      val env = baseEnv + ("STOREFRONT_URL" -> "https://staging.example.com/")
      (ProdConfig.fromEnv(env)).either.map { res =>
        assert(res.toOption.get.branding.orderUrl(OrderPage.Account).contains("https://staging.example.com/#/account"))
      }
    }

    "supports GCS blob storage mode while keeping file as default" in {
      val env = baseEnv ++ Map(
        "BLOB_STORAGE"         -> "gcs",
        "GCS_BUCKET"           -> "printcraft-blobs",
        "GCS_KEY_PREFIX"       -> "prod",
        "GCS_CREDENTIALS_JSON" -> """{"private_key":"secret-sa-key"}"""
      )
      (ProdConfig.fromEnv(env)).either.map { res =>
        val cfg = res.toOption.get
        cfg.blobs.mode match
          case BlobStorageMode.Gcs(gcs) =>
            assert(gcs.bucket == "printcraft-blobs")
            assert(gcs.keyPrefix.contains("prod"))
          case other =>
            fail(s"Expected BlobStorageMode.Gcs, got $other")
        assert(!cfg.toString.contains("secret-sa-key"))
      }
    }

    "rejects missing DATABASE_URL, unknown MAIL modes (including file), and invalid settings" in {
      for
        noDb      <- (ProdConfig.fromEnv(Map.empty)).either
        fileMail  <- (ProdConfig.fromEnv(baseEnv + ("MAIL" -> "file"))).either
        multiCors <- (
          ProdConfig.fromEnv(baseEnv + ("CORS_ORIGINS" -> "https://a.test,https://b.test"))
        ).either
        badPort    <- (ProdConfig.fromEnv(baseEnv + ("PORT" -> "not-a-port"))).either
        portRange  <- (ProdConfig.fromEnv(baseEnv + ("PORT" -> "70000"))).either
        manyErrors <- (ProdConfig.fromEnv(Map("PORT" -> "x", "MAIL" -> "smtp", "MAIL_FROM" -> "nope"))).either
        smtpNoHost <- (ProdConfig.fromEnv(baseEnv + ("MAIL" -> "smtp"))).either
      yield
        assert(noDb.left.toOption.exists(_.contains("DATABASE_URL")))
        assert(fileMail.left.toOption.exists(_.contains("MAIL")))
        assert(multiCors.left.toOption.exists(_.contains("CORS_ORIGINS")))
        assert(badPort.left.toOption.exists(_.contains("PORT")))
        assert(portRange.left.toOption.exists(_.contains("1..65535")))
        // every invalid variable is reported at once, not just the first
        assert(
          manyErrors.left.toOption.exists(m =>
            List("DATABASE_URL", "PORT", "SMTP_HOST", "MAIL_FROM").forall(m.contains)
          )
        )
        assert(smtpNoHost.left.exists(_.contains("SMTP_HOST")))
    }
  }
