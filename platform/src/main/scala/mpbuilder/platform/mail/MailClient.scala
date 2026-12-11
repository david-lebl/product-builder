package mpbuilder.platform
package mail

import mpbuilder.shared.EmailAddress
import cats.data.EitherT
import mpbuilder.shared.*
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** An e-mail address with an optional human-readable display name. */
final case class Mailbox(email: EmailAddress, name: Option[String] = None)

/** One outbound e-mail message (plain-text + HTML alternatives, plus optional custom headers). */
final case class MailMessage(
    from: Mailbox,
    to: Mailbox,
    replyTo: Option[EmailAddress] = None,
    subject: String,
    text: String,
    html: String,
    headers: Map[String, String] = Map.empty
)

/** Why a mail could not be handed off to the transport. `permanent` errors (e.g. SMTP 5xx) should not be retried. */
final case class MailError(message: String, permanent: Boolean = false)

/** Platform-level e-mail transport abstraction (SMTP, local file-drop, or fake in tests). */
trait MailClient:
  def send(message: MailMessage): EitherT[IO, MailError, Unit]
