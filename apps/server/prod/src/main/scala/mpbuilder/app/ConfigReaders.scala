package mpbuilder.app

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import ciris.{ConfigDecoder, ConfigError}
import mpbuilder.app.http.HttpConfig
import mpbuilder.notifications.{NotificationChannel, NotificationSender}
import mpbuilder.notifications.email.{EmailEnvelopeConfig, EmailNotificationSender}
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.blob.{GcsBlobConfig, GcsBlobStorage, LocalFileBlobStorage}
import mpbuilder.platform.config.EnvReader
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{FilteredMailClient, MailClient, Mailbox, SmtpConfig, SmtpSecurity}
import mpbuilder.platform.pdf.{PdfEngineMode, PdfRendererConfig}
import mpbuilder.shared.{BlobError, BlobStorage, EmailAddress}

import java.nio.file.{Path, Paths}

/** Backing store for uploaded artwork bytes. */
enum BlobStorageMode:
  /** Local filesystem directory (`LocalFileBlobStorage`, default). */
  case File(dir: Path = Paths.get("./data/blobs"))

  /** Google Cloud Storage bucket (`GcsBlobStorage`). */
  case Gcs(config: GcsBlobConfig)

/** Where uploaded artwork bytes are stored (download URLs are derived from keys by the HTTP layer). */
final case class BlobConfig(mode: BlobStorageMode = BlobStorageMode.File()):
  /** The store for the lifetime of the resource (a GCS client that cannot be built fails it). */
  def makeStorage: Resource[IO, BlobStorage] =
    mode match
      case BlobStorageMode.File(dir) => Resource.pure(new LocalFileBlobStorage(dir))
      case BlobStorageMode.Gcs(gcs)  => GcsBlobStorage.make(gcs)

/** Outbound customer e-mail: a delivery `mode` (each entrypoint defines which modes it supports), the envelope, and an
  * optional recipient allow-list (staging: only deliver to `@company.cz` / named testers).
  */
final case class MailConfig[+Mode](
    mode: Mode,
    envelope: EmailEnvelopeConfig = EmailEnvelopeConfig(),
    allowSuffixes: List[String] = Nil
):
  /** The notification sender for this config: `client(mode)` is the transport, or `None` to only log messages. */
  def notificationSender(client: Mode => Option[MailClient]): NotificationSender =
    client(mode) match
      case None    => NotificationSender.logging
      case Some(c) =>
        val sender = new EmailNotificationSender(FilteredMailClient.wrap(c, allowSuffixes), envelope)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> sender))

/** The ONE place that maps environment variables onto typed configuration (prod and dev entrypoints).
  * Platform and adapter config types (`DbConfig`, `SmtpConfig`, `EmailEnvelopeConfig`, …) know nothing about env names;
  * defaults come from those case classes so they are declared once.
  */
