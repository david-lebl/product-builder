package mpbuilder.customers.ares

import cats.effect.{IO, Resource}
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import org.http4s.headers.Accept
import org.http4s.{MediaType, Method, Request, Uri}
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.noop.NoOpFactory

/** JVM & Scala Native transport on http4s' Ember client (non-2xx responses are returned, not raised).
  *
  * Uses a scoped client per request by default (avoiding `unsafeRunSync()` on Scala Native), or wrap a shared
  * `Client[IO]` via [[PlatformAresHttp.fromClient]].
  */
private[ares] object PlatformAresHttp extends AresHttp:
  private given LoggerFactory[IO] = NoOpFactory[IO]

  def fromClient(client: Client[IO]): AresHttp = new AresHttp:
    override def get(url: String): IO[AresHttp.Response] =
      IO.fromEither(Uri.fromString(url)).flatMap { uri =>
        client.run(Request[IO](Method.GET, uri).putHeaders(Accept(MediaType.application.json))).use { res =>
          res.bodyText.compile.string.map(AresHttp.Response(res.status.code, _))
        }
      }

  def resource: Resource[IO, AresHttp] =
    EmberClientBuilder.default[IO].build.map(fromClient)

  override def get(url: String): IO[AresHttp.Response] =
    resource.use(_.get(url))
