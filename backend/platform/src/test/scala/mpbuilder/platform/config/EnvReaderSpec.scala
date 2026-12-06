package mpbuilder.platform
package config

import kyo.*
import kyo.test.Test

class EnvReaderSpec extends Test[Any]:

  private final case class Sample(
      name: String,
      port: Int,
      flag: Boolean,
      timeout: Duration,
      list: List[String],
      level: String
  )

  "EnvReader" - {
    "treats missing and blank values as unset" in {
      val env = Map("A" -> "  ", "B" -> "", "C" -> "  hello  ")
      for
        a <- Abort.run[String](EnvReader.optional[String]("A").parse(env))
        b <- Abort.run[String](EnvReader.optional[String]("B").parse(env))
        c <- Abort.run[String](EnvReader.optional[String]("C").parse(env))
        d <- Abort.run[String](EnvReader.optional[String]("D").parse(env))
        w <- Abort.run[String](EnvReader.withDefault("A", "fallback").parse(env))
      yield
        assert(a.value.contains(None))
        assert(b.value.contains(None))
        assert(c.value.contains(Some("hello")))
        assert(d.value.contains(None))
        assert(w.value.contains("fallback"))
    }

    "builds a case class from typed readers via kyo System.Parser (Int, Boolean, Duration), csv and oneOf" in {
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
      Abort.run[String](reader.parse(env)).map { res =>
        assert(res.value.contains(Sample("default", 8080, true, 30.seconds, List("a", "b", "c"), "warn")))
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
      Abort.run[String](reader.parse(env)).map { res =>
        val msg = res.failure.get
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
      for
        log  <- Abort.run[String](reader.parse(Map.empty))
        smtp <- Abort.run[String](reader.parse(Map("MAIL" -> "SMTP", "SMTP_HOST" -> "relay")))
        bad  <- Abort.run[String](reader.parse(Map("MAIL" -> "smtp")))
      yield
        assert(log.value.contains("log"))
        assert(smtp.value.contains("smtp:relay"))
        assert(bad.failure.exists(_.contains("SMTP_HOST")))
    }
  }
