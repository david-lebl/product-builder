package mpbuilder.app

import kyo.*
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.HttpConfig
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.notifications.{Mailbox, NotificationSettings}
import mpbuilder.notifications.email.{SmtpConfig, SmtpSecurity}
import mpbuilder.platform.db.DbConfig
import mpbuilder.shared.{EmailAddress, Effects}

import java.nio.file.{Path, Paths}

/** Where IČO / DIČ company autofill looks companies up. */
enum CompanyRegistryMode:
  /** The real ARES registry (cached). */
  case Ares
  /** Offline demo fixtures (`SampleCompanyRegistry`) — tests and air-gapped development. */
  case Sample

/** Where customer e-mails go. */
enum MailMode:
  /** Written to the server log (default). */
  case Log
  /** Written as `.eml` + `.html` files into a folder, to open in a browser or mail client. */
  case File(dir: Path)
  /** Sent over SMTP (production, or a local catcher such as Mailpit). */
  case Smtp(config: SmtpConfig)

enum StorageMode:
  /** Zero-DB local API dev: the in-memory `SampleShowcaseRuntime` behind HTTP. */
  case Memory
  /** Production: PostgreSQL (kyo-sql) + local-filesystem blob storage. */
  case Postgres

final case class AppConfig(
    storage: StorageMode,
    http: HttpConfig,
    db: Option[DbConfig],
    blobDir: Path,
    /** Public URL prefix under which stored blobs are served (`GET /api/v1/blobs/<key>`). */
    blobPublicBaseUrl: String,
    seed: Boolean,
    /** Upload limits and accepted formats (code-level settings: `ArtworkStoragePolicy.default`). */
    artworkPolicy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
    uploadRateLimit: RateLimit = RateLimit.uploads,
    sessionRateLimit: RateLimit = RateLimit.guestSessions,
    /** Offline fixtures unless configured: the CLI / `COMPANY_REGISTRY` default to ARES. */
    companyRegistry: CompanyRegistryMode = CompanyRegistryMode.Sample,
    mail: MailMode = MailMode.Log,
    notifications: NotificationSettings = NotificationSettings(),
)

