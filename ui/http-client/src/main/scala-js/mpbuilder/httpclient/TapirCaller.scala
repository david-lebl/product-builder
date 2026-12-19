package mpbuilder.httpclient

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.api.ApiTapir.ApiFailure
import mpbuilder.identity.SessionToken
import sttp.model.Uri
import sttp.tapir.PublicEndpoint
import sttp.tapir.client.sttp4.SttpClientInterpreter

import java.nio.charset.StandardCharsets
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** Executes shared Tapir endpoint definitions asynchronously over [[HttpTransport]] using [[SttpClientInterpreter]]. */
final class TapirCaller[E](transport: HttpTransport, baseUrl: String)(using errorCodec: JsonValueCodec[E]):

  /** The API origin (and path prefix) every root-relative URL is resolved against; empty = the page's origin. */
  val root: String = baseUrl.stripSuffix("/")

  private val baseUri: Option[Uri] =
    if root.isEmpty then None else Some(Uri.unsafeParse(root))

  private val interpreter: SttpClientInterpreter = SttpClientInterpreter()

  /** `url` resolved against the API: root-relative URLs (`/api/v1/...`) get the API origin, others are kept. */
  def resolve(url: String): String = TapirWire.resolve(root, url)

  /** Whether `url` (already [[resolve]]d) points at this API — the only host a session token is ever sent to. */
  def isApiUrl(url: String): Boolean = TapirWire.isApiUrl(root, url)

  /** The `Authorization` header carrying `token`. */
  def bearer(token: SessionToken): (String, String) = TapirWire.bearer(token)

  /** The facade error of a non-2xx response carrying the API's error envelope; `None` for anything else. */
  def errorOf(resp: HttpTransport.Response): Option[E] = TapirWire.errorOf[E](resp)

  /** Calls a shared Tapir endpoint (JSON, binary upload, or 204 No Content). */
  def call[I, O](endpoint: PublicEndpoint[I, ApiFailure[E], O, Any], input: I): Future[Either[E, O]] =
    val req = TapirWire.prepare(interpreter, baseUri, endpoint, input)
    transport.send(req.method, req.url, req.headers, req.body).map { r =>
      req.decode(r.status, r.headers, r.body.getBytes(StandardCharsets.UTF_8))
    }

  /** Calls a shared Tapir `GET` endpoint whose success body is raw binary bytes (preserves exact bytes in browser). */
  def callBinary[I, O](endpoint: PublicEndpoint[I, ApiFailure[E], O, Any], input: I): Future[Either[E, O]] =
    val req = TapirWire.prepare(interpreter, baseUri, endpoint, input)
    transport.getBytes(req.url, req.headers).map { r =>
      req.decode(r.status, r.allHeaders, r.bytes)
    }
