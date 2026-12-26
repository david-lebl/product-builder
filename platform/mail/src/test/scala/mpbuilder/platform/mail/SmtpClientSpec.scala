package mpbuilder.platform
package mail

import kyo.*
import kyo.test.*
import mpbuilder.shared.EmailAddress

class SmtpClientSpec extends Test[Any]:
  "SmtpClient (Scala Native stub)" - {
    "redacts password in SmtpConfig.toString and exposes default ports" in {
      val cfg = SmtpConfig("smtp.example.com", password = Some("super-secret"))
      assert(!cfg.toString.contains("super-secret"))
      assert(SmtpSecurity.StartTls.defaultPort == 587)
      assert(SmtpSecurity.Tls.defaultPort == 465)
      assert(SmtpSecurity.Plain.defaultPort == 25)
    }

    "returns permanent MailError when invoked" in {
      val client = new SmtpClient(SmtpConfig("smtp.example.com"))
      val msg    = MailMessage(
        from = Mailbox(EmailAddress.unsafe("noreply@example.com")),
        to = Mailbox(EmailAddress.unsafe("user@example.com")),
        subject = "Test",
        text = "hello",
        html = "<p>hello</p>"
      )
      Abort.run[MailError](client.send(msg)).map {
        case Result.Failure(err) => assert(err.permanent && err.message.contains("stubbed"))
        case other               => fail(s"expected MailError failure, got $other")
      }
    }
  }
