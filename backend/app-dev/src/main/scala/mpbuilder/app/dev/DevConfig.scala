package mpbuilder.app
package dev

import kyo.*
import mpbuilder.app.AppConfigCodecs.given
import mpbuilder.app.http.HttpConfig
import mpbuilder.notifications.{NotificationChannel, NotificationSender}
import mpbuilder.notifications.email.{EmailEnvelopeConfig, EmailNotificationSender}
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.config.{ConfigCodecs, HoconConfig}
import mpbuilder.platform.config.ConfigCodecs.given
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{FileDropMailClient, FilteredMailClient, Mailbox, SmtpClient}
import mpbuilder.shared.EmailAddress

import java.nio.file.{Path, Paths}

/** Where IČO / DIČ company autofill looks companies up in local dev / tests. */
enum CompanyRegistryMode:
  /** The real ARES registry (cached). */
  case Ares
  /** Offline demo fixtures (`SampleCompanyRegistry`) — tests and air-gapped development. */
  case Sample

/** Local development mail delivery modes (`log`, `file`, or `smtp` such as Mailpit). */
enum DevMailMode:
  case Log
  case File
  case Smtp

final case class DevMailConfig(
    mode: DevMailMode = DevMailMode.Log,
    fileDir: Path = Paths.get("./data/mail"),
    from: EmailAddress = EmailEnvelopeConfig().from.email,
    fromName: String = "PrintCraft Studio",
    replyTo: Option[EmailAddress] = None,
    allowSuffixes: List[String] = Nil,
    smtp: SmtpSettings = SmtpSettings(),
):
  def normalizedAllowSuffixes: List[String] = AppConfigCodecs.normalizeAllowSuffixes(allowSuffixes)

  def envelope: EmailEnvelopeConfig =
    EmailEnvelopeConfig(
      from = Mailbox(from, Option(fromName.trim).filter(_.nonEmpty)),
      replyTo = replyTo,
    )

  def notificationSender(using Frame): NotificationSender =
    mode match
      case DevMailMode.Log => NotificationSender.logging
      case DevMailMode.File =>
        val client = FilteredMailClient.wrap(new FileDropMailClient(fileDir), normalizedAllowSuffixes)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> new EmailNotificationSender(client, envelope)))
      case DevMailMode.Smtp =>
        val client = FilteredMailClient.wrap(new SmtpClient(smtp.toSmtpConfig), normalizedAllowSuffixes)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> new EmailNotificationSender(client, envelope)))

  override def toString: String =
    val allow = if normalizedAllowSuffixes.nonEmpty then s", allowSuffixes=${normalizedAllowSuffixes.mkString(",")}" else ""
    mode match
      case DevMailMode.Log  => s"Log(from=${from.value})"
      case DevMailMode.File => s"File($fileDir, from=${from.value}$allow)"
      case DevMailMode.Smtp => s"Smtp($smtp, from=${from.value}$allow)"

/** Configuration for `MemoryMain` (zero-DB in-memory `SampleShowcaseRuntime` behind HTTP). */
final case class MemoryConfig(
    http: HttpConfig = HttpConfig(),
    blobPublicBaseUrl: String = "/api/v1/blobs",
    companyRegistry: CompanyRegistryMode = CompanyRegistryMode.Sample,
    mail: DevMailConfig = DevMailConfig(),
    storefrontUrl: Option[String] = None,
):
  def branding: BrandingSettings = AppConfigCodecs.branding(storefrontUrl)

  override def toString: String =
    s"MemoryConfig(http=${http.host}:${http.port}, registry=$companyRegistry, mail=$mail)"

/** Configuration for `DevPostgresMain` (local PostgreSQL + full demo seeding). */
final case class DevPostgresConfig(
    http: HttpConfig = HttpConfig(),
    db: DbConfig,
    blobs: BlobConfig,
    companyRegistry: CompanyRegistryMode = CompanyRegistryMode.Sample,
    seedDemoData: Boolean = true,
    mail: DevMailConfig = DevMailConfig(),
    storefrontUrl: Option[String] = None,
):
  def branding: BrandingSettings = AppConfigCodecs.branding(storefrontUrl)

  override def toString: String =
    s"DevPostgresConfig(http=${http.host}:${http.port}, db=$db, blobs=${blobs.dir}, seedDemoData=$seedDemoData, registry=$companyRegistry, mail=$mail)"

object DevConfigCodecs:
  given Schema[CompanyRegistryMode] =
    Schema.stringSchema.transform[CompanyRegistryMode](raw =>
      raw.trim.toLowerCase match
        case "ares"   => CompanyRegistryMode.Ares
        case "sample" => CompanyRegistryMode.Sample
        case other    => ConfigCodecs.rejected("companyRegistry", s"unknown '$other' (expected ares or sample)")
    ) {
      case CompanyRegistryMode.Ares   => "ares"
      case CompanyRegistryMode.Sample => "sample"
    }

  given Schema[DevMailMode] =
    Schema.stringSchema.transform[DevMailMode](raw =>
      raw.trim.toLowerCase match
        case "log"  => DevMailMode.Log
        case "file" => DevMailMode.File
        case "smtp" => DevMailMode.Smtp
        case other  => ConfigCodecs.rejected("mail.mode", s"unknown '$other' (expected log, file, or smtp)")
    ) {
      case DevMailMode.Log  => "log"
      case DevMailMode.File => "file"
      case DevMailMode.Smtp => "smtp"
    }

  given Schema[DevMailConfig] =
    Schema.derived[DevMailConfig].transform[DevMailConfig] { cfg =>
      if cfg.mode == DevMailMode.Smtp then
        val _ = cfg.smtp.toSmtpConfig
      cfg.copy(allowSuffixes = cfg.normalizedAllowSuffixes)
    }(identity)

object MemoryConfig:
  import DevConfigCodecs.given
  given Schema[MemoryConfig] = Schema.derived

  def load(using Frame): MemoryConfig < (Sync & Abort[String]) =
    HoconConfig.load[MemoryConfig]("memory")

  def fromHocon(hocon: String, env: Map[String, String] = Map.empty)(using Frame): MemoryConfig < Abort[String] =
    HoconConfig.fromString[MemoryConfig](hocon, env, path = "memory")

object DevPostgresConfig:
  import DevConfigCodecs.given
  given Schema[DevPostgresConfig] = Schema.derived

  def load(using Frame): DevPostgresConfig < (Sync & Abort[String]) =
    HoconConfig.load[DevPostgresConfig]("dev-postgres")

  def fromHocon(hocon: String, env: Map[String, String] = Map.empty)(using Frame): DevPostgresConfig < Abort[String] =
    HoconConfig.fromString[DevPostgresConfig](hocon, env, path = "dev-postgres")
