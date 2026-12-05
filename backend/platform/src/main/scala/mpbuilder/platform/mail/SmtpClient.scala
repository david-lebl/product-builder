package mpbuilder.platform
package mail

import jakarta.mail.{Address, AuthenticationFailedException, Message, MessagingException, Session}
import jakarta.mail.internet.{InternetAddress, MimeBodyPart, MimeMessage, MimeMultipart}
import org.eclipse.angus.mail.smtp.{SMTPAddressFailedException, SMTPSendFailedException}
import kyo.*

import java.util.Properties

/** How the connection to the SMTP server is secured. */
enum SmtpSecurity:
  /** Plain connection upgraded with STARTTLS (required) — port 587, the usual submission setup. */
  case StartTls
  /** TLS from the first byte ("SMTPS") — port 465. */
  case Tls
  /** No encryption — only for a local catcher such as Mailpit (port 1025). */
  case Plain

final case class SmtpConfig(
    host: String,
    port: Int = 587,
    security: SmtpSecurity = SmtpSecurity.StartTls,
    username: Option[String] = None,
    password: Option[String] = None,
    /** Connect / read / write timeout. */
    timeout: Duration = 20.seconds,
):
  override def toString: String =
    s"SmtpConfig($host:$port, $security, user=${username.getOrElse("-")}, password=${password.fold("-")(_ => "***")})"

object SmtpConfig:
  /** Reads `SMTP_HOST`, `SMTP_PORT`, `SMTP_SECURITY`, `SMTP_USER`, `SMTP_PASSWORD` from the environment.
    *
    * `overrides` may override `SMTP_HOST`, `SMTP_PORT` and `SMTP_SECURITY` (e.g. from CLI flags). Credentials
    * (`SMTP_USER`, `SMTP_PASSWORD`) are read from the environment only so secrets never appear in a process list.
    */
  def fromEnv(overrides: Map[String, String] = Map.empty)(using Frame): SmtpConfig < (Sync & Abort[String]) =
    Sync.defer(sys.env).map(env => from(env, overrides))

  private[mail] def from(env: Map[String, String], overrides: Map[String, String] = Map.empty): SmtpConfig < Abort[String] =
    def setting(key: String): Option[String] =
      overrides.get(key).orElse(env.get(key)).map(_.trim).filter(_.nonEmpty)

    val hostEff: String < Abort[String] = setting("SMTP_HOST") match
      case Some(h) => h
      case None    => Abort.fail("SMTP_HOST is not set")

    val securityEff: SmtpSecurity < Abort[String] = setting("SMTP_SECURITY").map(_.toLowerCase) match
      case None | Some("starttls") => SmtpSecurity.StartTls
      case Some("tls") | Some("smtps") => SmtpSecurity.Tls
      case Some("plain")           => SmtpSecurity.Plain
      case Some(other)             => Abort.fail(s"Unknown SMTP_SECURITY '$other' (expected starttls, tls, or plain)")

    for
      host     <- hostEff
      security <- securityEff
      defaultPort = security match
        case SmtpSecurity.Tls      => 465
        case SmtpSecurity.Plain    => 25
        case SmtpSecurity.StartTls => 587
      port <- setting("SMTP_PORT") match
        case None => defaultPort: Int < Abort[String]
        case Some(raw) =>
          raw.toIntOption.filter(p => p >= 1 && p <= 65535) match
            case Some(p) => p: Int < Abort[String]
            case None    => Abort.fail(s"Invalid SMTP_PORT '$raw'")
    yield SmtpConfig(
      host = host,
      port = port,
      security = security,
      // Credentials come from the environment only, so they never show up in a process list.
      username = env.get("SMTP_USER").filter(_.nonEmpty),
      password = env.get("SMTP_PASSWORD").filter(_.nonEmpty),
    )

/** Production mail delivery over SMTP (Jakarta Mail / Angus): one `multipart/alternative` message (text + HTML) per
  * call. Rejections the server reports as permanent (5xx on a recipient or the message) carry `permanent = true`;
  * everything else — connection problems, 4xx, authentication — is marked transient (`permanent = false`).
  */
