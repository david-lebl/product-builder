package mpbuilder.platform
package mail

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.util.Base64
import scala.jdk.CollectionConverters.*

class FileDropMailClientSpec extends CESpec:

  private val message = MailMessage(
    from = Mailbox(EmailAddress.unsafe("orders@shop.test"), Some("PrintCraft Studio")),
    to = Mailbox(EmailAddress.unsafe("jana@example.cz"), Some("Jana Nováková")),
    replyTo = Some(EmailAddress.unsafe("help@shop.test")),
    subject = "Objednávka ORD-2026-0007 byla pozastavena",
    text = "Dobrý den,\n\nPotvrďte prosím barvu.",
    html = "<p>Dobrý den,</p><p>Potvrďte prosím barvu.</p>",
    headers = Map("X-Notification-Id" -> "order/ord-7/status/OnHold/1")
  )

  "FileDropMailClient" - {
    "writes the HTML and a MIME .eml with both alternatives using X-Notification-Id" in {
      for
        dir   <- IO(Files.createTempDirectory("mail-drop"))
        _     <- new FileDropMailClient(dir.resolve("nested")).send(message).ok
        files <- IO(Files.list(dir.resolve("nested")).iterator.asScala.toList.sortBy(_.toString))
      yield
        assert(
          files.map(_.getFileName.toString.replaceFirst("^[0-9]{8}-[0-9]{6}-[0-9]{3}-", "")) ==
            List("order_ord-7_status_OnHold_1.eml", "order_ord-7_status_OnHold_1.html")
        )
        val eml  = Files.readString(files.head, UTF_8)
        val html = Files.readString(files(1), UTF_8)
        assert(html == message.html)
        assert(eml.contains("To: =?UTF-8?B?"), "non-ASCII display names are RFC 2047 encoded")
        assert(eml.contains("Reply-To: help@shop.test"))
        assert(eml.contains("X-Notification-Id: order/ord-7/status/OnHold/1"))
        assert(
          eml.contains("Subject: =?UTF-8?B?" + Base64.getEncoder.encodeToString(message.subject.getBytes(UTF_8)) + "?=")
        )
        assert(
          eml.contains("Content-Type: text/plain; charset=UTF-8") && eml.contains(
            "Content-Type: text/html; charset=UTF-8"
          )
        )
        val parts = eml
          .split("Content-Transfer-Encoding: base64\r\n\r\n")
          .toList
          .drop(1)
          .map(_.takeWhile(_ != '-').replace("\r\n", ""))
        assert(parts.map(p => new String(Base64.getDecoder.decode(p), UTF_8)) == List(message.text, message.html))
    }

    "falls back to sanitized subject when X-Notification-Id header is absent" in {
      val noIdMessage = message.copy(subject = "Order #42 Ready!", headers = Map.empty)
      for
        dir   <- IO(Files.createTempDirectory("mail-drop-subj"))
        _     <- new FileDropMailClient(dir).send(noIdMessage).ok
        files <- IO(Files.list(dir).iterator.asScala.toList.sortBy(_.toString))
      yield assert(
        files.map(_.getFileName.toString.replaceFirst("^[0-9]{8}-[0-9]{6}-[0-9]{3}-", "")) ==
          List("Order_42_Ready.eml", "Order_42_Ready.html")
      )
    }
  }