object ConfigReaders:

  given ConfigDecoder[String, Path] =
    ConfigDecoder[String].mapEither((key, s) =>
      scala.util.Try(Paths.get(s)).toEither.left.map(_ => ConfigError(s"invalid path '$s'"))
    )

  given ConfigDecoder[String, EmailAddress] =
    ConfigDecoder[String].mapEither((key, s) =>
      EmailAddress(s).toEither.left.map(_ => ConfigError("invalid e-mail address"))
    )

  private def isPort(p: Int): Boolean = p >= 1 && p <= 65535

  private def port(key: String): EnvReader[Option[Int]] =
    EnvReader.optional[Int](key).ensure(_.forall(isPort), p => s"Invalid $key '${p.get}' (expected port 1..65535)")

  /** `HOST`, `PORT`, `CORS_ORIGINS` (`*` or exactly one origin). */
  def http: EnvReader[HttpConfig] =
    val defaults = HttpConfig()
    val cors     = EnvReader.csv("CORS_ORIGINS").flatMap {
      case Nil           => EnvReader.succeed(defaults.corsOrigin)
      case single :: Nil => EnvReader.succeed(single)
      case many          => EnvReader.fail(s"CORS_ORIGINS accepts `*` or a single origin, got: ${many.mkString(", ")}")
    }
    EnvReader.product[HttpConfig](
      (
        EnvReader.withDefault("HOST", defaults.host),
        port("PORT").map(_.getOrElse(defaults.port)),
        cors
      )
    )

  /** `DATABASE_URL` (required unless `defaultUrl` is given), `DATABASE_USER`, `DATABASE_PASSWORD`, `DATABASE_POOL_SIZE`. */
  def db(defaultUrl: Option[String] = None): EnvReader[DbConfig] =
    val url =
      defaultUrl.fold(EnvReader.required[String]("DATABASE_URL", "e.g. postgresql://localhost:5432/printcraft"))(
        EnvReader.withDefault("DATABASE_URL", _)
      )
    EnvReader.product[DbConfig](
      (
        url,
        EnvReader.withDefault("DATABASE_USER", "printcraft"),
        EnvReader.withDefault("DATABASE_PASSWORD", "printcraft"),
        EnvReader
          .withDefault("DATABASE_POOL_SIZE", 10)
          .ensure(_ > 0, n => s"Invalid DATABASE_POOL_SIZE '$n' (expected positive integer)")
      )
    )

  /** `GCS_BUCKET` (required), `GCS_PROJECT_ID`, `GCS_KEY_PREFIX`, `GCS_CREDENTIALS_FILE`, `GCS_CREDENTIALS_JSON`,
    * `GCS_ENDPOINT`.
    */
  def gcs: EnvReader[GcsBlobConfig] =
    EnvReader
      .product[GcsBlobConfig](
        (
          EnvReader.required[String]("GCS_BUCKET", "required when BLOB_STORAGE=gcs"),
          EnvReader.optional[String]("GCS_PROJECT_ID"),
          EnvReader.optional[String]("GCS_KEY_PREFIX"),
          EnvReader.optional[Path]("GCS_CREDENTIALS_FILE"),
          EnvReader.optional[String]("GCS_CREDENTIALS_JSON"),
          EnvReader.optional[String]("GCS_ENDPOINT")
        )
      )
      .ensure(
        c => !(c.credentialsFile.isDefined && c.credentialsJson.isDefined),
        _ => "Set at most one of GCS_CREDENTIALS_FILE or GCS_CREDENTIALS_JSON"
      )

  /** `BLOB_STORAGE` (`file` default | `gcs`), `BLOB_DIR` (when `file`), `GCS_*` (when `gcs`). */
  def blobs: EnvReader[BlobConfig] =
    val defaultDir = BlobStorageMode.File().dir
    EnvReader
      .oneOf("BLOB_STORAGE", "file")(
        "file" -> EnvReader.withDefault("BLOB_DIR", defaultDir).map(BlobStorageMode.File(_)),
        "gcs"  -> gcs.map(BlobStorageMode.Gcs(_))
      )
      .flatMap(identity)
      .map(BlobConfig(_))

  /** `SMTP_HOST` (required), `SMTP_SECURITY` (`starttls` | `tls` / `smtps` | `plain`), `SMTP_PORT` (defaults per security),
    * `SMTP_USER`, `SMTP_PASSWORD`.
    */
  def smtp: EnvReader[SmtpConfig] =
    val security = EnvReader.oneOf("SMTP_SECURITY", "starttls")(
      "starttls" -> SmtpSecurity.StartTls,
      "tls"      -> SmtpSecurity.Tls,
      "smtps"    -> SmtpSecurity.Tls,
      "plain"    -> SmtpSecurity.Plain
    )
    EnvReader
      .product[(String, SmtpSecurity, Option[Int], Option[String], Option[String])](
        (
          EnvReader.required[String]("SMTP_HOST", "required when MAIL=smtp"),
          security,
          port("SMTP_PORT"),
          EnvReader.optional[String]("SMTP_USER"),
          EnvReader.optional[String]("SMTP_PASSWORD")
        )
      )
      .map((host, sec, port, user, password) => SmtpConfig(host, port.getOrElse(sec.defaultPort), sec, user, password))

  /** `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO`. */
  def envelope: EnvReader[EmailEnvelopeConfig] =
    val defaults = EmailEnvelopeConfig()
    EnvReader
      .product[(EmailAddress, String, Option[EmailAddress])](
        (
          EnvReader.withDefault("MAIL_FROM", defaults.from.email),
          EnvReader.withDefault("MAIL_FROM_NAME", defaults.from.name.getOrElse("")),
          EnvReader.optional[EmailAddress]("MAIL_REPLY_TO")
        )
      )
      .map((from, name, replyTo) => EmailEnvelopeConfig(Mailbox(from, Some(name)), replyTo))

  /** `MAIL` picks the delivery mode among `modes` (default `log`), plus the envelope and `MAIL_ALLOW_SUFFIXES`. */
  def mail[M](modes: (String, EnvReader[M])*): EnvReader[MailConfig[M]] =
    EnvReader.product[MailConfig[M]](
      (
        EnvReader.oneOf("MAIL", "log")(modes*).flatMap(identity),
        envelope,
        EnvReader.csv("MAIL_ALLOW_SUFFIXES").map(_.map(_.toLowerCase).distinct)
      )
    )

  /** `STOREFRONT_URL` → the order links in customer e-mails (*My account*, or a guest order's own page); without it
    * (and without a `defaultUrl`) e-mails carry no links.
    */
  def branding(defaultUrl: Option[String] = None): EnvReader[BrandingSettings] =
    EnvReader.optional[String]("STOREFRONT_URL").map(url => BrandingSettings(storefrontUrl = url.orElse(defaultUrl)))

  /** Manufacturing PDF pipeline config: `PDF_RENDERER` (`auto` default | `chromium` | `jvm` | `stub`),
    * `CHROME_BIN`, `GS_BIN`, `PDF_ICC_DIR`, `PDF_FONTS_DIR`, `PDF_REQUIRE_GHOSTSCRIPT`, `PDF_ALLOW_REMOTE_FONTS`,
    * `PDF_TIMEOUT_SECONDS`.
    */
  def pdf: EnvReader[PdfRendererConfig] =
    val defaults = PdfRendererConfig()
    val mode     = EnvReader.oneOf("PDF_RENDERER", "auto")(
      "auto"     -> PdfEngineMode.Auto,
      "chromium" -> PdfEngineMode.Chromium,
      "jvm"      -> PdfEngineMode.JvmOnly,
      "stub"     -> PdfEngineMode.Stub
    )
    EnvReader.product[PdfRendererConfig](
      (
        mode,
        EnvReader.optional[Path]("CHROME_BIN"),
        EnvReader.optional[Path]("GS_BIN"),
        EnvReader.optional[Path]("PDF_ICC_DIR"),
        EnvReader.optional[Path]("PDF_FONTS_DIR"),
        EnvReader.withDefault("PDF_REQUIRE_GHOSTSCRIPT", defaults.requireGhostscript),
        EnvReader.withDefault("PDF_ALLOW_REMOTE_FONTS", defaults.allowRemoteFonts),
        EnvReader
          .withDefault("PDF_TIMEOUT_SECONDS", defaults.timeoutSeconds)
          .ensure(_ > 0, n => s"Invalid PDF_TIMEOUT_SECONDS '$n' (expected positive integer)")
      )
    )
