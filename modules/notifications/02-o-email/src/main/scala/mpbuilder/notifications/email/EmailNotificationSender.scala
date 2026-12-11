package mpbuilder.notifications
package email

import mpbuilder.shared.*
import mpbuilder.platform.mail.{MailClient, MailMessage, Mailbox}
import mpbuilder.shared.EmailAddress
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

/** Envelope defaults (sender and optional Reply-To) applied to outbound notification e-mails. */
final case class EmailEnvelopeConfig(
    from: Mailbox = Mailbox(EmailAddress.unsafe("orders@printcraft.demo"), Some("PrintCraft Studio")),
    replyTo: Option[EmailAddress] = None
)

/** Thin outbound adapter translating channel-agnostic [[OutboundNotification]]s onto the platform [[MailClient]]. */
final class EmailNotificationSender(
    client: MailClient,
    envelope: EmailEnvelopeConfig = EmailEnvelopeConfig()
) extends NotificationSender:

  override def send(notification: OutboundNotification): EitherT[IO, DeliveryError, Unit] =
    (notification.recipient.address, notification.message) match
      case (RecipientAddress.Email(email), RenderedMessage.Email(subject, text, html)) =>
        val msg = MailMessage(
          from = envelope.from,
          to = Mailbox(email, Option(notification.recipient.name.trim).filter(_.nonEmpty)),
          replyTo = envelope.replyTo,
          subject = subject,
          text = text,
          html = html,
          headers = Map("X-Notification-Id" -> notification.id.value)
        )
        client.send(msg).leftMap(e => DeliveryError(e.message, e.permanent))

      case (addr, msg) =>
        Effects.fail(
          DeliveryError(
            s"EmailNotificationSender cannot deliver recipient channel ${addr.channel} with ${msg.channel} payload",
            permanent = true
          )
        )
