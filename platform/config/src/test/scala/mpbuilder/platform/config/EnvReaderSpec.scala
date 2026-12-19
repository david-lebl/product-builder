package mpbuilder.platform
package config

import mpbuilder.testkit.*

import scala.concurrent.duration.*

class EnvReaderSpec extends OxSpec:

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
      assert(a.toOption.contains(None))
      assert(b.toOption.contains(None))
      assert(c.toOption.contains(Some("hello")))
      assert(d.toOption.contains(None))
      assert(w.toOption.contains("fallback"))
    }

    "builds a case class from typed readers via EnvParser (Int, Boolean, Duration), csv and oneOf" in {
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
      locally {
        val res = reader.parse(env)
        assert(res.toOption.contains(Sample("default", 8080, true, 30.seconds, List("a", "b", "c"), "warn")))
      }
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
      locally {
        val res = reader.parse(env)
        val msg = res.left.toOption.get
        assert(msg.contains("DB_URL is not set (e.g. postgresql://…)"))
        assert(msg.contains("Invalid PORT '99999'"))
        assert(msg.contains("Invalid SEED 'maybe'"))
        assert(msg.contains("Unknown MODE 'z' (expected one of: a)"))
      }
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
      assert(log.toOption.contains("log"))
      assert(smtp.toOption.contains("smtp:relay"))
      assert(bad.left.exists(_.contains("SMTP_HOST")))
    }
  }
