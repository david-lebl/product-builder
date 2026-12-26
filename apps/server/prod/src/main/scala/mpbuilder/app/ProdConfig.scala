package mpbuilder.app

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.app.http.HttpConfig
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.config.EnvReader
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.SmtpConfig
import mpbuilder.shared.*

/** Outbound mail delivery supported by the production binary (no file drop). */
enum ProdMailMode:
  /** Written to the server log (staging smoke tests before SMTP is configured). */
  case Log

  /** Sent over SMTP (optionally restricted by `MAIL_ALLOW_SUFFIXES` on staging). */
  case Smtp(config: SmtpConfig)

/** Production server configuration: PostgreSQL + blob storage (local filesystem or GCS) + ARES company registry.
  *
  * Impossible states are unrepresentable: `db` is mandatory, and there is no in-memory storage, offline company
  * registry, file-drop mail or demo-data seeding.
  */
final case class ProdConfig(
    http: HttpConfig,
    db: DbConfig,
    blobs: BlobConfig,
    mail: MailConfig[ProdMailMode],
    branding: BrandingSettings,
    pdf: PlatformPdfWiring.PdfConfig = PlatformPdfWiring.defaultPdfConfig
)

object ProdConfig:

  def reader: EnvReader[ProdConfig] =
    EnvReader.product[ProdConfig](
      (
        ConfigReaders.http,
        ConfigReaders.db(),
        ConfigReaders.blobs,
        ConfigReaders.mail(
          "log"  -> EnvReader.succeed(ProdMailMode.Log),
          "smtp" -> ConfigReaders.smtp.map(ProdMailMode.Smtp(_))
        ),
        ConfigReaders.branding(),
        ConfigReaders.pdf
      )
    )

  def fromEnv(env: Map[String, String]): Either[String, ProdConfig] = reader.parse(env)

  def load: EitherT[IO, String, ProdConfig] = reader.load
