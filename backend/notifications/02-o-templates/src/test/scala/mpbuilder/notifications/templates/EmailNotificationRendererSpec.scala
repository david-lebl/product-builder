package mpbuilder.notifications.templates

import mpbuilder.notifications.*
import mpbuilder.shared.*
import kyo.*
import kyo.test.*

class EmailNotificationRendererSpec extends Test[Any]:

  private val branding = BrandingSettings(shopName = "PrintCraft Studio", accountUrl = Some("https://shop.test/#/account"))
  private val renderer = new EmailNotificationRenderer(branding)

  private def emailRecipient(lang: Language, name: String = "Alice Novak"): Recipient =
    Recipient(name, lang, RecipientAddress.Email(EmailAddress.unsafe("alice@example.com")))

  private val accountOrder = OrderRef("ORD-2026-0042", hasAccount = true)
  private val guestOrder   = OrderRef("ORD-2026-0043", hasAccount = false)

  private val samplePickup = PickupPlace("Prague Flagship", "Spálená 12, Praha", Some("Mon–Fri 9–18"))

  private val allContents: List[NotificationContent] = List(
    NotificationContent.OrderReceived(
      order = accountOrder,
      lines = List(
        OrderLineSummary("Business Cards", 500, 1),
        OrderLineSummary("A4 Flyers", 1000, 2),
      ),
      totalGross = Money(BigDecimal("1234.50")),
      currency = Currency.CZK,
      delivery = DeliveryInfo.Pickup(samplePickup),
      payment = PaymentInfo.BankTransfer(
        iban = "CZ6508000000192000145399",
        bic = Some("GIBACZPX"),
        accountHolder = "PrintCraft Studio s.r.o.",
        variableSymbol = "20260042",
      ),
    ),
    NotificationContent.PaymentReceived(accountOrder, Money(BigDecimal("1234.50")), Currency.CZK),
    NotificationContent.OrderAccepted(accountOrder),
    NotificationContent.OrderOnHold(accountOrder, "Missing 3 mm bleed on cover"),
    NotificationContent.OrderResumed(accountOrder),
    NotificationContent.ReadyForPickup(accountOrder, Some(samplePickup)),
    NotificationContent.OrderDispatched(accountOrder, Some("PPL")),
    NotificationContent.OrderCancelled(accountOrder, "Cancelled on customer request"),
    NotificationContent.ArtworkChangesRequested(accountOrder, "Business Cards", "Low image resolution (72 DPI)"),
    NotificationContent.ArtworkRejected(accountOrder, "A4 Flyers", "Corrupted PDF file"),
    NotificationContent.LoginOtp("482910", 5),
  )

  "EmailNotificationRendererSpec" - {

    "renders non-empty subject, text and HTML for all notification kinds in EN and CS" in {
      val renderedKinds = allContents.map(_.kind).toSet
      assert(renderedKinds == NotificationKind.values.toSet, s"Missing kinds: ${NotificationKind.values.toSet -- renderedKinds}")

      for
        results <- Effects.traverse(List(Language.En, Language.Cs)) { lang =>
                     val recipient = emailRecipient(lang)
                     Effects.traverse(allContents) { content =>
                       renderer.render(content, recipient).orPanic.map(msg => (lang, content.kind, msg))
                     }
                   }
      yield
        results.flatten.foreach { (lang, kind, msg) =>
          msg match
            case RenderedMessage.Email(subject, text, html) =>
              assert(subject.trim.nonEmpty, s"$lang/$kind subject was empty")
              val expectedToken = if kind == NotificationKind.LoginOtp then "482910" else "ORD-2026-0042"
              assert(subject.contains(expectedToken), s"$lang/$kind subject missing $expectedToken: $subject")
              assert(subject.endsWith("| PrintCraft Studio"), s"$lang/$kind subject missing shop name: $subject")
              assert(text.trim.nonEmpty, s"$lang/$kind text was empty")
              assert(html.trim.nonEmpty, s"$lang/$kind html was empty")
              assert(html.contains(s"""<html lang="${lang.code}">"""), s"$lang/$kind html missing lang attribute")
            case other =>
              fail(s"Expected RenderedMessage.Email for $lang/$kind, got $other")
        }
        succeed
    }

    "escapes HTML special characters in user-supplied strings" in {
      val malicious = """<script>alert("xss" & 'boom')</script>"""
      val recipient = emailRecipient(Language.En, name = """Bob <b>"Admin"</b> & Co""")
      val content   = NotificationContent.OrderOnHold(accountOrder, malicious)
      val custom    = BrandingSettings(shopName = "Print & <Craft>", accountUrl = Some("https://shop.test/?a=1&b=2"))
      val mail      = EmailTemplates.render(content, recipient, custom)

      assert(!mail.html.contains("<script>"), "raw <script> must not appear in HTML")
      assert(mail.html.contains("&lt;script&gt;alert(&quot;xss&quot; &amp; &#39;boom&#39;)&lt;/script&gt;"))
      assert(mail.html.contains("Bob &lt;b&gt;&quot;Admin&quot;&lt;/b&gt; &amp; Co"))
      assert(mail.html.contains("Print &amp; &lt;Craft&gt;"))
      assert(mail.html.contains("https://shop.test/?a=1&amp;b=2"))
    }

    "shows the accountUrl button only when order.hasAccount is true and branding.accountUrl is defined" in {
      val url       = "https://shop.test/#/account"
      val withUrl   = BrandingSettings(accountUrl = Some(url))
      val noUrl     = BrandingSettings(accountUrl = None)
      val recipient = emailRecipient(Language.En)

      val m1 = EmailTemplates.render(NotificationContent.OrderAccepted(accountOrder), recipient, withUrl)
      val m2 = EmailTemplates.render(NotificationContent.OrderAccepted(guestOrder), recipient, withUrl)
      val m3 = EmailTemplates.render(NotificationContent.OrderAccepted(accountOrder), recipient, noUrl)
      val m4 = EmailTemplates.render(NotificationContent.OrderAccepted(guestOrder), recipient, noUrl)

      assert(m1.text.contains(url) && m1.html.contains(url))
      assert(!m2.text.contains(url) && !m2.html.contains(url))
      assert(!m3.text.contains(url) && !m3.html.contains(url))
      assert(!m4.text.contains(url) && !m4.html.contains(url))
    }

    "fails with UnsupportedChannel for non-email recipients" in {
      val smsRecipient = Recipient("Bob", Language.Cs, RecipientAddress.Sms(NonEmptyString.unsafe("+420777123456")))
      Abort
        .run[NotificationError](renderer.render(NotificationContent.OrderAccepted(accountOrder), smsRecipient))
        .map { result =>
          assert(result == Result.fail(NotificationError.UnsupportedChannel(NotificationChannel.Sms)))
        }
    }

    "formats Money in EN and CS" in {
      val amount = Money(BigDecimal("1234.5"))
      val neg    = Money(BigDecimal("-99.95"))

      assert(MoneyFormat(amount, Currency.CZK, Language.En) == "CZK 1,234.50")
      assert(MoneyFormat(amount, Currency.CZK, Language.Cs) == "1\u00a0234,50\u00a0Kč")
      assert(MoneyFormat(amount, Currency.EUR, Language.En) == "€1,234.50")
      assert(MoneyFormat(amount, Currency.EUR, Language.Cs) == "1\u00a0234,50\u00a0€")
      assert(MoneyFormat(amount, Currency.USD, Language.En) == "$1,234.50")
      assert(MoneyFormat(amount, Currency.GBP, Language.En) == "£1,234.50")
      assert(MoneyFormat(neg, Currency.CZK, Language.En) == "CZK −99.95")
      assert(MoneyFormat(neg, Currency.CZK, Language.Cs) == "−99,95\u00a0Kč")
    }
  }
