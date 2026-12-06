package mpbuilder.app

import kyo.*
import mpbuilder.app.http.HttpConfig
import mpbuilder.notifications.{NotificationChannel, NotificationSender}
import mpbuilder.notifications.email.{EmailEnvelopeConfig, EmailNotificationSender}
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.blob.{GcsBlobConfig, GcsBlobStorage, LocalFileBlobStorage}
import mpbuilder.platform.config.EnvReader
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{FilteredMailClient, MailClient, Mailbox, SmtpConfig, SmtpSecurity}
import mpbuilder.shared.{BlobError, BlobStorage, EmailAddress}

import java.nio.file.{InvalidPathException, Path, Paths}

/** Backing store for uploaded artwork bytes. */
enum BlobStorageMode:
  /** Local filesystem directory (`LocalFileBlobStorage`, default). */
  case File(dir: Path = Paths.get("./data/blobs"))

  /** Google Cloud Storage bucket (`GcsBlobStorage`). */
  case Gcs(config: GcsBlobConfig)

/** Where uploaded artwork bytes are stored and the URL prefix they are served under. */
final case class BlobConfig(
    mode: BlobStorageMode = BlobStorageMode.File(),
    publicBaseUrl: String = BlobConfig.DefaultPublicBaseUrl
):
  def makeStorage(maxBytes: Long)(using Frame): BlobStorage < (Sync & Scope & Abort[BlobError]) =
    mode match
      case BlobStorageMode.File(dir) =>
        new LocalFileBlobStorage(dir, Some(publicBaseUrl), maxBytes)
      case BlobStorageMode.Gcs(gcs) =>
        GcsBlobStorage.make(gcs, Some(publicBaseUrl), maxBytes)

object BlobConfig:
  val DefaultPublicBaseUrl: String = "/api/v1/blobs"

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

  given System.Parser[InvalidPathException, Path] =
    System.Parser(s => Result.catching[InvalidPathException](Paths.get(s)))

  given System.Parser[String, EmailAddress] =
    System.Parser(s => EmailAddress(s).fold(_ => Result.fail("invalid e-mail address"), Result.succeed))

  private def isPort(p: Int): Boolean = p >= 1 && p <= 65535

  private def port(key: String)(using Frame): EnvReader[Option[Int]] =
    EnvReader.optional[Int](key).ensure(_.forall(isPort), p => s"Invalid $key '${p.get}' (expected port 1..65535)")

  /** `HOST`, `PORT`, `CORS_ORIGINS` (`*` or exactly one origin). */
  def http(using Frame): EnvReader[HttpConfig] =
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
  def db(defaultUrl: Option[String] = None)(using Frame): EnvReader[DbConfig] =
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
  def gcs(using Frame): EnvReader[GcsBlobConfig] =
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

  /** `BLOB_STORAGE` (`file` default | `gcs`), `BLOB_DIR` (when `file`), `GCS_*` (when `gcs`), `BLOB_PUBLIC_BASE_URL`. */
  def blobs(using Frame): EnvReader[BlobConfig] =
    val defaultDir = BlobStorageMode.File().dir
    val mode       = EnvReader
      .oneOf("BLOB_STORAGE", "file")(
        "file" -> EnvReader.withDefault("BLOB_DIR", defaultDir).map(BlobStorageMode.File(_)),
        "gcs"  -> gcs.map(BlobStorageMode.Gcs(_))
      )
      .flatMap(identity)
    EnvReader.product[BlobConfig](
      (
        mode,
        EnvReader.withDefault("BLOB_PUBLIC_BASE_URL", BlobConfig.DefaultPublicBaseUrl)
      )
    )

  /** `SMTP_HOST` (required), `SMTP_SECURITY` (`starttls` | `tls` / `smtps` | `plain`), `SMTP_PORT` (defaults per security),
    * `SMTP_USER`, `SMTP_PASSWORD`.
    */
  def smtp(using Frame): EnvReader[SmtpConfig] =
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
  def envelope(using Frame): EnvReader[EmailEnvelopeConfig] =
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
  def mail[M](modes: (String, EnvReader[M])*)(using Frame): EnvReader[MailConfig[M]] =
    EnvReader.product[MailConfig[M]](
      (
        EnvReader.oneOf("MAIL", "log")(modes*).flatMap(identity),
        envelope,
        EnvReader.csv("MAIL_ALLOW_SUFFIXES").map(_.map(_.toLowerCase).distinct)
      )
    )

  /** `STOREFRONT_URL` → the account link in customer e-mails. */
  def branding(using Frame): EnvReader[BrandingSettings] =
    EnvReader.optional[String]("STOREFRONT_URL").map { url =>
      BrandingSettings(accountUrl = url.map(u => s"${u.stripSuffix("/")}/#/account"))
    }
