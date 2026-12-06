package mpbuilder.app

import kyo.*
import mpbuilder.app.http.HttpConfig
import mpbuilder.notifications.templates.BrandingSettings
import mpbuilder.platform.config.EnvReader

/** Shared `EnvReader` combinators used by both production (`ProdConfig`) and dev (`MemoryConfig`, `DevPostgresConfig`). */
object ConfigReaders:

  def http(
      defaultHost: String = "0.0.0.0",
      defaultPort: Int = 8080,
      defaultCors: String = "*",
  ): EnvReader[HttpConfig] =
    val corsReader: EnvReader[String] =
      EnvReader.withDefaultAs("CORS_ORIGINS", defaultCors) { raw =>
        raw.split(',').map(_.trim).filter(_.nonEmpty).toList match
          case Nil           => Right(defaultCors)
          case single :: Nil => Right(single)
          case many          => Left(s"CORS_ORIGINS accepts `*` or a single origin, got: ${many.mkString(", ")}")
      }
    EnvReader.map3(
      EnvReader.withDefault("HOST", defaultHost),
      EnvReader.port("PORT", defaultPort),
      corsReader,
    )(HttpConfig.apply)

  def httpFromEnv(env: Map[String, String])(using Frame): HttpConfig < Abort[String] =
    http().parse(env)

  val branding: EnvReader[BrandingSettings] =
    EnvReader.optional("STOREFRONT_URL").map { url =>
      BrandingSettings(accountUrl = url.map(u => s"${u.stripSuffix("/")}/#/account"))
    }

  val mailAllowSuffixes: EnvReader[List[String]] =
    EnvReader.csv("MAIL_ALLOW_SUFFIXES", lowercase = true)
