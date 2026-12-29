package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO
import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.api.ApiError
import mpbuilder.api.ApiEndpoints.Failure
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import mpbuilder.ui.ports.NetworkActivity
import sttp.capabilities.Effect
import sttp.client4.{Backend, GenericRequest, Response}
import sttp.model.{Header, Uri}
import sttp.monad.MonadError
import sttp.tapir.{DecodeResult, PublicEndpoint}
import sttp.tapir.client.sttp4.SttpClientInterpreter

/** Platform sttp4 backends and [[NetworkActivity]] tracking. */
object HttpBackend:

  /** The platform's default sttp4 backend (Ember on JVM, `window.fetch` in the browser). */
  def default: Backend[IO] = PlatformHttpBackend.default

  /** Counts every exchange of `delegate` in `activity` (released on success, failure and cancellation alike). */
  def tracked(delegate: Backend[IO], activity: NetworkActivity): Backend[IO] =
    new Backend[IO]:
      override def send[T](request: GenericRequest[T, Effect[IO]]): IO[Response[T]] =
        activity.track(delegate.send(request))
      override def close(): IO[Unit]     = delegate.close()
      override def monad: MonadError[IO] = delegate.monad

/** Interprets shared Tapir endpoints (`StorefrontEndpoints`, `BackofficeEndpoints`) over an sttp4 [[Backend]] and
  * decodes typed BFF errors (`ApiError[E]`) back into `EitherT[IO, E, O]`.
  */
final class TapirCaller[E](backend: Backend[IO], baseUrl: String)(using JsonValueCodec[ApiError[E]]):

  /** The API origin (and path prefix) every root-relative URL is resolved against; empty = the page's origin. */
  val root: String = baseUrl.stripSuffix("/")

  private val baseUri: Option[Uri] = Option.when(root.nonEmpty)(Uri.unsafeParse(root))
  private val interpreter          = SttpClientInterpreter()

  /** `url` resolved against the API: root-relative URLs (`/api/v1/...`) get the API origin, others are kept. */
  def resolve(url: String): String =
    if url.startsWith("/") && !url.startsWith("//") then root + url else url

  /** Whether `url` (already [[resolve]]d) points at this API — the only host a session token is ever sent to. */
  def isApiUrl(url: String): Boolean =
    if root.isEmpty then url.startsWith("/") && !url.startsWith("//") else url == root || url.startsWith(root + "/")

  /** The `Authorization` header carrying `token`. */
  def bearer(token: SessionToken): (String, String) = "Authorization" -> s"Bearer ${token.value}"

  /** The facade error of a non-2xx binary-upload response carrying the API's error envelope; `None` otherwise. */
  def errorOf(resp: BinaryUpload.Response): Option[E] =
    JsonSupport.fromJson[ApiError[E]](resp.body).toOption.map(_.error)

  /** Sends `input` to `endpoint` and returns the typed output or facade error (unexpected statuses / decode failures
    * are raised as defects).
    */
  def call[I, O](endpoint: PublicEndpoint[I, Failure[E], O, Any], input: I): EitherT[IO, E, O] =
    val req = interpreter.toRequest(endpoint, baseUri)(input)
    EitherT(req.send(backend).flatMap { resp =>
      resp.body match
        case DecodeResult.Value(Right(out))          => IO.pure(Right(out))
        case DecodeResult.Value(Left((_, apiError))) => IO.pure(Left(apiError.error))
        case failure: DecodeResult.Failure           =>
          IO.raiseError(
            new RuntimeException(s"${req.method} ${req.uri} failed with HTTP ${resp.code.code}: $failure")
          )
    })

object TapirCaller:
  def headerValue(headers: List[Header], name: String): Option[String] =
    headers.find(_.name.equalsIgnoreCase(name)).map(_.value)

  def fileNameOf(headers: List[Header]): Option[String] =
    headerValue(headers, "Content-Disposition").flatMap { cd =>
      val idx = cd.indexOf("filename=")
      if idx < 0 then None
      else Some(cd.substring(idx + 9).trim.stripPrefix("\"").takeWhile(c => c != '"' && c != ';')).filter(_.nonEmpty)
    }
