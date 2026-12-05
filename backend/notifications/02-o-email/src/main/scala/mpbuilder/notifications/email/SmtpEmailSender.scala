package mpbuilder.notifications.email

import jakarta.mail.{Address, AuthenticationFailedException, Message, MessagingException, Session}
import jakarta.mail.internet.{InternetAddress, MimeBodyPart, MimeMessage, MimeMultipart}
import mpbuilder.notifications.*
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

/** Production delivery over SMTP (Jakarta Mail / Angus): one `multipart/alternative` message (text + HTML) per
  * notification. Rejections the server reports as permanent (5xx on a recipient or the message) are not retried;
  * everything else — connection problems, 4xx, authentication — is retried by the outbox.
  */
final class SmtpEmailSender(config: SmtpConfig) extends EmailSender:

  private val session: Session =
    val p                            = new Properties()
    def set(key: String, value: String): Unit = { p.setProperty(key, value); () }
    val ms     = config.timeout.toMillis.toString
    val scheme = if config.security == SmtpSecurity.Tls then "smtps" else "smtp"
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

  override def send(message: EmailMessage): Unit < (Async & Abort[EmailDeliveryError]) =
    Abort.run[Throwable](Sync.defer(deliver(message))).map {
      case Result.Success(_)  => ()
      case Result.Failure(ex) => Abort.fail(SmtpEmailSender.classify(ex))
      case Result.Panic(ex)   => Abort.fail(SmtpEmailSender.classify(ex))
    }

  private def deliver(m: EmailMessage): Unit =
    val msg = new MimeMessage(session)
    msg.setFrom(SmtpEmailSender.address(m.from))
    msg.setRecipient(Message.RecipientType.TO, SmtpEmailSender.address(m.to))
    m.replyTo.foreach(r => msg.setReplyTo(Array[Address](new InternetAddress(r.value))))
    msg.setSubject(m.subject, "UTF-8")
    msg.setHeader("X-Notification-Id", m.id.value)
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

private[email] object SmtpEmailSender:

  def address(mb: Mailbox): InternetAddress =
    mb.name.fold(new InternetAddress(mb.email.value))(n => new InternetAddress(mb.email.value, n, "UTF-8"))

  def classify(ex: Throwable): EmailDeliveryError =
    val all = causes(ex)
    // The server's own reply ("550 5.1.1 no such user") is more useful than Jakarta Mail's wrapper message.
    val reply = all.collectFirst {
      case e: SMTPAddressFailedException => (e.getReturnCode, e)
      case e: SMTPSendFailedException    => (e.getReturnCode, e)
    }
    val auth = all.exists(_.isInstanceOf[AuthenticationFailedException])
    val what = Option(reply.fold(ex)(_._2).getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(ex.getClass.getSimpleName)
    EmailDeliveryError(if auth then s"SMTP authentication failed: $what" else s"SMTP: $what", reply.exists((code, _) => is5xx(code)))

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
