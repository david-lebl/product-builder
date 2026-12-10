package mpbuilder.httpclient

import kyo.*
import mpbuilder.api.ApiError
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import mpbuilder.ui.kit.components.NetworkActivity

/** A request body: text (JSON) or raw binary octets (upload parts). */
enum RequestBody derives CanEqual:
  case Text(text: String)
  case Bytes(bytes: Span[Byte])

/** A raw HTTP exchange. Platform-specific: kyo-http's client on the JVM, `window.fetch` in the browser.
  * Transport failures (connection refused, …) are panics — the UI renders them as unexpected errors.
  */
trait HttpTransport:
  def send(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody])(using
      Frame
  ): HttpTransport.Response < Async

  def getBytes(url: String, headers: Seq[(String, String)])(using Frame): HttpTransport.BinaryResponse < Async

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
      def send(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody])(using
          Frame
      ): Response < Async =
        activity.track(underlying.send(method, url, headers, body))

      def getBytes(url: String, headers: Seq[(String, String)])(using Frame): BinaryResponse < Async =
        activity.track(underlying.getBytes(url, headers))

/** Calls one BFF of the `/api/v1` JSON API: JSON bodies via kyo-schema, `Authorization: Bearer` sessions and
  * the typed error envelope (`{"message": …, "error": E}`) decoded back into the facade error `E`.
  */
final class ApiCaller[E](transport: HttpTransport, baseUrl: String)(using errorSchema: Schema[E]):

  /** The API origin (and path prefix) every root-relative URL is resolved against; empty = the page's origin. */
  val root: String = baseUrl.stripSuffix("/")

  def json[B](body: B)(using Schema[B], Frame): Option[RequestBody] = Some(RequestBody.Text(JsonSupport.toJson(body)))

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
    JsonSupport.fromJson[ApiError[E]](resp.body).toOption.map(_.error)

  private def exchange(
      method: String,
      path: String,
      token: Option[SessionToken],
      body: Option[RequestBody],
      extraHeaders: Seq[(String, String)]
  )(using Frame): HttpTransport.Response < (Async & Abort[E]) =
    val contentType = body.map {
      case RequestBody.Text(_)  => "Content-Type" -> "application/json"
      case RequestBody.Bytes(_) => "Content-Type" -> "application/octet-stream"
    }
    val headers = Seq("Accept" -> "application/json") ++ contentType ++ token.map(bearer) ++ extraHeaders
    transport.send(method, root + path, headers, body).map { resp =>
      if resp.isSuccess then resp
      else
        errorOf(resp) match
          case Some(error) => Abort.fail(error)
          case None        =>
            Abort.panic(new RuntimeException(s"$method $path failed with HTTP ${resp.status}: ${resp.body.take(500)}"))
    }

  /** A call answering with a JSON body of type `A`. */
  def call[A](
      method: String,
      path: String,
      token: Option[SessionToken] = None,
      body: Option[RequestBody] = None,
      headers: Seq[(String, String)] = Nil
  )(using Schema[A], Frame): A < (Async & Abort[E]) =
    exchange(method, path, token, body, headers).map { resp =>
      JsonSupport.fromJson[A](resp.body) match
        case Right(a)  => a
        case Left(err) => Abort.panic(new RuntimeException(s"$method $path: undecodable response ($err)"))
    }

  /** A call answering `204 No Content`. */
  def callUnit(method: String, path: String, token: Option[SessionToken] = None, body: Option[RequestBody] = None)(using
      Frame
  ): Unit < (Async & Abort[E]) =
    exchange(method, path, token, body, Nil).unit

  /** An authenticated `GET` answering with raw binary bytes (or a typed error envelope on non-2xx). */
  def callBytes(path: String, token: Option[SessionToken] = None)(using
      Frame
  ): HttpTransport.BinaryResponse < (Async & Abort[E]) =
    val headers = token.map(bearer).toSeq
    transport.getBytes(root + path, headers).map { resp =>
      if resp.isSuccess then resp
      else
        errorOf(HttpTransport.Response(resp.status, resp.bodyUtf8)) match
          case Some(error) => Abort.fail(error)
          case None        =>
            Abort.panic(new RuntimeException(s"GET $path failed with HTTP ${resp.status}: ${resp.bodyUtf8.take(500)}"))
    }
