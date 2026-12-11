package mpbuilder.platform
package config

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.testkit.*

class EnvReaderSpec extends CESpec:

  private final case class Sample(
      name: String,
      port: Int,
      flag: Boolean,
      timeout: FiniteDuration,
      list: List[String],
      level: String
  )

  "EnvReader" - {
    "treats missing and blank values as unset" in {
      val env = Map("A" -> "  ", "B" -> "", "C" -> "  hello  ")
      val a   = EnvReader.optional[String]("A").parse(env)
      val b   = EnvReader.optional[String]("B").parse(env)
      val c   = EnvReader.optional[String]("C").parse(env)
      val d   = EnvReader.optional[String]("D").parse(env)
      val w   = EnvReader.withDefault("A", "fallback").parse(env)
      assert(a == Right(None))
      assert(b == Right(None))
      assert(c == Right(Some("hello")))
      assert(d == Right(None))
      assert(w == Right("fallback"))
    }

    "builds a case class from typed readers via ciris ConfigDecoder (Int, Boolean, FiniteDuration), csv and oneOf" in {
      val env = Map(
        "PORT"    -> "8080",
        "FLAG"    -> "TRUE",
        "TIMEOUT" -> "30s",
        "LIST"    -> " a , b , , c ",
        "LEVEL"   -> "WARN"
      )
      val reader = EnvReader.product[Sample](
        (
          EnvReader.withDefault("NAME", "default"),
          EnvReader.required[Int]("PORT"),
          EnvReader.withDefault("FLAG", false),
          EnvReader.withDefault("TIMEOUT", 1.second),
          EnvReader.csv("LIST"),
          EnvReader.oneOf("LEVEL", "info")("debug" -> "debug", "info" -> "info", "warn" -> "warn")
        )
      )
      assert(reader.parse(env) == Right(Sample("default", 8080, true, 30.seconds, List("a", "b", "c"), "warn")))
    }

    "accumulates the errors of every field in one pass" in {
      val reader = EnvReader.product[(String, Int, Boolean, String)](
        (
          EnvReader.required[String]("DB_URL", "e.g. postgresql://…"),
          EnvReader.withDefault("PORT", 8080).ensure(_ < 65536, p => s"Invalid PORT '$p'"),
          EnvReader.withDefault("SEED", true),
          EnvReader.oneOf("MODE", "a")("a" -> "a")
        )
      )
      val env = Map("PORT" -> "99999", "SEED" -> "maybe", "MODE" -> "z")
      val msg = reader.parse(env).left.getOrElse(fail("expected errors"))
      assert(msg.contains("DB_URL is not set (e.g. postgresql://…)"))
      assert(msg.contains("Invalid PORT '99999'"))
      assert(msg.contains("Invalid SEED 'maybe'"))
      assert(msg.contains("Unknown MODE 'z' (expected one of: a)"))
    }

    "flatMap reads dependent variables only for the chosen branch" in {
      val reader = EnvReader
        .oneOf("MAIL", "log")(
          "log"  -> EnvReader.succeed("log"),
          "smtp" -> EnvReader.required[String]("SMTP_HOST").map(h => s"smtp:$h")
        )
        .flatMap(identity)
      val log  = reader.parse(Map.empty)
      val smtp = reader.parse(Map("MAIL" -> "SMTP", "SMTP_HOST" -> "relay"))
      val bad  = reader.parse(Map("MAIL" -> "smtp"))
      assert(log == Right("log"))
      assert(smtp == Right("smtp:relay"))
      assert(bad.left.exists(_.contains("SMTP_HOST")))
    }
  }
