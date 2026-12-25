package mpbuilder.app.http

import cats.effect.IO
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory

/** JVM `LoggerFactory[IO]` backed by SLF4J for http4s Ember. */
private[http] object ServerLoggerFactory:
  given loggerFactory: LoggerFactory[IO] = Slf4jFactory.create[IO]
