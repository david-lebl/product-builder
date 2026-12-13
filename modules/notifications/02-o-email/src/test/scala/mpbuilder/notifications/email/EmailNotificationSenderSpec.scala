package mpbuilder.notifications
package email

import mpbuilder.platform.mail.{MailClient, MailError, MailMessage, Mailbox}
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*

class EmailNotificationSenderSpec extends CESpec:

  private final class RecordingMailClient(outcome: Either[MailError, Unit] = Right(())) extends MailClient:
    private var sentMessages: List[MailMessage] = Nil
    def sent: List[MailMessage]                 = sentMessages

    override def send(message: MailMessage): EitherT[IO, MailError, Unit] =
      IO { sentMessages = sentMessages :+ message }.liftE *> outcome.liftE

  private val emailNotification = OutboundNotification(
    id = NotificationId.unsafe("order/ord-7/status/Accepted/1/email"),
    kind = NotificationKind.OrderAccepted,
    recipient = Recipient(
      name = "  Jana Nováková  ",
      language = Language.Cs,
      address = RecipientAddress.Email(EmailAddress.unsafe("jana@example.cz"))
    ),
    message = RenderedMessage.Email(
      subject = "Objednávka ORD-7 přijata",
      text = "Dobrý den, objednávka byla přijata.",
      html = "<p>Dobrý den, objednávka byla přijata.</p>"
    )
  )

  "EmailNotificationSender" - {
    "translates an email notification to a MailMessage with envelope defaults and X-Notification-Id" in {
      val client   = new RecordingMailClient()
      val envelope = EmailEnvelopeConfig(
        from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("PrintCraft")),
        replyTo = Some(EmailAddress.unsafe("support@shop.test"))
      )
      val sender = new EmailNotificationSender(client, envelope)

      (sender.send(emailNotification)).value.map { res =>
        assert(res.isRight)
        assert(client.sent.size == 1)
        val msg = client.sent.head
        assert(msg.from == envelope.from)
        assert(msg.to == Mailbox(EmailAddress.unsafe("jana@example.cz"), Some("Jana Nováková")))
        assert(msg.replyTo == envelope.replyTo)
        assert(msg.subject == "Objednávka ORD-7 přijata")
        assert(msg.text == "Dobrý den, objednávka byla přijata.")
        assert(msg.html == "<p>Dobrý den, objednávka byla přijata.</p>")
        assert(msg.headers == Map("X-Notification-Id" -> "order/ord-7/status/Accepted/1/email"))
      }
    }

    "omits recipient display name when blank" in {
      val client = new RecordingMailClient()
      val sender = new EmailNotificationSender(client)
      val blank  = emailNotification.copy(recipient = emailNotification.recipient.copy(name = "   "))

      (sender.send(blank)).value.map { res =>
        assert(res.isRight)
        assert(client.sent.head.to.name.isEmpty)
      }
    }

    "maps permanent and transient MailError to DeliveryError preserving permanence" in {
      val permClient  = new RecordingMailClient(Left(MailError("550 no such user", permanent = true)))
      val transClient = new RecordingMailClient(Left(MailError("451 try again", permanent = false)))

      for
        perm  <- (new EmailNotificationSender(permClient).send(emailNotification)).value
        trans <- (new EmailNotificationSender(transClient).send(emailNotification)).value
      yield
        assert(perm.left.toOption.contains(DeliveryError("550 no such user", permanent = true)))
        assert(trans.left.toOption.contains(DeliveryError("451 try again", permanent = false)))
    }

    "rejects non-email recipient or payload as a permanent DeliveryError without calling MailClient" in {
      val client = new RecordingMailClient()
      val sender = new EmailNotificationSender(client)

      val smsNotification = OutboundNotification(
        id = NotificationId.unsafe("order/ord-7/status/Accepted/1/sms"),
        kind = NotificationKind.OrderAccepted,
        recipient = Recipient("Jana", Language.Cs, RecipientAddress.Sms(NonEmptyString.unsafe("+420123456789"))),
        message = RenderedMessage.Sms("Objednávka přijata")
      )
      val mismatchedPayload = emailNotification.copy(message = RenderedMessage.Sms("Objednávka přijata"))

      for
        r1 <- (sender.send(smsNotification)).value
        r2 <- (sender.send(mismatchedPayload)).value
      yield
        assert(r1.left.exists(_.permanent))
        assert(r2.left.exists(_.permanent))
        assert(client.sent.isEmpty)
    }
  }
