package mpbuilder.notifications.email

import mpbuilder.notifications.*
import mpbuilder.shared.*
import kyo.*
import kyo.test.Test

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.Base64
import scala.jdk.CollectionConverters.*

class FileDropEmailSenderSpec extends Test[Any]:

  private val recipient = Recipient(EmailAddress.unsafe("jana@example.cz"), "Jana Nováková", Language.Cs)
  private val content   = NotificationContent.OrderOnHold(OrderRef("ORD-2026-0007", hasAccount = true), "Potvrďte prosím barvu.")
  private val settings  = NotificationSettings(accountUrl = Some("https://shop.test/#/account"))
  private val rendered  = EmailTemplates.render(content, recipient, settings)

  private val message = EmailMessage(
    id = NotificationId.unsafe("order/ord-7/status/OnHold/1"),
    from = settings.from,
    to = recipient.mailbox,
    replyTo = Some(EmailAddress.unsafe("help@shop.test")),
    subject = rendered.subject,
    text = rendered.text,
    html = rendered.html,
  )

  "FileDropEmailSender writes the HTML and a MIME .eml with both alternatives" in {
    for
      dir   <- Sync.defer(Files.createTempDirectory("mail-drop"))
      _     <- new FileDropEmailSender(dir.resolve("nested")).send(message)
      files <- Sync.defer(Files.list(dir.resolve("nested")).iterator.asScala.toList.sortBy(_.toString))
    yield
      assert(files.map(_.getFileName.toString.replaceFirst("^[0-9]{8}-[0-9]{6}-[0-9]{3}-", "")) ==
        List("order_ord-7_status_OnHold_1.eml", "order_ord-7_status_OnHold_1.html"))
      val eml  = Files.readString(files.head, UTF_8)
      val html = Files.readString(files(1), UTF_8)
      assert(html == rendered.html)
      assert(eml.contains("To: =?UTF-8?B?"), "non-ASCII display names are RFC 2047 encoded")
      assert(eml.contains("Reply-To: help@shop.test"))
      assert(eml.contains("Subject: =?UTF-8?B?" + Base64.getEncoder.encodeToString(rendered.subject.getBytes(UTF_8)) + "?="))
      assert(eml.contains("Content-Type: text/plain; charset=UTF-8") && eml.contains("Content-Type: text/html; charset=UTF-8"))
      val parts = eml.split("Content-Transfer-Encoding: base64\r\n\r\n").toList.drop(1).map(_.takeWhile(_ != '-').replace("\r\n", ""))
      assert(parts.map(p => new String(Base64.getDecoder.decode(p), UTF_8)) == List(rendered.text, rendered.html))
  }