object AppConfig:

  val usage: String =
    """Usage: backend.app.run [--storage=memory|postgres] [--port=8080] [--host=0.0.0.0]
      |                       [--blob-dir=./data/blobs] [--cors=https://shop.example] [--no-seed]
      |                       [--company-registry=ares|sample]
      |                       [--mail=log|file|smtp] [--mail-dir=./data/mail] [--mail-from=orders@shop.example]
      |                       [--smtp-host=localhost] [--smtp-port=587] [--smtp-security=starttls|tls|plain]
      |                       [--storefront-url=https://shop.example]
      |
      |Environment (flags win): STORAGE, PORT, HOST, BLOB_DIR, BLOB_PUBLIC_BASE_URL, CORS_ORIGINS (`*` or one origin),
      |                         COMPANY_REGISTRY, MAIL, MAIL_DIR, MAIL_FROM, MAIL_FROM_NAME, MAIL_REPLY_TO, STOREFRONT_URL,
      |                         SMTP_HOST, SMTP_PORT, SMTP_SECURITY, SMTP_USER, SMTP_PASSWORD (env only),
      |                         DATABASE_URL (postgresql://host:5432/db), DATABASE_USER, DATABASE_PASSWORD, DATABASE_POOL_SIZE
      |""".stripMargin

  def load(args: Seq[String])(using Frame): AppConfig < (Sync & Abort[String]) =
    val flags: Map[String, String] = args.toList.flatMap { a =>
      a.stripPrefix("--").split("=", 2).toList match
        case k :: v :: Nil => Some(k -> v)
        case k :: Nil      => Some(k -> "true")
        case _             => None
    }.toMap

    Sync.defer(sys.env).map { env =>
      def setting(flag: String, envName: String, default: => String): String =
        flags.get(flag).orElse(env.get(envName)).getOrElse(default)

      val storage: StorageMode < Abort[String] = setting("storage", "STORAGE", "memory") match
        case "memory" | "mem"  => StorageMode.Memory
        case "postgres" | "pg" => StorageMode.Postgres
        case other             => Abort.fail(s"Unknown --storage=$other\n$usage")
      val rawPort                      = setting("port", "PORT", "8080")
      val port: Int < Abort[String]    = rawPort.toIntOption.fold(Abort.fail(s"Invalid port '$rawPort'"))(identity)
      val cors: String < Abort[String] = setting("cors", "CORS_ORIGINS", "*").split(',').map(_.trim).filter(_.nonEmpty).toList match
        case Nil           => "*"
        case single :: Nil => single
        case many          => Abort.fail(s"CORS_ORIGINS accepts `*` or a single origin, got: ${many.mkString(", ")}")
      val registry: CompanyRegistryMode < Abort[String] = setting("company-registry", "COMPANY_REGISTRY", "ares") match
        case "ares"   => CompanyRegistryMode.Ares
        case "sample" => CompanyRegistryMode.Sample
        case other    => Abort.fail(s"Unknown --company-registry=$other\n$usage")
      def smtp: SmtpConfig < Abort[String] =
        val security: SmtpSecurity < Abort[String] = setting("smtp-security", "SMTP_SECURITY", "starttls") match
          case "starttls" => SmtpSecurity.StartTls
          case "tls"      => SmtpSecurity.Tls
          case "plain"    => SmtpSecurity.Plain
          case other      => Abort.fail(s"Unknown --smtp-security=$other\n$usage")
        val defaultPort = setting("smtp-security", "SMTP_SECURITY", "starttls") match
          case "tls"   => "465"
          case "plain" => "25"
          case _       => "587"
        val rawPort = setting("smtp-port", "SMTP_PORT", defaultPort)
        for
          host <- (flags.get("smtp-host").orElse(env.get("SMTP_HOST")) match
                    case Some(h) => h: String < Abort[String]
                    case None    => Abort.fail(s"--mail=smtp requires SMTP_HOST\n$usage"))
          port <- (rawPort.toIntOption match
                    case Some(p) => p: Int < Abort[String]
                    case None    => Abort.fail(s"Invalid SMTP port '$rawPort'"))
          sec  <- security
        yield SmtpConfig(
          host = host,
          port = port,
          security = sec,
          // Credentials come from the environment only, so they never show up in a process list.
          username = env.get("SMTP_USER").filter(_.nonEmpty),
          password = env.get("SMTP_PASSWORD").filter(_.nonEmpty),
        )
      val mail: MailMode < Abort[String] = setting("mail", "MAIL", "log") match
        case "log"  => MailMode.Log
        case "file" => MailMode.File(Paths.get(setting("mail-dir", "MAIL_DIR", "./data/mail")))
        case "smtp" => smtp.map(MailMode.Smtp(_))
        case other  => Abort.fail(s"Unknown --mail=$other\n$usage")
      def address(flag: String, raw: String): EmailAddress < Abort[String] =
        EmailAddress(raw).toEither.fold(_ => Abort.fail(s"Invalid --$flag=$raw"), identity)
      val notifications: NotificationSettings < Abort[String] =
        val defaults = NotificationSettings()
        val replyTo: Option[EmailAddress] < Abort[String] =
          flags.get("mail-reply-to").orElse(env.get("MAIL_REPLY_TO")) match
            case Some(raw) => address("mail-reply-to", raw).map(Some(_))
            case None      => None
        for
          from    <- address("mail-from", setting("mail-from", "MAIL_FROM", defaults.from.email.value))
          replyTo <- replyTo
        yield defaults.copy(
          from = Mailbox(from, Some(setting("mail-from-name", "MAIL_FROM_NAME", defaults.shopName))),
          replyTo = replyTo,
          accountUrl = flags.get("storefront-url").orElse(env.get("STOREFRONT_URL")).map(u => s"${u.stripSuffix("/")}/#/account"),
        )
      def db(mode: StorageMode): Option[DbConfig] < (Sync & Abort[String]) = mode match
        case StorageMode.Postgres => DbConfig.fromEnv.map(Some(_))
        case StorageMode.Memory   => None

      for
        _       <- Effects.failWhen(flags.contains("help"))(usage)
        storage <- storage
        port    <- port
        cors    <- cors
        db      <- db(storage)
        reg     <- registry
        mail    <- mail
        notif   <- notifications
      yield AppConfig(
        storage = storage,
        http = HttpConfig(
          host = setting("host", "HOST", "0.0.0.0"),
          port = port,
          corsOrigin = cors,
        ),
        db = db,
        blobDir = Paths.get(setting("blob-dir", "BLOB_DIR", "./data/blobs")),
        blobPublicBaseUrl = setting("blob-public-base-url", "BLOB_PUBLIC_BASE_URL", "/api/v1/blobs"),
        seed = !flags.contains("no-seed"),
        companyRegistry = reg,
        mail = mail,
        notifications = notif,
      )
    }
