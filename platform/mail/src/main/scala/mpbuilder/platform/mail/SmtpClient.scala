package mpbuilder.platform
package mail

import kyo.*

/** How the connection to the SMTP server is secured. */
enum SmtpSecurity:
  case StartTls
  case Tls
  case Plain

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
    timeout: Duration = 20.seconds
):
  override def toString: String =
    s"SmtpConfig($host:$port, $security, user=${username.getOrElse("-")}, password=${password.fold("-")(_ => "***")})"

/** Stubbed SMTP [[MailClient]] on Scala Native. Use `MAIL=log` or `FileDropMailClient` (`MAIL=file`). */
final class SmtpClient(config: SmtpConfig) extends MailClient:
  override def send(message: MailMessage): Unit < (Async & Abort[MailError]) =
    Abort.fail(
      MailError(
        s"SmtpClient is stubbed on Scala Native (${config.host}:${config.port}); use MAIL=log or MAIL=file",
        permanent = true
      )
    )
