package mpbuilder.httpclient

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.api.ApiError
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.ApiTapir.ApiFailure
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import sttp.client4.*
import sttp.model.{Header, ResponseMetadata, StatusCode, Uri}
import sttp.tapir.{DecodeResult, PublicEndpoint}
import sttp.tapir.client.sttp4.SttpClientInterpreter
import zio.*

import java.nio.charset.StandardCharsets

/** A request body: text (JSON) or raw binary octets (upload parts). */
enum RequestBody derives CanEqual:
  case Text(text: String)
  case Bytes(bytes: Chunk[Byte])

/** A raw HTTP exchange. Platform-specific: zio-http's client on the JVM, `window.fetch` in the browser.
  * Transport failures (connection refused, …) are defects — the UI renders them as unexpected errors.
  */
trait HttpTransport:
  def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): UIO[HttpTransport.Response]

  def getBytes(url: String, headers: Seq[(String, String)]): UIO[HttpTransport.BinaryResponse]

object HttpTransport:
  /** A response of any status (non-2xx responses are returned, not raised), its body read as UTF-8 text. */
  final case class Response(status: Int, body: String, headers: Seq[(String, String)] = Nil):
    def isSuccess: Boolean = status >= 200 && status < 300

  /** A response of any status whose body is raw bytes (authenticated file downloads). */
  final case class BinaryResponse(
      status: Int,
      contentType: Option[String],
      contentDisposition: Option[String],
      bytes: Array[Byte],
      headers: Seq[(String, String)] = Nil
  ):
    def isSuccess: Boolean                = status >= 200 && status < 300
    def bodyUtf8: String                  = new String(bytes, StandardCharsets.UTF_8)
    def allHeaders: Seq[(String, String)] =
      if headers.nonEmpty then headers
      else contentType.map("Content-Type" -> _).toSeq ++ contentDisposition.map("Content-Disposition" -> _).toSeq

  /** Extracts the filename from a `Content-Disposition` header value. */
  def fileNameOf(contentDisposition: Option[String]): Option[String] =
    contentDisposition.flatMap { cd =>
      val idx = cd.indexOf("filename=")
      if idx < 0 then None
      else Some(cd.substring(idx + 9).trim.stripPrefix("\"").takeWhile(c => c != '"' && c != ';')).filter(_.nonEmpty)
    }

  /** The platform's default transport (see `scala-jvm` / `scala-js`). */
  def default: HttpTransport = PlatformHttpTransport

  /** Reports every exchange of `underlying`: `started` before it, `finished` after it (on success, failure and
    * interruption alike) — e.g. the page's network activity bar.
    */
  def tracked(underlying: HttpTransport, started: UIO[Unit], finished: UIO[Unit]): HttpTransport =
    new HttpTransport:
      def send(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody]): UIO[Response] =
        ZIO.acquireReleaseWith(started)(_ => finished)(_ => underlying.send(method, url, headers, body))

      def getBytes(url: String, headers: Seq[(String, String)]): UIO[BinaryResponse] =
        ZIO.acquireReleaseWith(started)(_ => finished)(_ => underlying.getBytes(url, headers))

/** Executes shared Tapir endpoint definitions over [[HttpTransport]] using Tapir's [[SttpClientInterpreter]].
  *
  * Every URL, HTTP method, path/header encoding, JSON codec, and typed `ApiError[E]` decoding comes straight
  * from the shared Tapir endpoint definition — zero duplicated route or codec wiring on the client.
  */
final class TapirCaller[E](transport: HttpTransport, baseUrl: String)(using errorCodec: JsonValueCodec[E]):

  /** The API origin (and path prefix) every root-relative URL is resolved against; empty = the page's origin. */
  val root: String = baseUrl.stripSuffix("/")

  private val baseUri: Option[Uri] =
    if root.isEmpty then None else Some(Uri.unsafeParse(root))

  private val interpreter: SttpClientInterpreter = SttpClientInterpreter()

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

  /** Calls a shared Tapir endpoint (JSON, binary upload, or 204 No Content). */
  def call[I, O](endpoint: PublicEndpoint[I, ApiFailure[E], O, Any], input: I): IO[E, O] =
    execute(endpoint, input, binaryResponse = false)

  /** Calls a shared Tapir `GET` endpoint whose success body is raw binary bytes (preserves exact bytes in browser). */
  def callBinary[I, O](endpoint: PublicEndpoint[I, ApiFailure[E], O, Any], input: I): IO[E, O] =
    execute(endpoint, input, binaryResponse = true)

  private def execute[I, O](
      endpoint: PublicEndpoint[I, ApiFailure[E], O, Any],
      input: I,
      binaryResponse: Boolean
  ): IO[E, O] =
    val req    = interpreter.toRequest(endpoint, baseUri)(input)
    val rawUrl = req.uri.toString
    val url    =
      if baseUri.isEmpty && !rawUrl.startsWith("/") && !rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")
      then "/" + rawUrl
      else rawUrl
    val reqHeaders = req.headers.map(h => h.name -> h.value)
    val reqBody    = req.body match
      case NoBody                  => None
      case StringBody(s, _, _)     => Some(RequestBody.Text(s))
      case ByteArrayBody(bytes, _) => Some(RequestBody.Bytes(Chunk.fromArray(bytes)))
      case other                   => throw new UnsupportedOperationException(s"Unsupported sttp request body: $other")

    val wire: UIO[(Int, Seq[(String, String)], Array[Byte])] =
      if binaryResponse then transport.getBytes(url, reqHeaders).map(r => (r.status, r.allHeaders, r.bytes))
      else
        transport.send(req.method.method, url, reqHeaders, reqBody).map { r =>
          (r.status, r.headers, r.body.getBytes(StandardCharsets.UTF_8))
        }

    wire.flatMap { case (status, respHeaders, bytes) =>
      val meta = ResponseMetadata(StatusCode(status), "", respHeaders.map((k, v) => Header(k, v)))
      evalResponseAs(req.response.delegate, bytes, meta) match
        case DecodeResult.Value(Right(o))          => ZIO.succeed(o)
        case DecodeResult.Value(Left((_, apiErr))) => ZIO.fail(apiErr.error)
        case failure: DecodeResult.Failure         =>
          val preview = new String(bytes, StandardCharsets.UTF_8).take(500)
          ZIO.die(new RuntimeException(s"${req.method.method} $url failed with HTTP $status ($failure): $preview"))
    }

  private def evalResponseAs[T](ra: GenericResponseAs[T, ?], bytes: Array[Byte], meta: ResponseMetadata): T =
    ra match
      case IgnoreResponse                         => ().asInstanceOf[T]
      case ResponseAsByteArray                    => bytes.asInstanceOf[T]
      case d: ResponseAsDelegate[?, ?]            => evalResponseAs(d.delegate, bytes, meta).asInstanceOf[T]
      case ResponseAsFromMetadata(conds, default) =>
        val chosen =
          conds.collectFirst { case ConditionalResponseAs(cond, next) if cond(meta) => next }.getOrElse(default)
        evalResponseAs(chosen, bytes, meta).asInstanceOf[T]
      case MappedResponseAs(raw, f, _) =>
        f(evalResponseAs(raw, bytes, meta), meta).asInstanceOf[T]
      case other =>
        throw new UnsupportedOperationException(s"Unsupported sttp ResponseAs: $other")
