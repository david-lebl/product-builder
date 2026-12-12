package mpbuilder.httpclient

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import sttp.client4.Backend
import sttp.client4.http4s.Http4sBackend

import scala.concurrent.duration.*

/** JVM sttp4 backend over http4s' Ember client. One client for the process lifetime, created on first use; binary
  * bodies (upload parts) get a long timeout.
  */
private[httpclient] object PlatformHttpBackend:

  lazy val emberClient: Client[IO] =
    EmberClientBuilder
      .default[IO]
      .withTimeout(10.minutes)
      .withIdleConnectionTime(11.minutes)
      .build
      .allocated
      .unsafeRunSync()
      ._1

  lazy val default: Backend[IO] = Http4sBackend.usingClient(emberClient)
