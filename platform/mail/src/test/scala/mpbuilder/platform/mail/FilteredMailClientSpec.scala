package mpbuilder.platform
package mail

import mpbuilder.shared.EmailAddress
import mpbuilder.testkit.*

import scala.collection.mutable.ListBuffer

class FilteredMailClientSpec extends OxSpec:

  private def makeMessage(to: String): MailMessage =
    MailMessage(
      from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("PrintCraft Studio")),
      to = Mailbox(EmailAddress.unsafe(to)),
      subject = "Order confirmation",
      text = "Hello",
      html = "<p>Hello</p>"
    )

  private final class RecordingMailClient extends MailClient:
    val sent                                                         = ListBuffer.empty[MailMessage]
    override def send(message: MailMessage): Either[MailError, Unit] =
      val _ = sent += message
      Right(())

  "FilteredMailClient" - {
    "forwards matching recipients (case-insensitive) and silently drops non-matching ones" in {
      val delegate = new RecordingMailClient
      val client   = FilteredMailClient.wrap(delegate, List(" @Company.CZ ", "tester@gmail.com"))
      assert(client.send(makeMessage("Alice@company.cz")).isRight)
      assert(client.send(makeMessage("TESTER@GMAIL.COM")).isRight)
      assert(client.send(makeMessage("jan@printshoppro.cz")).isRight)
      assert(client.send(makeMessage("other@gmail.com")).isRight)
      assert(delegate.sent.map(_.to.email.value).toList == List("alice@company.cz", "tester@gmail.com"))
    }

    "returns the delegate unwrapped when the allowlist is empty or blank" in {
      val delegate = new RecordingMailClient
      assert(FilteredMailClient.wrap(delegate, Nil) eq delegate)
      assert(FilteredMailClient.wrap(delegate, List(" ", "")) eq delegate)
    }
  }
