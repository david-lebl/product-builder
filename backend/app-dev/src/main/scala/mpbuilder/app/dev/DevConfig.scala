package mpbuilder.app
package dev

import kyo.*
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.HttpConfig
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.notifications.email.EmailEnvelopeConfig
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.config.EnvReader
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.SmtpConfig

import java.nio.file.{Path, Paths}

/** Where IČO / DIČ company autofill looks companies up in local dev / tests. */
enum CompanyRegistryMode:
  /** The real ARES registry (cached). */
  case Ares
  /** Offline demo fixtures (`SampleCompanyRegistry`) — tests and air-gapped development. */
  case Sample

/** Where customer e-mails go in local dev. */
enum DevMailMode:
  /** Written to the server log (default). */
  case Log
  /** Written as `.eml` + `.html` files into a folder, to open in a browser or mail client. */
  case File(dir: Path)
  /** Sent over SMTP (e.g. local Mailpit catcher or staging relay). */
  case Smtp(config: SmtpConfig)

private[dev] object DevConfigReaders:
  val companyRegistry: EnvReader[CompanyRegistryMode] =
    EnvReader.oneOf("COMPANY_REGISTRY", CompanyRegistryMode.Ares)(
      "ares"   -> CompanyRegistryMode.Ares,
      "sample" -> CompanyRegistryMode.Sample,
    )

  val mail: EnvReader[DevMailMode] =
    EnvReader.oneOf("MAIL", "log")("log" -> "log", "file" -> "file", "smtp" -> "smtp").flatMap {
      case "log"  => EnvReader.succeed(DevMailMode.Log)
      case "file" => EnvReader.path("MAIL_DIR", "./data/mail").map(DevMailMode.File(_))
      case "smtp" => SmtpConfig.reader.map(DevMailMode.Smtp(_))
    }

/** Configuration for zero-DB in-memory local API development (`MemoryMain`).
  * Zero environment variables are required to run.
  */
final case class MemoryConfig(
    http: HttpConfig = HttpConfig(),
    blobPublicBaseUrl: String = "/api/v1/blobs",
    companyRegistry: CompanyRegistryMode = CompanyRegistryMode.Ares,
    mail: DevMailMode = DevMailMode.Log,
    emailEnvelope: EmailEnvelopeConfig = EmailEnvelopeConfig(),
    mailAllowSuffixes: List[String] = Nil,
    branding: BrandingSettings = BrandingSettings(),
    artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
    uploadRateLimit: RateLimit = RateLimit.uploads,
    sessionRateLimit: RateLimit = RateLimit.guestSessions,
):
  override def toString: String =
    s"MemoryConfig(http=$http, companyRegistry=$companyRegistry, mail=$mail)"

object MemoryConfig:
  val reader: EnvReader[MemoryConfig] =
    EnvReader.map7(
      ConfigReaders.http(),
      EnvReader.withDefault("BLOB_PUBLIC_BASE_URL", "/api/v1/blobs"),
      DevConfigReaders.companyRegistry,
      DevConfigReaders.mail,
      EmailEnvelopeConfig.reader,
      ConfigReaders.mailAllowSuffixes,
      ConfigReaders.branding,
    )(MemoryConfig(_, _, _, _, _, _, _))

  def fromEnv(env: Map[String, String])(using Frame): MemoryConfig < Abort[String] =
    reader.parse(env)

  def load(using Frame): MemoryConfig < (Sync & Abort[String]) =
    reader.load

/** Configuration for local PostgreSQL development (`DevPostgresMain`) with full demo seeding.
  * Defaults to `postgresql://localhost:5432/printcraft` (matching root `docker-compose.yml`).
  */
final case class DevPostgresConfig(
    http: HttpConfig = HttpConfig(),
    db: DbConfig = DbConfig("postgresql://localhost:5432/printcraft", "printcraft", "printcraft"),
    blobDir: Path = Paths.get("./data/blobs"),
    blobPublicBaseUrl: String = "/api/v1/blobs",
    seedDemoData: Boolean = true,
    companyRegistry: CompanyRegistryMode = CompanyRegistryMode.Ares,
    mail: DevMailMode = DevMailMode.Log,
    emailEnvelope: EmailEnvelopeConfig = EmailEnvelopeConfig(),
    mailAllowSuffixes: List[String] = Nil,
    branding: BrandingSettings = BrandingSettings(),
    artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
    uploadRateLimit: RateLimit = RateLimit.uploads,
    sessionRateLimit: RateLimit = RateLimit.guestSessions,
):
  override def toString: String =
    s"DevPostgresConfig(http=$http, db=$db, blobDir=$blobDir, seedDemoData=$seedDemoData, companyRegistry=$companyRegistry, mail=$mail)"

object DevPostgresConfig:
  val DefaultLocalDbUrl = "postgresql://localhost:5432/printcraft"

  val reader: EnvReader[DevPostgresConfig] =
    val core = EnvReader.map5(
      ConfigReaders.http(),
      DbConfig.reader(defaultUrl = Some(DefaultLocalDbUrl)),
      EnvReader.path("BLOB_DIR", "./data/blobs"),
      EnvReader.withDefault("BLOB_PUBLIC_BASE_URL", "/api/v1/blobs"),
      EnvReader.boolean("SEED_DEMO_DATA", default = true),
    )((_, _, _, _, _))

    val extra = EnvReader.map5(
      DevConfigReaders.companyRegistry,
      DevConfigReaders.mail,
      EmailEnvelopeConfig.reader,
      ConfigReaders.mailAllowSuffixes,
      ConfigReaders.branding,
    )((_, _, _, _, _))

    core.zipWith(extra) { case ((http, db, blobDir, blobUrl, seed), (reg, mail, env, allow, brand)) =>
      DevPostgresConfig(http, db, blobDir, blobUrl, seed, reg, mail, env, allow, brand)
    }

  def fromEnv(env: Map[String, String])(using Frame): DevPostgresConfig < Abort[String] =
    reader.parse(env)

  def load(using Frame): DevPostgresConfig < (Sync & Abort[String]) =
    reader.load
