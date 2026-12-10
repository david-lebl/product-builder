package mpbuilder.app

import zio.*
import mpbuilder.testkit.ZSpec
import mpbuilder.platform.blob.GcsBlobConfig
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{SmtpConfig, SmtpSecurity}
import mpbuilder.platform.pdf.{PdfEngineMode, PdfRendererConfig}

import java.nio.file.Paths

object ConfigReadersSpec extends ZSpec:

  /** `parse` is pure (`Either`); lifted so the checks read as one `for`. */
  extension [E, A](result: Either[E, A]) private def either: UIO[Either[E, A]] = ZIO.succeed(result)

  "ConfigReaders.smtp" - {
    "applies default ports per security mode" in {
      for
        startTls <- (ConfigReaders.smtp.parse(Map("SMTP_HOST" -> "smtp.example.test"))).either
        tls      <- (
          ConfigReaders.smtp.parse(Map("SMTP_HOST" -> "smtp.example.test", "SMTP_SECURITY" -> "smtps"))
        ).either
        plain <- (
          ConfigReaders.smtp.parse(Map("SMTP_HOST" -> "localhost", "SMTP_SECURITY" -> "plain", "SMTP_PORT" -> "1025"))
        ).either
      yield
        assert(startTls.toOption.contains(SmtpConfig("smtp.example.test", 587, SmtpSecurity.StartTls)))
        assert(tls.toOption.contains(SmtpConfig("smtp.example.test", 465, SmtpSecurity.Tls)))
        assert(plain.toOption.contains(SmtpConfig("localhost", 1025, SmtpSecurity.Plain)))
    }

    "reads credentials and redacts the password in toString" in {
      val env =
        Map("SMTP_HOST" -> "h", "SMTP_PORT" -> "2525", "SMTP_USER" -> "mailer", "SMTP_PASSWORD" -> "super-secret")
      locally {
        val res = ConfigReaders.smtp.parse(env)
        val cfg = res.toOption.get
        assert(cfg.port == 2525)
        assert(cfg.username.contains("mailer"))
        assert(cfg.password.contains("super-secret"))
        assert(!cfg.toString.contains("super-secret"))
      }
    }

    "reports missing host, invalid port and unknown security together" in {
      locally {
        val res = ConfigReaders.smtp.parse(Map("SMTP_PORT" -> "70000", "SMTP_SECURITY" -> "ssl2"))
        val msg = res.left.toOption.get
        assert(msg.contains("SMTP_HOST"))
        assert(msg.contains("SMTP_PORT"))
        assert(msg.contains("SMTP_SECURITY"))
      }
    }
  }

  "ConfigReaders.db" - {
    "requires DATABASE_URL unless a local default is given, validates the pool size, redacts passwords" in {
      for
        missing <- (ConfigReaders.db().parse(Map.empty)).either
        badPool <- (
          ConfigReaders.db().parse(Map("DATABASE_URL" -> "postgresql://h:5432/db", "DATABASE_POOL_SIZE" -> "0"))
        ).either
        full <- (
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
          .either
        local <- (
          ConfigReaders.db(defaultUrl = Some("postgresql://localhost:5432/printcraft")).parse(Map.empty)
        ).either
      yield
        assert(missing.left.exists(_.contains("DATABASE_URL")))
        assert(badPool.left.exists(_.contains("DATABASE_POOL_SIZE")))
        assert(full.toOption.contains(DbConfig("postgresql://db:5432/printcraft", "app", "s3cr3t!", 16)))
        assert(!full.toOption.get.toString.contains("s3cr3t!"))
        assert(local.toOption.exists(_.url == "postgresql://localhost:5432/printcraft"))
    }

    "DbConfig.toString also redacts inline credentials embedded in the URL" in {
      val cfg = DbConfig("postgresql://admin:topsecret@db:5432/app", "admin", "topsecret")
      assert(!cfg.toString.contains("topsecret"))
      assert(cfg.toString.contains("postgresql://admin:***@db:5432/app"))
    }
  }

  "ConfigReaders.blobs" - {
    "defaults to local filesystem storage" in {
      locally {
        val res = ConfigReaders.blobs.parse(Map.empty)
        assert(res.toOption.contains(BlobConfig(BlobStorageMode.File(Paths.get("./data/blobs")))))
      }
    }

    "parses GCS configuration and redacts inline credentials JSON" in {
      val env = Map(
        "BLOB_STORAGE"         -> "gcs",
        "GCS_BUCKET"           -> "printcraft-prod-blobs",
        "GCS_PROJECT_ID"       -> "printcraft-gcp",
        "GCS_KEY_PREFIX"       -> "artwork",
        "GCS_CREDENTIALS_JSON" -> """{"private_key":"gcs-super-secret"}""",
        "GCS_ENDPOINT"         -> "http://localhost:4443"
      )
      locally {
        val res = ConfigReaders.blobs.parse(env)
        val cfg = res.toOption.get
        assert(
          cfg.mode == BlobStorageMode.Gcs(
            GcsBlobConfig(
              bucket = "printcraft-prod-blobs",
              projectId = Some("printcraft-gcp"),
              keyPrefix = Some("artwork"),
              credentialsFile = None,
              credentialsJson = Some("""{"private_key":"gcs-super-secret"}"""),
              endpoint = Some("http://localhost:4443")
            )
          )
        )
        assert(!cfg.toString.contains("gcs-super-secret"))
        assert(cfg.toString.contains("credentialsJson=***"))
      }
    }

    "requires GCS_BUCKET when BLOB_STORAGE=gcs and rejects unknown modes or conflicting credentials" in {
      for
        missingBucket <- (ConfigReaders.blobs.parse(Map("BLOB_STORAGE" -> "gcs"))).either
        unknownMode   <- (ConfigReaders.blobs.parse(Map("BLOB_STORAGE" -> "s3"))).either
        bothCreds     <- (
          ConfigReaders.blobs
            .parse(
              Map(
                "BLOB_STORAGE"         -> "gcs",
                "GCS_BUCKET"           -> "b",
                "GCS_CREDENTIALS_FILE" -> "/tmp/sa.json",
                "GCS_CREDENTIALS_JSON" -> "{}"
              )
            )
          )
          .either
      yield
        assert(missingBucket.left.exists(_.contains("GCS_BUCKET")))
        assert(unknownMode.left.exists(_.contains("BLOB_STORAGE")))
        assert(bothCreds.left.exists(_.contains("GCS_CREDENTIALS_FILE")))
    }
  }

  "ConfigReaders.pdf" - {
    "defaults to Auto mode and parses explicit Chromium/Ghostscript/ICC/Fonts settings" in {
      for
        defaultCfg <- (ConfigReaders.pdf.parse(Map.empty)).either
        customCfg  <- (
          ConfigReaders.pdf
            .parse(
              Map(
                "PDF_RENDERER"            -> "chromium",
                "CHROME_BIN"              -> "/usr/bin/chromium",
                "GS_BIN"                  -> "/usr/bin/gs",
                "PDF_ICC_DIR"             -> "/etc/icc",
                "PDF_FONTS_DIR"           -> "/etc/fonts/printcraft",
                "PDF_REQUIRE_GHOSTSCRIPT" -> "true",
                "PDF_ALLOW_REMOTE_FONTS"  -> "true",
                "PDF_TIMEOUT_SECONDS"     -> "120"
              )
            )
          )
          .either
        invalid <- (
          ConfigReaders.pdf.parse(Map("PDF_RENDERER" -> "unknown", "PDF_TIMEOUT_SECONDS" -> "0"))
        ).either
      yield
        assert(defaultCfg.toOption.contains(PdfRendererConfig()))
        assert(
          customCfg.toOption.contains(
            PdfRendererConfig(
              mode = PdfEngineMode.Chromium,
              chromeBin = Some(Paths.get("/usr/bin/chromium")),
              gsBin = Some(Paths.get("/usr/bin/gs")),
              iccDir = Some(Paths.get("/etc/icc")),
              fontsDir = Some(Paths.get("/etc/fonts/printcraft")),
              requireGhostscript = true,
              allowRemoteFonts = true,
              timeoutSeconds = 120
            )
          )
        )
        assert(invalid.left.exists(m => m.contains("PDF_RENDERER") && m.contains("PDF_TIMEOUT_SECONDS")))
    }
  }
