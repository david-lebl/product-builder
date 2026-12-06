package mpbuilder.app
package dev

import kyo.*
import mpbuilder.app.ConfigReaders.given
import mpbuilder.app.http.HttpConfig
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

  /** Sent over SMTP (e.g. a local Mailpit catcher). */
  case Smtp(config: SmtpConfig)

private[dev] object DevConfigReaders:
  def companyRegistry(using Frame): EnvReader[CompanyRegistryMode] =
    EnvReader.oneOf("COMPANY_REGISTRY", "ares")(
      "ares"   -> CompanyRegistryMode.Ares,
      "sample" -> CompanyRegistryMode.Sample
    )

  def mail(using Frame): EnvReader[MailConfig[DevMailMode]] =
    ConfigReaders.mail(
      "log"  -> EnvReader.succeed(DevMailMode.Log),
      "file" -> EnvReader.withDefault("MAIL_DIR", Paths.get("./data/mail")).map(DevMailMode.File(_)),
      "smtp" -> ConfigReaders.smtp.map(DevMailMode.Smtp(_))
    )

/** Zero-DB in-memory local API development (`MemoryMain`); runs with no environment variables at all. */
final case class MemoryConfig(
    http: HttpConfig = HttpConfig(),
    blobPublicBaseUrl: String = BlobConfig().publicBaseUrl,
    companyRegistry: CompanyRegistryMode = CompanyRegistryMode.Ares,
    mail: MailConfig[DevMailMode] = MailConfig(DevMailMode.Log),
    branding: BrandingSettings = BrandingSettings()
)

object MemoryConfig:
  def reader(using Frame): EnvReader[MemoryConfig] =
    EnvReader.product[MemoryConfig](
      (
        ConfigReaders.http,
        EnvReader.withDefault("BLOB_PUBLIC_BASE_URL", BlobConfig.DefaultPublicBaseUrl),
        DevConfigReaders.companyRegistry,
        DevConfigReaders.mail,
        ConfigReaders.branding
      )
    )

  def fromEnv(env: Map[String, String])(using Frame): MemoryConfig < Abort[String] = reader.parse(env)

  def load(using Frame): MemoryConfig < (Sync & Abort[String]) = reader.load

/** Local PostgreSQL development (`DevPostgresMain`) with demo seeding; defaults match the root `docker-compose.yml`. */
final case class DevPostgresConfig(
    http: HttpConfig = HttpConfig(),
    db: DbConfig = DbConfig(DevPostgresConfig.DefaultLocalDbUrl, "printcraft", "printcraft"),
    blobs: BlobConfig = BlobConfig(),
    seedDemoData: Boolean = true,
    companyRegistry: CompanyRegistryMode = CompanyRegistryMode.Ares,
    mail: MailConfig[DevMailMode] = MailConfig(DevMailMode.Log),
    branding: BrandingSettings = BrandingSettings()
)

object DevPostgresConfig:
  val DefaultLocalDbUrl = "postgresql://localhost:5432/printcraft"

  def reader(using Frame): EnvReader[DevPostgresConfig] =
    EnvReader.product[DevPostgresConfig](
      (
        ConfigReaders.http,
        ConfigReaders.db(defaultUrl = Some(DefaultLocalDbUrl)),
        ConfigReaders.blobs,
        EnvReader.withDefault("SEED_DEMO_DATA", true),
        DevConfigReaders.companyRegistry,
        DevConfigReaders.mail,
        ConfigReaders.branding
      )
    )

  def fromEnv(env: Map[String, String])(using Frame): DevPostgresConfig < Abort[String] = reader.parse(env)

  def load(using Frame): DevPostgresConfig < (Sync & Abort[String]) = reader.load
