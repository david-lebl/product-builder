package mpbuilder.app

import kyo.*
import kyo.test.Test
import mpbuilder.platform.blob.GcsBlobConfig
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{SmtpConfig, SmtpSecurity}
import mpbuilder.platform.pdf.{PdfEngineMode, PdfRendererConfig}

import java.nio.file.Paths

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

  "ConfigReaders.blobs" - {
    "defaults to local filesystem storage" in {
      Abort.run[String](ConfigReaders.blobs.parse(Map.empty)).map { res =>
        assert(res.value.contains(BlobConfig(BlobStorageMode.File(Paths.get("./data/blobs")))))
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
      Abort.run[String](ConfigReaders.blobs.parse(env)).map { res =>
        val cfg = res.value.get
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
        missingBucket <- Abort.run[String](ConfigReaders.blobs.parse(Map("BLOB_STORAGE" -> "gcs")))
        unknownMode   <- Abort.run[String](ConfigReaders.blobs.parse(Map("BLOB_STORAGE" -> "s3")))
        bothCreds     <- Abort.run[String](
          ConfigReaders.blobs.parse(
            Map(
              "BLOB_STORAGE"         -> "gcs",
              "GCS_BUCKET"           -> "b",
              "GCS_CREDENTIALS_FILE" -> "/tmp/sa.json",
              "GCS_CREDENTIALS_JSON" -> "{}"
            )
          )
        )
      yield
        assert(missingBucket.failure.exists(_.contains("GCS_BUCKET")))
        assert(unknownMode.failure.exists(_.contains("BLOB_STORAGE")))
        assert(bothCreds.failure.exists(_.contains("GCS_CREDENTIALS_FILE")))
    }
  }

  "ConfigReaders.pdf" - {
    "defaults to Auto mode and parses explicit Chromium/Ghostscript/ICC/Fonts settings" in {
      for
        defaultCfg <- Abort.run[String](ConfigReaders.pdf.parse(Map.empty))
        customCfg  <- Abort.run[String](
          ConfigReaders.pdf.parse(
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
        invalid <- Abort.run[String](
          ConfigReaders.pdf.parse(Map("PDF_RENDERER" -> "unknown", "PDF_TIMEOUT_SECONDS" -> "0"))
        )
      yield
        assert(defaultCfg.value.contains(PdfRendererConfig()))
        assert(
          customCfg.value.contains(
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
        assert(invalid.failure.exists(m => m.contains("PDF_RENDERER") && m.contains("PDF_TIMEOUT_SECONDS")))
    }
  }