final class SmtpClient(config: SmtpConfig) extends MailClient:

  private val session: Session =
    val p                                     = new Properties()
    def set(key: String, value: String): Unit = { p.setProperty(key, value); () }
    val ms                                    = config.timeout.toMillis.toString
    val scheme                                = if config.security == SmtpSecurity.Tls then "smtps" else "smtp"
    set("mail.transport.protocol", scheme)
    set(s"mail.$scheme.host", config.host)
    set(s"mail.$scheme.port", config.port.toString)
    set(s"mail.$scheme.auth", config.username.isDefined.toString)
    set(s"mail.$scheme.connectiontimeout", ms)
    set(s"mail.$scheme.timeout", ms)
    set(s"mail.$scheme.writetimeout", ms)
    if config.security == SmtpSecurity.StartTls then
      set("mail.smtp.starttls.enable", "true")
      set("mail.smtp.starttls.required", "true")
    if config.security != SmtpSecurity.Plain then set(s"mail.$scheme.ssl.checkserveridentity", "true")
    Session.getInstance(p)

  override def send(message: MailMessage): Unit < (Async & Abort[MailError]) =
    Abort.run[Throwable](Sync.defer(deliver(message))).map {
      case Result.Success(_)  => ()
      case Result.Failure(ex) => Abort.fail(SmtpClient.classify(ex))
      case Result.Panic(ex)   => Abort.fail(SmtpClient.classify(ex))
    }

  private def deliver(m: MailMessage): Unit =
    val msg = new MimeMessage(session)
    msg.setFrom(SmtpClient.address(m.from))
    msg.setRecipient(Message.RecipientType.TO, SmtpClient.address(m.to))
    m.replyTo.foreach(r => msg.setReplyTo(Array[Address](new InternetAddress(r.value))))
    msg.setSubject(m.subject, "UTF-8")
    m.headers.foreach((name, value) => msg.setHeader(name, value))
    val text = new MimeBodyPart()
    text.setText(m.text, "UTF-8", "plain")
    val html = new MimeBodyPart()
    html.setText(m.html, "UTF-8", "html")
    msg.setContent(new MimeMultipart("alternative", text, html))
    msg.saveChanges()
    val transport = session.getTransport
    try
      transport.connect(config.host, config.port, config.username.orNull, config.password.orNull)
      transport.sendMessage(msg, msg.getAllRecipients)
    finally transport.close()

private[mail] object SmtpClient:

  def address(mb: Mailbox): InternetAddress =
    mb.name.fold(new InternetAddress(mb.email.value))(n => new InternetAddress(mb.email.value, n, "UTF-8"))

  def classify(ex: Throwable): MailError =
    val all = causes(ex)
    // The server's own reply ("550 5.1.1 no such user") is more useful than Jakarta Mail's wrapper message.
    val reply = all.collectFirst {
      case e: SMTPAddressFailedException => (e.getReturnCode, e)
      case e: SMTPSendFailedException    => (e.getReturnCode, e)
    }
    val auth = all.exists(_.isInstanceOf[AuthenticationFailedException])
    val what = Option(reply.fold(ex)(_._2).getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(ex.getClass.getSimpleName)
    MailError(if auth then s"SMTP authentication failed: $what" else s"SMTP: $what", reply.exists((code, _) => is5xx(code)))

  private def is5xx(code: Int): Boolean = code >= 500 && code < 600

  /** The exception, its causes and the per-address failures Jakarta Mail chains via `getNextException`. */
  private def causes(ex: Throwable): List[Throwable] =
    Iterator
      .iterate(List(ex))(_.flatMap {
        case m: MessagingException => List(m.getNextException, m.getCause).filter(c => c != null && c != m)
        case t                     => Option(t.getCause).filter(_ ne t).toList
      })
      .takeWhile(_.nonEmpty)
      .take(8)
      .flatten
      .toList
