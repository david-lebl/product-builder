package mpbuilder.notifications
package email

import mpbuilder.platform.config.EnvReader
import mpbuilder.platform.mail.{MailClient, MailMessage, Mailbox}
import mpbuilder.shared.EmailAddress
import kyo.*

/** Envelope defaults (sender and optional Reply-To) applied to outbound notification e-mails. */
final case class EmailEnvelopeConfig(
    from: Mailbox = Mailbox(EmailAddress.unsafe("orders@printcraft.demo"), Some("PrintCraft Studio")),
    replyTo: Option[EmailAddress] = None,
)

object EmailEnvelopeConfig:
  private val defaultEnvelope = EmailEnvelopeConfig()

  /** Reads `MAIL_FROM`, `MAIL_FROM_NAME`, and optional `MAIL_REPLY_TO`. */
  val reader: EnvReader[EmailEnvelopeConfig] =
    EnvReader.map3(
      EnvReader.email("MAIL_FROM", defaultEnvelope.from.email),
      EnvReader.withDefault("MAIL_FROM_NAME", defaultEnvelope.from.name.getOrElse("PrintCraft Studio")),
      EnvReader.emailOpt("MAIL_REPLY_TO"),
    )((from, fromName, replyTo) => EmailEnvelopeConfig(Mailbox(from, Some(fromName)), replyTo))

/** Thin outbound adapter translating channel-agnostic [[OutboundNotification]]s onto the platform [[MailClient]]. */
final class EmailNotificationSender(
    client: MailClient,
    envelope: EmailEnvelopeConfig = EmailEnvelopeConfig(),
) extends NotificationSender:

  override def send(notification: OutboundNotification): Unit < (Async & Abort[DeliveryError]) =
    (notification.recipient.address, notification.message) match
      case (RecipientAddress.Email(email), RenderedMessage.Email(subject, text, html)) =>
        val msg = MailMessage(
          from = envelope.from,
          to = Mailbox(email, Option(notification.recipient.name.trim).filter(_.nonEmpty)),
          replyTo = envelope.replyTo,
          subject = subject,
          text = text,
          html = html,
          headers = Map("X-Notification-Id" -> notification.id.value),
        )
        client.send(msg).mapAbort(e => DeliveryError(e.message, e.permanent))

      case (addr, msg) =>
        Abort.fail(
          DeliveryError(
            s"EmailNotificationSender cannot deliver recipient channel ${addr.channel} with ${msg.channel} payload",
            permanent = true,
          )
        )
