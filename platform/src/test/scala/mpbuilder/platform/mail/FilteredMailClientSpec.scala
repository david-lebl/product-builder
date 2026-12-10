package mpbuilder.platform
package mail

import mpbuilder.shared.EmailAddress
import zio.*
import mpbuilder.testkit.ZSpec

import scala.collection.mutable.ListBuffer

object FilteredMailClientSpec extends ZSpec:

  private def makeMessage(to: String): MailMessage =
    MailMessage(
      from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("PrintCraft Studio")),
      to = Mailbox(EmailAddress.unsafe(to)),
      subject = "Order confirmation",
      text = "Hello",
      html = "<p>Hello</p>"
    )

  private final class RecordingMailClient extends MailClient:
    val sent                                                     = ListBuffer.empty[MailMessage]
    override def send(message: MailMessage): IO[MailError, Unit] =
      ZIO.succeed { sent += message; () }

  "FilteredMailClient" - {
    "forwards matching recipients (case-insensitive) and silently drops non-matching ones" in {
      val delegate = new RecordingMailClient
      val client   = FilteredMailClient.wrap(delegate, List(" @Company.CZ ", "tester@gmail.com"))
      for
        r1 <- (client.send(makeMessage("Alice@company.cz"))).either
        r2 <- (client.send(makeMessage("TESTER@GMAIL.COM"))).either
        r3 <- (client.send(makeMessage("jan@printshoppro.cz"))).either
        r4 <- (client.send(makeMessage("other@gmail.com"))).either
      yield
        assert(r1.isRight)
        assert(r2.isRight)
        assert(r3.isRight)
        assert(r4.isRight)
        assert(delegate.sent.map(_.to.email.value).toList == List("alice@company.cz", "tester@gmail.com"))
    }

    "returns the delegate unwrapped when the allowlist is empty or blank" in {
      val delegate = new RecordingMailClient
      assert(FilteredMailClient.wrap(delegate, Nil) eq delegate)
      assert(FilteredMailClient.wrap(delegate, List(" ", "")) eq delegate)
    }
  }
