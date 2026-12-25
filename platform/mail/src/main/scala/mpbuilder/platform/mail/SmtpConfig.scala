package mpbuilder.platform
package mail

import scala.concurrent.duration.*

/** How the connection to the SMTP server is secured. */
enum SmtpSecurity:
  /** Plain connection upgraded with STARTTLS (required) — port 587, the usual submission setup. */
  case StartTls

  /** TLS from the first byte ("SMTPS") — port 465. */
  case Tls

  /** No encryption — only for a local catcher such as Mailpit (port 1025). */
  case Plain

  /** The conventional port for this security mode (587 / 465 / 25). */
  def defaultPort: Int = this match
    case StartTls => 587
    case Tls      => 465
    case Plain    => 25

final case class SmtpConfig(
    host: String,
    port: Int = 587,
    security: SmtpSecurity = SmtpSecurity.StartTls,
    username: Option[String] = None,
    password: Option[String] = None,
    /** Connect / read / write timeout. */
    timeout: Duration = 20.seconds
):
  override def toString: String =
    s"SmtpConfig($host:$port, $security, user=${username.getOrElse("-")}, password=${password.fold("-")(_ => "***")})"
