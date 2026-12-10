package mpbuilder.app
package dev

import kyo.*
import mpbuilder.app.ConfigReaders.given
import mpbuilder.app.http.HttpConfig
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.config.EnvReader
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.SmtpConfig
import mpbuilder.platform.pdf.PdfRendererConfig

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
  /** The local storefront (`./scripts/dev.scala frontend-api`, port 3000), so dev e-mails — even ones only logged to the
    * console — carry working order links (`#/account`, guest `#/order/<key>`). `STOREFRONT_URL` overrides it.
    */
  val DefaultStorefrontUrl = "http://localhost:3000/"

  def branding(using Frame): EnvReader[BrandingSettings] = ConfigReaders.branding(Some(DefaultStorefrontUrl))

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
    companyRegistry: CompanyRegistryMode = CompanyRegistryMode.Ares,
    mail: MailConfig[DevMailMode] = MailConfig(DevMailMode.Log),
    branding: BrandingSettings = BrandingSettings(storefrontUrl = Some(DevConfigReaders.DefaultStorefrontUrl)),
    pdf: PdfRendererConfig = PdfRendererConfig()
)

object MemoryConfig:
  def reader(using Frame): EnvReader[MemoryConfig] =
    EnvReader.product[MemoryConfig](
      (
        ConfigReaders.http,
        DevConfigReaders.companyRegistry,
        DevConfigReaders.mail,
        DevConfigReaders.branding,
        ConfigReaders.pdf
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
    branding: BrandingSettings = BrandingSettings(storefrontUrl = Some(DevConfigReaders.DefaultStorefrontUrl)),
    pdf: PdfRendererConfig = PdfRendererConfig()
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
        DevConfigReaders.branding,
        ConfigReaders.pdf
      )
    )

  def fromEnv(env: Map[String, String])(using Frame): DevPostgresConfig < Abort[String] = reader.parse(env)

  def load(using Frame): DevPostgresConfig < (Sync & Abort[String]) = reader.load
