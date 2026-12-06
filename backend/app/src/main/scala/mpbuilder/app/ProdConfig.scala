package mpbuilder.app

import kyo.*
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.HttpConfig
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.notifications.email.EmailEnvelopeConfig
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.config.EnvReader
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.SmtpConfig

import java.nio.file.Path

/** Outbound mail delivery supported by the production binary. */
enum ProdMailMode:
  /** Written to the server log (useful for staging smoke tests before SMTP is configured). */
  case Log
  /** Sent over SMTP (with optional `mailAllowSuffixes` recipient filter for staging). */
  case Smtp(config: SmtpConfig)

/** Production server configuration: PostgreSQL + local-filesystem blobs + ARES company registry.
  *
  * Impossible states are unrepresentable: `db` is mandatory, there is no in-memory storage mode,
  * no offline company registry, no file-drop mail client, and no demo-user seeder toggle.
  */
final case class ProdConfig(
    http: HttpConfig,
    db: DbConfig,
    blobDir: Path,
    blobPublicBaseUrl: String,
    mail: ProdMailMode,
    emailEnvelope: EmailEnvelopeConfig = EmailEnvelopeConfig(),
    mailAllowSuffixes: List[String] = Nil,
    branding: BrandingSettings = BrandingSettings(),
    /** Static code-level policies (not env-configured). */
    artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
    uploadRateLimit: RateLimit = RateLimit.uploads,
    sessionRateLimit: RateLimit = RateLimit.guestSessions,
):
  override def toString: String =
    val allowStr = if mailAllowSuffixes.nonEmpty then s", mailAllowSuffixes=${mailAllowSuffixes.mkString(",")}" else ""
    s"ProdConfig(http=$http, db=$db, blobDir=$blobDir, mail=$mail$allowStr)"

object ProdConfig:

  private val mailReader: EnvReader[ProdMailMode] =
    EnvReader.oneOf("MAIL", "log")("log" -> "log", "smtp" -> "smtp").flatMap {
      case "log"  => EnvReader.succeed(ProdMailMode.Log)
      case "smtp" => SmtpConfig.reader.map(ProdMailMode.Smtp(_))
    }

  val reader: EnvReader[ProdConfig] =
    EnvReader.map8(
      ConfigReaders.http(),
      DbConfig.reader(),
      EnvReader.path("BLOB_DIR", "./data/blobs"),
      EnvReader.withDefault("BLOB_PUBLIC_BASE_URL", "/api/v1/blobs"),
      mailReader,
      EmailEnvelopeConfig.reader,
      ConfigReaders.mailAllowSuffixes,
      ConfigReaders.branding,
    )(ProdConfig(_, _, _, _, _, _, _, _))

  def fromEnv(env: Map[String, String])(using Frame): ProdConfig < Abort[String] =
    reader.parse(env)

  def load(using Frame): ProdConfig < (Sync & Abort[String]) =
    reader.load
