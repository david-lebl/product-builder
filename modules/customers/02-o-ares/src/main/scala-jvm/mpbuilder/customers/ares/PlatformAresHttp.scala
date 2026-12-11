package mpbuilder.customers.ares

import cats.effect.{IO, Resource}
import cats.effect.unsafe.implicits.global
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import org.http4s.headers.Accept
import org.http4s.{MediaType, Method, Request, Uri}

/** JVM transport on http4s' Ember client (non-2xx responses are returned, not raised). One client for the process
  * lifetime, created on first use.
  */
private[ares] object PlatformAresHttp extends AresHttp:
  private lazy val client: Client[IO] =
    EmberClientBuilder.default[IO].build.allocated.unsafeRunSync()._1

  override def get(url: String): IO[AresHttp.Response] =
    IO.fromEither(Uri.fromString(url)).flatMap { uri =>
      client.run(Request[IO](Method.GET, uri).putHeaders(Accept(MediaType.application.json))).use { res =>
        res.bodyText.compile.string.map(AresHttp.Response(res.status.code, _))
      }
    }
