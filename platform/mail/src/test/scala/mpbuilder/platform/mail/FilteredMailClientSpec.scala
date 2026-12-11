package mpbuilder.platform
package mail

import mpbuilder.shared.EmailAddress
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*
import mpbuilder.shared.*

import scala.collection.mutable.ListBuffer

class FilteredMailClientSpec extends CESpec:

  private def makeMessage(to: String): MailMessage =
    MailMessage(
      from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("PrintCraft Studio")),
      to = Mailbox(EmailAddress.unsafe(to)),
      subject = "Order confirmation",
      text = "Hello",
      html = "<p>Hello</p>"
    )

  private final class RecordingMailClient extends MailClient:
    val sent                                                              = ListBuffer.empty[MailMessage]
    override def send(message: MailMessage): EitherT[IO, MailError, Unit] =
      IO { sent += message; () }.liftE

  "FilteredMailClient" - {
    "forwards matching recipients (case-insensitive) and silently drops non-matching ones" in {
      val delegate = new RecordingMailClient
      val client   = FilteredMailClient.wrap(delegate, List(" @Company.CZ ", "tester@gmail.com"))
      for
        r1 <- (client.send(makeMessage("Alice@company.cz"))).value
        r2 <- (client.send(makeMessage("TESTER@GMAIL.COM"))).value
        r3 <- (client.send(makeMessage("jan@printshoppro.cz"))).value
        r4 <- (client.send(makeMessage("other@gmail.com"))).value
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
