package mpbuilder.platform
package config

import com.typesafe.config.{ConfigException, ConfigFactory}
import kyo.*
import mpbuilder.platform.db.DbConfig
import mpbuilder.platform.mail.{SmtpConfig, SmtpSecurity}
import mpbuilder.shared.{EmailAddress, NonEmptyString}

import java.nio.file.{Path, Paths}

/** Shared `kyo-schema` codecs for HOCON configuration models (`DbConfig`, `SmtpConfig`, `Path`,
  * `Duration`, `EmailAddress`, `NonEmptyString`).
  */
object ConfigCodecs:

  def rejected(typeName: String, reason: String)(using Frame): Nothing =
    throw ConstructorRejectedException(Seq.empty, typeName, reason)

  def validatedPort(port: Int, field: String = "port")(using Frame): Int =
    if port >= 1 && port <= 65535 then port
    else rejected(field, s"must be between 1 and 65535, got $port")

  given Schema[NonEmptyString] =
    Schema.stringSchema.transform[NonEmptyString](raw =>
      NonEmptyString(raw).fold(errs => rejected("NonEmptyString", errs.mkString("; ")), identity)
    )(_.value)

  given Schema[EmailAddress] =
    Schema.stringSchema.transform[EmailAddress](raw =>
      EmailAddress(raw.trim).fold(errs => rejected("EmailAddress", errs.mkString("; ")), identity)
    )(_.value)

  given Schema[Path] =
    Schema.stringSchema.transform[Path] { raw =>
      val trimmed = raw.trim
      if trimmed.isEmpty then rejected("Path", "must not be blank")
      else Paths.get(trimmed)
    }(_.toString)

  /** Parses HOCON duration strings (`"20s"`, `"500ms"`, `"1h"`, `"2 minutes"`) into `kyo.Duration`. */
  given Schema[Duration] =
    Schema.stringSchema.transform[Duration] { raw =>
      try
        val jDur = ConfigFactory.parseString(s"""v = "$raw"""").getDuration("v")
        Duration.fromJava(jDur)
      catch
        case e: ConfigException =>
          rejected("Duration", s"invalid duration '$raw': ${e.getMessage}")
    }(d => s"${d.toMillis}ms")

  given Schema[SmtpSecurity] =
    Schema.stringSchema.transform[SmtpSecurity](raw =>
      raw.trim.toLowerCase match
        case "starttls"      => SmtpSecurity.StartTls
        case "tls" | "smtps" => SmtpSecurity.Tls
        case "plain"         => SmtpSecurity.Plain
        case other           => rejected("SmtpSecurity", s"unknown '$other' (expected starttls, tls, or plain)")
    ) {
      case SmtpSecurity.StartTls => "starttls"
      case SmtpSecurity.Tls      => "tls"
      case SmtpSecurity.Plain    => "plain"
    }

  given Schema[DbConfig] =
    Schema.derived[DbConfig].transform[DbConfig] { c =>
      if c.url.trim.isEmpty then rejected("DbConfig", "db.url must not be empty")
      if c.user.trim.isEmpty then rejected("DbConfig", "db.user must not be empty")
      if c.maxPoolSize < 1 then rejected("DbConfig", s"db.maxPoolSize must be >= 1, got ${c.maxPoolSize}")
      c
    }(identity)

  given Schema[SmtpConfig] =
    Schema.derived[SmtpConfig].transform[SmtpConfig] { c =>
      if c.host.trim.isEmpty then rejected("SmtpConfig", "smtp.host must not be empty")
      validatedPort(c.port, "smtp.port")
      c
    }(identity)
