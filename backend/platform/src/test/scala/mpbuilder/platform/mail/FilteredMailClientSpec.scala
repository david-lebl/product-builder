package mpbuilder.platform
package mail

import mpbuilder.shared.EmailAddress
import kyo.*
import kyo.test.Test

import scala.collection.mutable.ListBuffer

class FilteredMailClientSpec extends Test[Any]:

  private def makeMessage(to: String): MailMessage =
    MailMessage(
      from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("PrintCraft Studio")),
      to = Mailbox(EmailAddress.unsafe(to)),
      subject = "Order confirmation",
      text = "Hello",
      html = "<p>Hello</p>"
    )

  private final class RecordingMailClient extends MailClient:
    val sent                                                                   = ListBuffer.empty[MailMessage]
    override def send(message: MailMessage): Unit < (Async & Abort[MailError]) =
      Sync.defer { sent += message; () }

  "FilteredMailClient" - {
    "forwards matching recipients (case-insensitive) and silently drops non-matching ones" in {
      val delegate = new RecordingMailClient
      val client   = FilteredMailClient.wrap(delegate, List(" @Company.CZ ", "tester@gmail.com"))
      for
        r1 <- Abort.run[MailError](client.send(makeMessage("Alice@company.cz")))
        r2 <- Abort.run[MailError](client.send(makeMessage("TESTER@GMAIL.COM")))
        r3 <- Abort.run[MailError](client.send(makeMessage("jan@printshoppro.cz")))
        r4 <- Abort.run[MailError](client.send(makeMessage("other@gmail.com")))
      yield
        assert(r1.isSuccess)
        assert(r2.isSuccess)
        assert(r3.isSuccess)
        assert(r4.isSuccess)
        assert(delegate.sent.map(_.to.email.value).toList == List("alice@company.cz", "tester@gmail.com"))
    }

    "returns the delegate unwrapped when the allowlist is empty or blank" in {
      val delegate = new RecordingMailClient
      assert(FilteredMailClient.wrap(delegate, Nil) eq delegate)
      assert(FilteredMailClient.wrap(delegate, List(" ", "")) eq delegate)
    }
  }
