package mpbuilder.app

import kyo.*
import mpbuilder.app.http.HttpConfig
import mpbuilder.notifications.{NotificationChannel, NotificationSender}
import mpbuilder.notifications.email.{EmailEnvelopeConfig, EmailNotificationSender}
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.config.{ConfigCodecs, HoconConfig}
import mpbuilder.platform.config.ConfigCodecs.given
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{FilteredMailClient, Mailbox, SmtpClient, SmtpConfig, SmtpSecurity}
import mpbuilder.shared.EmailAddress

import java.nio.file.Path

final case class BlobConfig(
    dir: Path,
    /** Public URL prefix under which stored blobs are served (`GET /api/v1/blobs/<key>`). */
    publicBaseUrl: String = "/api/v1/blobs",
)

/** Raw SMTP settings decoded from HOCON; validated into [[SmtpConfig]] when SMTP mail is active. */
final case class SmtpSettings(
    host: Option[String] = None,
    port: Option[Int] = None,
    security: SmtpSecurity = SmtpSecurity.StartTls,
    username: Option[String] = None,
    password: Option[String] = None,
    timeout: Duration = 20.seconds,
):
  def toSmtpConfig(using Frame): SmtpConfig =
    val h = host.map(_.trim).filter(_.nonEmpty).getOrElse(
      ConfigCodecs.rejected("SmtpSettings", "mail.smtp.host is required when mail.mode = smtp")
    )
    val defaultPort = security match
      case SmtpSecurity.Tls      => 465
      case SmtpSecurity.Plain    => 25
      case SmtpSecurity.StartTls => 587
    val p = ConfigCodecs.validatedPort(port.getOrElse(defaultPort), "mail.smtp.port")
    SmtpConfig(
      host = h,
      port = p,
      security = security,
      username = username.map(_.trim).filter(_.nonEmpty),
      password = password.filter(_.nonEmpty),
      timeout = timeout,
    )

  override def toString: String =
    s"SmtpSettings(host=${host.getOrElse("-")}, port=${port.fold("default")(_.toString)}, $security, " +
      s"user=${username.getOrElse("-")}, password=${password.fold("-")(_ => "***")})"

/** Shared config codecs reused by both production (`ProdConfig`) and dev (`MemoryConfig` / `DevPostgresConfig`). */
object AppConfigCodecs:
  given Schema[HttpConfig] =
    Schema.derived[HttpConfig].transform[HttpConfig] { cfg =>
      ConfigCodecs.validatedPort(cfg.port, "http.port")
      val origins = cfg.corsOrigin.split(',').map(_.trim).filter(_.nonEmpty).toList
      val normalizedCors = origins match
        case Nil           => "*"
        case single :: Nil => single
        case many =>
          ConfigCodecs.rejected("http.corsOrigin", s"accepts `*` or a single origin, got: ${many.mkString(", ")}")
      cfg.copy(host = cfg.host.trim, corsOrigin = normalizedCors)
    }(identity)

  given Schema[BlobConfig]   = Schema.derived
  given Schema[SmtpSettings] = Schema.derived

  def normalizeAllowSuffixes(raw: List[String]): List[String] =
    raw.map(_.trim.toLowerCase).filter(_.nonEmpty).distinct

  def branding(storefrontUrl: Option[String]): BrandingSettings =
    BrandingSettings(
      accountUrl = storefrontUrl.map(_.trim).filter(_.nonEmpty).map(u => s"${u.stripSuffix("/")}/#/account"),
    )

/** Production mail delivery mode: real SMTP relay (with optional staging allowlist) or server log. */
enum ProdMailMode:
  case Log
  case Smtp

final case class ProdMailConfig(
    mode: ProdMailMode = ProdMailMode.Log,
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
      case ProdMailMode.Log => NotificationSender.logging
      case ProdMailMode.Smtp =>
        val client = FilteredMailClient.wrap(new SmtpClient(smtp.toSmtpConfig), normalizedAllowSuffixes)
        NotificationSender.byChannel(Map(NotificationChannel.Email -> new EmailNotificationSender(client, envelope)))

  override def toString: String =
    val allow = if normalizedAllowSuffixes.nonEmpty then s", allowSuffixes=${normalizedAllowSuffixes.mkString(",")}" else ""
    mode match
      case ProdMailMode.Log  => s"Log(from=${from.value})"
      case ProdMailMode.Smtp => s"Smtp($smtp, from=${from.value}$allow)"

/** Production composition-root configuration (`backend/app/src/main/resources/application.conf`). */
final case class ProdConfig(
    http: HttpConfig,
    db: DbConfig,
    blobs: BlobConfig,
    mail: ProdMailConfig,
    storefrontUrl: Option[String] = None,
):
  def branding: BrandingSettings = AppConfigCodecs.branding(storefrontUrl)

  override def toString: String =
    s"ProdConfig(http=${http.host}:${http.port}, db=$db, blobs=${blobs.dir}, mail=$mail)"

object ProdConfig:
  import AppConfigCodecs.given

  given Schema[ProdMailMode] =
    Schema.stringSchema.transform[ProdMailMode](raw =>
      raw.trim.toLowerCase match
        case "log"  => ProdMailMode.Log
        case "smtp" => ProdMailMode.Smtp
        case other  => ConfigCodecs.rejected("mail.mode", s"unknown production mail mode '$other' (expected log or smtp)")
    ) {
      case ProdMailMode.Log  => "log"
      case ProdMailMode.Smtp => "smtp"
    }

  given Schema[ProdMailConfig] =
    Schema.derived[ProdMailConfig].transform[ProdMailConfig] { cfg =>
      if cfg.mode == ProdMailMode.Smtp then
        val _ = cfg.smtp.toSmtpConfig
      cfg.copy(allowSuffixes = cfg.normalizedAllowSuffixes)
    }(identity)

  given Schema[ProdConfig] = Schema.derived

  def load(using Frame): ProdConfig < (Sync & Abort[String]) =
    HoconConfig.load[ProdConfig]("app")

  def fromHocon(hocon: String, env: Map[String, String] = Map.empty)(using Frame): ProdConfig < Abort[String] =
    HoconConfig.fromString[ProdConfig](hocon, env, path = "app")
