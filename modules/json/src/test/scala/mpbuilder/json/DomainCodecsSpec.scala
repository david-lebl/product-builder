package mpbuilder.json

import zio.NonEmptyChunk

import mpbuilder.testkit.ZSpec
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.json.DomainCodecs.given
import mpbuilder.json.JsonSupport.*
import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.notifications.*
import mpbuilder.pricing.*
import mpbuilder.pricing.sample.*
import mpbuilder.shared.*

object DomainCodecsSpec extends ZSpec:

  private given JsonValueCodec[Int]                  = derived
  private given JsonValueCodec[Map[CategoryId, Int]] = derived

  private def roundTrip[A](value: A)(using JsonValueCodec[A]): (A, String) =
    val json = toJson(value)
    (fromJsonUnsafe[A](json), json)

  "DomainCodecs" - {
    "ProductCatalog sample round-trips losslessly" in {
      val (back, json) = roundTrip(SampleCatalog.catalog)
      assert(back == SampleCatalog.catalog)
      assert(json.length > 1000)
    }

    "recursive CompatibilityRuleset round-trips losslessly" in {
      val (back, _) = roundTrip(SampleRules.ruleset)
      assert(back == SampleRules.ruleset)
    }

    "pricelists, agreements, promos and cost sheets round-trip" in {
      val pricelists =
        List(SamplePricelist.pricelistUsd, SamplePricelist.pricelistCzk, SamplePricelist.pricelistCzkSheet)
      val sheets = List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk)
      assert(pricelists.forall(p => roundTrip(p)._1 == p))
      assert(SampleAgreements.all.forall(a => roundTrip(a)._1 == a))
      assert(SamplePromoCodes.all.forall(p => roundTrip(p)._1 == p))
      assert(sheets.forall(s => roundTrip(s)._1 == s))
    }

    "opaque types are validated on decode" in {
      val bad = fromJson[EmailAddress]("\"not-an-email\"")
      val ok  = fromJson[EmailAddress]("\"Jan@Example.COM\"")
      assert(bad.isLeft)
      assert(ok == Right(EmailAddress.unsafe("jan@example.com")))
      assert(fromJson[NonEmptyChunk[Int]]("[]").isLeft)
      assert(fromJson[Map[CategoryId, Int]]("""{"  ":1}""").isLeft)
    }

    "LocalizedString, Money and id-keyed maps encode compactly" in {
      val ls = LocalizedString("Hello", "Ahoj")
      assert(toJson(ls) == """{"En":"Hello","Cs":"Ahoj"}""")
      // BigDecimal travels as a JSON string, so amounts never lose precision in transit.
      assert(toJson(Money("12.50")) == "\"12.50\"")
      assert(fromJsonUnsafe[Money]("\"12.50\"") == Money("12.50"))
      assert(fromJsonUnsafe[LocalizedString](toJson(ls)) == ls)
      assert(toJson(Map(CategoryId.unsafe("flyers") -> 1)) == """{"flyers":1}""")
    }

    "recursive error ADTs with NonEmptyChunk round-trip" in {
      val leaf: CatalogError = CatalogError.CategoryNotFound(CategoryId.unsafe("flyers"))
      val err: CatalogError  = CatalogError.ConfigurationValidationFailed(
        NonEmptyChunk(leaf, CatalogError.ConfigurationValidationFailed(NonEmptyChunk.single(leaf)))
      )
      val (back, json) = roundTrip(err)
      assert(back == err)
      assert(json.contains("CategoryNotFound"))
    }

    "notification channels, recipients and rendered messages round-trip" in {
      val recipients = List(
        Recipient("Jana Nováková", Language.Cs, RecipientAddress.Email(EmailAddress.unsafe("jana@example.cz"))),
        Recipient("John Doe", Language.En, RecipientAddress.Sms(NonEmptyString.unsafe("+420777123456"))),
        Recipient("Petr Svoboda", Language.Cs, RecipientAddress.WhatsApp(NonEmptyString.unsafe("+420601999888")))
      )
      val messages: List[RenderedMessage] = List(
        RenderedMessage.Email("Order ORD-1 received", "Plain text body", "<p>HTML body</p>"),
        RenderedMessage.Sms("Order ORD-1 is ready for pickup."),
        RenderedMessage.WhatsApp("order_ready", "cs", List("ORD-1", "Praha 1"))
      )
      assert(NotificationChannel.values.forall(ch => roundTrip(ch)._1 == ch))
      assert(NotificationKind.values.forall(k => roundTrip(k)._1 == k))
      assert(DeliveryStatus.values.forall(s => roundTrip(s)._1 == s))
      assert(recipients.forall(r => roundTrip(r)._1 == r))
      assert(messages.forall(m => roundTrip(m)._1 == m))
      assert(fromJson[NotificationId]("\"   \"").isLeft)
      assert(fromJson[NotificationId]("\"order/1/email\"") == Right(NotificationId.unsafe("order/1/email")))
    }
  }
