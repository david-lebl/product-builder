package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO
import io.circe.{Decoder, Encoder}
import mpbuilder.api.ApiError
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.identity.SessionToken
import cats.syntax.all.*
import mpbuilder.json.JsonSupport
import mpbuilder.ui.kit.components.NetworkActivity
import mpbuilder.ui.shared.Cats

/** A request body: text (JSON) or raw binary octets (upload parts). */
enum RequestBody derives CanEqual:
  case Text(text: String)
  case Bytes(bytes: Array[Byte])

/** A raw HTTP exchange. Platform-specific: http4s' Ember client on the JVM, `window.fetch` in the browser.
  * Transport failures (connection refused, …) are failed `IO`s (defects) — the UI renders them as unexpected errors.
  */
trait HttpTransport:
  def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): IO[HttpTransport.Response]

  def getBytes(url: String, headers: Seq[(String, String)]): IO[HttpTransport.BinaryResponse]

object HttpTransport:
  /** A response of any status (non-2xx responses are returned, not raised), its body read as UTF-8 text. */
  final case class Response(status: Int, body: String):
    def isSuccess: Boolean = status >= 200 && status < 300

  /** A response of any status whose body is raw bytes (authenticated file downloads). */
  final case class BinaryResponse(
      status: Int,
      contentType: Option[String],
      contentDisposition: Option[String],
      bytes: Array[Byte]
  ):
    def isSuccess: Boolean          = status >= 200 && status < 300
    def bodyUtf8: String            = new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
    def fileNameOpt: Option[String] =
      contentDisposition.flatMap { cd =>
        val idx = cd.indexOf("filename=")
        if idx < 0 then None
        else Some(cd.substring(idx + 9).trim.stripPrefix("\"").takeWhile(c => c != '"' && c != ';')).filter(_.nonEmpty)
      }

  /** The platform's default transport (see `scala-jvm` / `scala-js`). */
  def default: HttpTransport = PlatformHttpTransport

  /** Counts every exchange of `underlying` in `activity` (released on success, failure and interruption alike). */
  def tracked(underlying: HttpTransport, activity: NetworkActivity): HttpTransport =
    new HttpTransport:
      def send(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody]): IO[Response] =
        Cats.run(activity.track(Cats.get(underlying.send(method, url, headers, body))))

      def getBytes(url: String, headers: Seq[(String, String)]): IO[BinaryResponse] =
        Cats.run(activity.track(Cats.get(underlying.getBytes(url, headers))))

/** Calls one BFF of the `/api/v1` JSON API: JSON bodies via circe, `Authorization: Bearer` sessions and
  * the typed error envelope (`{"message": …, "error": E}`) decoded back into the facade error `E`.
  */
final class ApiCaller[E](transport: HttpTransport, baseUrl: String)(using errorDecoder: Decoder[E]):

  /** The API origin (and path prefix) every root-relative URL is resolved against; empty = the page's origin. */
  val root: String = baseUrl.stripSuffix("/")

  def json[B](body: B)(using Encoder[B]): Option[RequestBody] = Some(RequestBody.Text(JsonSupport.toJson(body)))

  /** `url` resolved against the API: root-relative URLs (`/api/v1/...`) get the API origin, others are kept. */
  def resolve(url: String): String =
    if url.startsWith("/") && !url.startsWith("//") then root + url else url

  /** Whether `url` (already [[resolve]]d) points at this API — the only host a session token is ever sent to. */
  def isApiUrl(url: String): Boolean =
    if root.isEmpty then url.startsWith("/") && !url.startsWith("//") else url == root || url.startsWith(root + "/")

  /** The `Authorization` header carrying `token`. */
  def bearer(token: SessionToken): (String, String) = "Authorization" -> s"Bearer ${token.value}"

  /** The facade error of a non-2xx response carrying the API's error envelope; `None` for anything else. */
  def errorOf(resp: HttpTransport.Response): Option[E] =
    io.circe.parser.parse(resp.body).toOption.flatMap(_.hcursor.downField("error").as[E].toOption)

  private def exchange(
      method: String,
      path: String,
      token: Option[SessionToken],
      body: Option[RequestBody],
      extraHeaders: Seq[(String, String)]
  ): EitherT[IO, E, HttpTransport.Response] =
    val contentType = body.map {
      case RequestBody.Text(_)  => "Content-Type" -> "application/json"
      case RequestBody.Bytes(_) => "Content-Type" -> "application/octet-stream"
    }
    val headers = Seq("Accept" -> "application/json") ++ contentType ++ token.map(bearer) ++ extraHeaders
    EitherT(transport.send(method, root + path, headers, body).flatMap { resp =>
      if resp.isSuccess then IO.pure(Right(resp))
      else
        errorOf(resp) match
          case Some(error) => IO.pure(Left(error))
          case None        =>
            IO.raiseError(
              new RuntimeException(s"$method $path failed with HTTP ${resp.status}: ${resp.body.take(500)}")
            )
    })

  /** A call answering with a JSON body of type `A`. */
  def call[A](
      method: String,
      path: String,
      token: Option[SessionToken] = None,
      body: Option[RequestBody] = None,
      headers: Seq[(String, String)] = Nil
  )(using Decoder[A]): EitherT[IO, E, A] =
    exchange(method, path, token, body, headers).semiflatMap { resp =>
      JsonSupport.fromJson[A](resp.body) match
        case Right(a)  => IO.pure(a)
        case Left(err) => IO.raiseError(new RuntimeException(s"$method $path: undecodable response ($err)"))
    }

  /** A call answering `204 No Content`. */
  def callUnit(
      method: String,
      path: String,
      token: Option[SessionToken] = None,
      body: Option[RequestBody] = None
  ): EitherT[IO, E, Unit] =
    exchange(method, path, token, body, Nil).void

  /** An authenticated `GET` answering with raw binary bytes (or a typed error envelope on non-2xx). */
  def callBytes(path: String, token: Option[SessionToken] = None): EitherT[IO, E, HttpTransport.BinaryResponse] =
    val headers = token.map(bearer).toSeq
    EitherT(transport.getBytes(root + path, headers).flatMap { resp =>
      if resp.isSuccess then IO.pure(Right(resp))
      else
        errorOf(HttpTransport.Response(resp.status, resp.bodyUtf8)) match
          case Some(error) => IO.pure(Left(error))
          case None        =>
            IO.raiseError(
              new RuntimeException(s"GET $path failed with HTTP ${resp.status}: ${resp.bodyUtf8.take(500)}")
            )
    })
