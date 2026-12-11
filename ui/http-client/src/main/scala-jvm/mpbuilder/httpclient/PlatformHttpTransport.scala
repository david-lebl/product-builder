package mpbuilder.httpclient

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import org.http4s.{Header, Method, Request, Uri}
import org.typelevel.ci.CIString

import scala.concurrent.duration.*

/** JVM transport on http4s' Ember client (non-2xx responses are returned, not raised). One client for the process
  * lifetime, created on first use; binary bodies (upload parts) get a long timeout.
  */
object PlatformHttpTransport extends HttpTransport:

  private lazy val client: Client[IO] =
    EmberClientBuilder
      .default[IO]
      .withTimeout(10.minutes)
      .withIdleConnectionTime(11.minutes)
      .build
      .allocated
      .unsafeRunSync()
      ._1

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): IO[HttpTransport.Response] =
    request(method, url, headers, body).flatMap { req =>
      client.run(req).use(res => res.bodyText.compile.string.map(HttpTransport.Response(res.status.code, _)))
    }

  override def getBytes(url: String, headers: Seq[(String, String)]): IO[HttpTransport.BinaryResponse] =
    request("GET", url, headers, None).flatMap { req =>
      client.run(req).use { res =>
        val ct = res.headers.get(CIString("Content-Type")).map(_.head.value)
        val cd = res.headers.get(CIString("Content-Disposition")).map(_.head.value)
        res.body.compile.to(Array).map(HttpTransport.BinaryResponse(res.status.code, ct, cd, _))
      }
    }

  private def request(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): IO[Request[IO]] =
    for
      m   <- IO.fromEither(Method.fromString(method))
      uri <- IO.fromEither(Uri.fromString(url))
    yield
      // Sized entities (Content-Length, like a browser), never chunked; the caller's headers win over the defaults.
      val withBody = body match
        case Some(RequestBody.Text(text))   => Request[IO](m, uri).withEntity(text.getBytes("UTF-8"))
        case Some(RequestBody.Bytes(bytes)) => Request[IO](m, uri).withEntity(bytes)
        case None                           => Request[IO](m, uri)
      withBody.putHeaders(headers.map((k, v) => Header.Raw(CIString(k), v))*)
