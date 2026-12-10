package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.{SampleCatalog, SampleRules}
import mpbuilder.customers.*
import mpbuilder.customers.demo.{SampleCompanyRegistry, SampleCustomers}
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.json.DomainCodecs.given
import mpbuilder.json.schema.DomainSchemas.given
import mpbuilder.ordering.*
import mpbuilder.ordering.demo.SampleSeedOrders
import mpbuilder.pricing.*
import mpbuilder.pricing.sample.*
import mpbuilder.shared.*
import mpbuilder.testkit.ZSpec
import zio.json.ast.Json
import zio.schema.Schema
import zio.schema.codec.JsonCodec

/** The jsoniter codecs write the JSON; the zio-schema `Schema`s describe it in the OpenAPI document. This spec keeps
  * them honest: for the fixture data both must write the same JSON (up to `null` fields and empty collections, see
  * [[normalize]]) and each must read what the other wrote.
  */
object JsonSchemaContractSpec extends ZSpec:

  // zio-schema derives nested enums inline; give the ones checked on their own a Schema here.
  private given Schema[ProcessInk] = zio.schema.DeriveSchema.gen
  private given Schema[SpecialInk] = zio.schema.DeriveSchema.gen

  /** Fields the two may write differently without changing the meaning: `None` (zio-schema writes `null`, the codecs
    * leave it out) and empty collections of fields with a default (zio-schema leaves them out, the codecs write them).
    */
  private def normalize(json: Json): Json = json match
    case Json.Obj(fields) =>
      Json.Obj(fields.collect {
        case (k, v) if v != Json.Null && v != Json.Arr() && v != Json.Obj() => k -> normalize(v)
      })
    case Json.Arr(items) => Json.Arr(items.map(normalize))
    case other           => other

  /** Paths where two JSON documents differ (at most a few). */
  private def diff(a: Json, b: Json, path: String = "$"): List[String] = (a, b) match
    case (Json.Obj(fa), Json.Obj(fb)) =>
      val ma = fa.toMap
      val mb = fb.toMap
      (ma.keySet ++ mb.keySet).toList.sorted.flatMap { k =>
        (ma.get(k), mb.get(k)) match
          case (Some(x), Some(y)) => diff(x, y, s"$path.$k")
          case (x, y) => List(s"$path.$k: codec ${x.map(_.toString.take(80))} / schema ${y.map(_.toString.take(80))}")
      }
    case (Json.Arr(xa), Json.Arr(xb)) if xa.size == xb.size =>
      xa.zip(xb).zipWithIndex.toList.flatMap { case ((x, y), i) => diff(x, y, s"$path[$i]") }
    case _ if a == b => Nil
    case _           => List(s"$path: codec ${a.toString.take(80)} / schema ${b.toString.take(80)}")

  private def parse(raw: String): Json =
    zio.json.JsonDecoder[Json].decodeJson(raw).fold(e => throw new IllegalStateException(e), identity)

  /** Problems found for `value` (empty when the codec and the Schema agree). */
  private def disagreements[A](label: String, value: A)(using
      codec: JsonValueCodec[A],
      schema: Schema[A]
  ): List[String] =
    val viaCodec  = JsonSupport.toJson(value)
    val viaSchema = JsonCodec.jsonEncoder(schema).encodeJson(value, None).toString
    List(
      Option.when(normalize(parse(viaCodec)) != normalize(parse(viaSchema)))(
        s"$label: different JSON at\n  " + diff(normalize(parse(viaCodec)), normalize(parse(viaSchema)))
          .take(4)
          .mkString("\n  ")
      ),
      JsonCodec.jsonDecoder(schema).decodeJson(viaCodec) match
        case Right(back) if back == value => None
        case other => Some(s"$label: the Schema can't read the codec's JSON: ${other.left.toOption}")
      ,
      JsonSupport.fromJson[A](viaSchema) match
        case Right(back) if back == value => None
        case other => Some(s"$label: the codec can't read the Schema's JSON: ${other.left.toOption}")
    ).flatten

  private def check[A: JsonValueCodec: Schema](label: String, values: Iterable[A]): Unit =
    val problems = values.toList.zipWithIndex.flatMap((v, i) => disagreements(s"$label #$i", v))
    assert(problems.isEmpty, problems.take(3).mkString("\n"))

  "jsoniter codecs and zio-schema Schemas describe the same JSON" - {
    "catalog, rules and configuration requests" in {
      check("ProductCatalog", List(SampleCatalog.catalog))
      check("CompatibilityRuleset", List(SampleRules.ruleset))
      check("ProductCategory", SampleCatalog.catalog.categories.values)
    }

    "pricelists, agreements, promo codes and cost sheets" in {
      check(
        "Pricelist",
        List(SamplePricelist.pricelistUsd, SamplePricelist.pricelistCzk, SamplePricelist.pricelistCzkSheet)
      )
      check("CustomerPriceAgreement", SampleAgreements.all)
      check("PromoCode", SamplePromoCodes.all)
      check("ProductionCostSheet", List(SampleCostSheets.costSheetUsd, SampleCostSheets.costSheetCzk))
    }

    "customers, companies and staff" in {
      check("CustomerView", SampleCustomers.allViews)
      check("RegisteredCompany", SampleCompanyRegistry.companies)
      check("Principal", SampleIdentity.demoStaff.map(p => p: Principal))
    }

    "order lines" in {
      check("OrderLine", SampleSeedOrders.initialOrders.flatMap(_.lines.toList))
      check("OrderStatus", SampleSeedOrders.initialOrders.map(_.status))
    }

    "design documents" in {
      check(
        "DesignDocument",
        DesignTemplates.all.map(t => DesignTemplates.instantiate(t, TemplateContext(Language.Cs, 2027)))
      )
      check("ProductionProfile", ProductionProfiles.all)
    }

    "errors and enums" in {
      check("Currency", Currency.values)
      check("ManufacturingSpeed", ManufacturingSpeed.values)
      check("CustomerTier", CustomerTier.values)
      check("ProcessInk", List(ProcessInk.None, ProcessInk.CMYK, ProcessInk.ExtendedGamut(6)))
      check("SpecialInk", SpecialInk.values)
    }
  }
