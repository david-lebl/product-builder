package mpbuilder.notifications
package email

import mpbuilder.platform.mail.{MailClient, MailError, MailMessage, Mailbox}
import mpbuilder.shared.*
import kyo.*
import kyo.test.Test

class EmailNotificationSenderSpec extends Test[Any]:

  private final class RecordingMailClient(outcome: Result[MailError, Unit] = Result.unit) extends MailClient:
    private var sentMessages: List[MailMessage] = Nil
    def sent: List[MailMessage]                 = sentMessages

    override def send(message: MailMessage): Unit < (Async & Abort[MailError]) =
      Sync.defer { sentMessages = sentMessages :+ message }.andThen {
        outcome match
          case Result.Success(_) => ()
          case Result.Failure(e) => Abort.fail(e)
          case Result.Panic(ex)  => Abort.panic(ex)
      }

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

      CallContext.asSystem("test")(Abort.run[DeliveryError](sender.send(emailNotification))).map { res =>
        assert(res.isSuccess)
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

      CallContext.asSystem("test")(Abort.run[DeliveryError](sender.send(blank))).map { res =>
        assert(res.isSuccess)
        assert(client.sent.head.to.name.isEmpty)
      }
    }

    "maps permanent and transient MailError to DeliveryError preserving permanence" in {
      val permClient  = new RecordingMailClient(Result.fail(MailError("550 no such user", permanent = true)))
      val transClient = new RecordingMailClient(Result.fail(MailError("451 try again", permanent = false)))

      CallContext.asSystem("test") {
        for
          perm  <- Abort.run[DeliveryError](new EmailNotificationSender(permClient).send(emailNotification))
          trans <- Abort.run[DeliveryError](new EmailNotificationSender(transClient).send(emailNotification))
        yield
          assert(perm.failure.contains(DeliveryError("550 no such user", permanent = true)))
          assert(trans.failure.contains(DeliveryError("451 try again", permanent = false)))
      }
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

      CallContext.asSystem("test") {
        for
          r1 <- Abort.run[DeliveryError](sender.send(smsNotification))
          r2 <- Abort.run[DeliveryError](sender.send(mismatchedPayload))
        yield
          assert(r1.failure.exists(_.permanent))
          assert(r2.failure.exists(_.permanent))
          assert(client.sent.isEmpty)
      }
    }
  }
