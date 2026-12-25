// Renders e-mails with the REAL Scala `EmailTemplates` / `MoneyFormat` (compiled classes from `out/`) and writes
// `email_renders.json` + `money_format.json` next to this file. Regenerate (from the repository root, after
// `./mill modules.json.jvm.compile modules.notifications.02-o-templates.jvm.compile`):
//
//   rust/crates/notifications/tests/golden/generate.sh
//
// Inputs: every `rust/fixtures/notifications/NotificationContent.json` sample plus the hand-made edge cases below,
// each in EN and CS, with and without a storefront URL.

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.json.NotificationCodecs.given
import mpbuilder.notifications.*
import mpbuilder.notifications.templates.*
import mpbuilder.shared.*

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

object GenerateEmailGoldens:

  private def str(s: String): String =
    val b = new StringBuilder("\"")
    s.foreach {
      case '"'          => b.append("\\\"")
      case '\\'         => b.append("\\\\")
      case '\n'         => b.append("\\n")
      case '\r'         => b.append("\\r")
      case '\t'         => b.append("\\t")
      case c if c < ' ' => b.append(f"\\u${c.toInt}%04x")
      case c            => b.append(c)
    }
    b.append('"').toString

  private def opt(s: Option[String]): String = s.fold("null")(str)

  private val account = OrderRef("ORD-2026-0042", OrderPage.Account)
  private val guest   = OrderRef("ORD-2026-0043", OrderPage.Guest("guest-order-link-key-43"))
  private val pickup  = PickupPlace("Prague Flagship", "Spálená 12, Praha", Some("Mon–Fri 9–18"))

  private val handMade: List[NotificationContent] = List(
    NotificationContent.OrderReceived(
      account,
      List(OrderLineSummary("Business Cards", 500, 1), OrderLineSummary("A4 Flyers", 1000, 2)),
      Money(BigDecimal("1234.50")),
      Currency.CZK,
      DeliveryInfo.Pickup(pickup),
      PaymentInfo.BankTransfer("CZ6508000000192000145399", Some("GIBACZPX"), "PrintCraft Studio s.r.o.", "20260042")
    ),
    NotificationContent.OrderReceived(
      guest,
      List(OrderLineSummary("Vizitky 😀 extra", 100, 3), OrderLineSummary("Ž", 1, 1)),
      Money(BigDecimal("1234567.555")),
      Currency.EUR,
      DeliveryInfo.Courier("PPL", "Na Příkopě 1, Praha"),
      PaymentInfo.BankTransfer("CZ65", None, "Holder", "123")
    ),
    NotificationContent.OrderReceived(
      guest,
      Nil,
      Money(BigDecimal("100")),
      Currency.USD,
      DeliveryInfo.Pickup(PickupPlace("Shop", "Street 1")),
      PaymentInfo.Card
    ),
    NotificationContent.OrderReceived(
      account,
      List(OrderLineSummary("X", 1, 0)),
      Money(BigDecimal("-0.004")),
      Currency.GBP,
      DeliveryInfo.Pickup(pickup),
      PaymentInfo.OnAccount(Some(14))
    ),
    NotificationContent.OrderReceived(
      account,
      List(OrderLineSummary("X", 1, 1)),
      Money(BigDecimal("-99.95")),
      Currency.CZK,
      DeliveryInfo.Courier("DPD", "Brno"),
      PaymentInfo.OnAccount(None)
    ),
    NotificationContent.PaymentReceived(account, Money(BigDecimal("1234.50")), Currency.CZK),
    NotificationContent.PaymentReceived(guest, Money(BigDecimal("0.5")), Currency.EUR),
    NotificationContent.OrderAccepted(account),
    NotificationContent.OrderAccepted(guest),
    NotificationContent.OrderOnHold(account, "Missing 3 mm bleed on cover"),
    NotificationContent.OrderOnHold(guest, "Line 1\r\nLine 2\rLine 3\n\n   | piped margin\n<b>\"q\" & 'a'</b>\n"),
    NotificationContent.OrderResumed(account),
    NotificationContent.ReadyForPickup(account, Some(pickup)),
    NotificationContent.ReadyForPickup(guest, Some(PickupPlace("Shop", "Street 1"))),
    NotificationContent.ReadyForPickup(account, None),
    NotificationContent.OrderDispatched(account, Some("PPL")),
    NotificationContent.OrderDispatched(guest, None),
    NotificationContent.OrderCancelled(account, "Cancelled on customer request"),
    NotificationContent.OrderCancelled(account, ""),
    NotificationContent.ArtworkChangesRequested(account, "Business Cards", "Low image resolution (72 DPI)"),
    NotificationContent.ArtworkChangesRequested(guest, "Flyers – Cover", "Missing bleed\n  |x"),
    NotificationContent.ArtworkRejected(account, "A4 Flyers", "Corrupted PDF file"),
    NotificationContent.LoginOtp("482910", 5),
    NotificationContent.LoginOtp("000001", 1),
    NotificationContent.LoginOtp("123456", 3),
    NotificationContent.LoginOtp("654321", 21)
  )

  private val brandings = List(
    BrandingSettings(),
    BrandingSettings(shopName = "Print & <Craft>", storefrontUrl = Some("https://shop.test/?a=1&b=2/"))
  )

  private val names = List("Alice Novak", "  \t ", " Bob <b>\"Admin\"</b> & Co ")

  def main(args: Array[String]): Unit =
    val repo    = Path.of(args(0))
    val outDir  = repo.resolve("rust/crates/notifications/tests/golden")
    val fixture = repo.resolve("rust/fixtures/notifications/NotificationContent.json")
    val fromFixture = Files
      .readAllLines(fixture)
      .asScala
      .map(_.trim.stripSuffix(","))
      .filter(_.startsWith("{"))
      .map(l => readFromString[NotificationContent](l))
      .toList
    val contents = fromFixture ++ handMade
    val entries  =
      for
        (content, ci) <- contents.zipWithIndex
        lang          <- List(Language.En, Language.Cs)
        branding      <- brandings
        name = names(ci % names.size)
      yield
        val recipient = Recipient(name, lang, RecipientAddress.Email(EmailAddress.unsafe("alice@example.com")))
        val mail      = EmailTemplates.render(content, recipient, branding)
        s"""{"content":${writeToString(content)},"recipient":${writeToString(recipient)},""" +
          s""""branding":{"shopName":${str(branding.shopName)},"storefrontUrl":${opt(branding.storefrontUrl)}},""" +
          s""""rendered":${writeToString[RenderedMessage](mail)}}"""
    Files.writeString(outDir.resolve("email_renders.json"), entries.mkString("[\n", ",\n", "\n]\n"))

    val amounts = List("1234.5", "-99.95", "0", "-0.004", "0.005", "1234567.555", "999.995", "12", "100000", "-1000000.1")
    val money   =
      for
        a    <- amounts
        c    <- List(Currency.CZK, Currency.EUR, Currency.USD, Currency.GBP)
        lang <- List(Language.En, Language.Cs)
      yield s"""{"amount":${str(a)},"currency":"$c","language":"$lang","formatted":${str(
          MoneyFormat(Money(BigDecimal(a)), c, lang)
        )}}"""
    Files.writeString(outDir.resolve("money_format.json"), money.mkString("[\n", ",\n", "\n]\n"))
    println(s"wrote ${entries.size} e-mails and ${money.size} money formats to $outDir")
