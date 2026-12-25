package mpbuilder.rustfixtures

import mpbuilder.api.{ApiConventions, ApiError}
import mpbuilder.backoffice.BackofficeError
import mpbuilder.storefront.StorefrontError

import java.nio.file.Path
import scala.collection.mutable

/** Writes `rust/fixtures/<context>/<Type>.json` (+ `.messages.json` for error types) and reports what it could not
  * produce.
  */
object GoldenWriter:

  final case class Report(
      written: List[(String, Int)],
      empty: List[String],
      rejected: List[String],
      reencodedDifferently: List[String],
      generatedOnly: List[String]
  )

  def write(golden: Golden, fixturesDir: Path): Report =
    val written  = mutable.ListBuffer.empty[(String, Int)]
    val empty    = mutable.ListBuffer.empty[String]
    val rejected = mutable.ListBuffer.empty[String]
    val differs  = mutable.ListBuffer.empty[String]
    val genOnly  = mutable.ListBuffer.empty[String]
    golden.types.foreach { t =>
      val kept = golden.valuesOf(t).flatMap { (json, origin) =>
        t.roundTrip(json) match
          case Left(err) =>
            rejected += s"$t ($origin): $err — $json".take(400)
            None
          case Right(again) =>
            if again != json then differs += s"$t: $json  =>  $again".take(400)
            Some(json)
      }
      if t.runtimeClass.isDefined && golden.valuesOf(t).forall(_._2 == "generated") then genOnly += t.toString
      if kept.isEmpty then empty += t.toString
      else
        Golden.write(fixturesDir.resolve(t.context).resolve(s"${t.name}.json"), Golden.arrayOf(kept))
        written += t.toString -> kept.size
        if t.name.endsWith("Error") || t.name.endsWith("Rejection") then
          val entries = kept.flatMap(json => messageEntry(t, json))
          if entries.nonEmpty then
            Golden.write(fixturesDir.resolve(t.context).resolve(s"${t.name}.messages.json"), Golden.arrayOf(entries))
    }
    writeEnvelopes(golden, fixturesDir)
    Report(written.toList, empty.toList, rejected.toList, differs.toList, genOnly.toList)

  /** `{"value": <error>, "message": <its message>, "status": <ApiConventions.statusOf>}`. */
  private def messageEntry(t: FixtureType[?], json: String): Option[String] =
    val value = com.github.plokhotnyuk.jsoniter_scala.core.readFromString(json)(using t.codec)
    messageOf(value).map { msg =>
      val status = value match
        case p: Product => ApiConventions.statusOf(p)
        case _          => 0
      s"""{"value":$json,"message":${Golden.str(msg)},"status":$status}"""
    }

  def messageOf(value: Any): Option[String] =
    try
      val m = value.getClass.getMethod("message")
      Option(m.invoke(value)).collect { case s: String => s }
    catch case _: NoSuchMethodException => None

  /** `ApiError` envelopes (`{"message", "error"}`) for every BFF error sample. */
  private def writeEnvelopes(golden: Golden, fixturesDir: Path): Unit =
    def envelopes[E](name: String, ctx: String)(using
        ec: com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec[E],
        ac: com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec[ApiError[E]]
    ): Unit =
      golden.types.find(t => t.context == ctx && t.name == name).foreach { t =>
        val values = golden.valuesOf(t).flatMap((json, _) => t.roundTrip(json).toOption.map(_ => json)).map { json =>
          val e = com.github.plokhotnyuk.jsoniter_scala.core.readFromString[E](json)
          val m = messageOf(e).getOrElse("")
          com.github.plokhotnyuk.jsoniter_scala.core.writeToString(ApiError(m, e))
        }
        Golden.write(fixturesDir.resolve(ctx).resolve(s"ApiError-$name.json"), Golden.arrayOf(values))
      }
    locally {
      import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
      envelopes[StorefrontError]("StorefrontError", "storefront")
    }
    locally {
      import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
      envelopes[BackofficeError]("BackofficeError", "backoffice")
    }
