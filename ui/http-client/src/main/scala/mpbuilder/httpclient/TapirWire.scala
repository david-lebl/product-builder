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

import java.nio.charset.StandardCharsets

/** Shared Tapir wire encoding/decoding helpers reused by both JVM (sync) and JS (`Future`) [[TapirCaller]]s. */
private[httpclient] object TapirWire:

  final case class PreparedRequest[E, O](
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody],
      decode: (Int, Seq[(String, String)], Array[Byte]) => Either[E, O]
  )

  def resolve(root: String, url: String): String =
    if url.startsWith("/") && !url.startsWith("//") then root + url else url

  def isApiUrl(root: String, url: String): Boolean =
    if root.isEmpty then url.startsWith("/") && !url.startsWith("//") else url == root || url.startsWith(root + "/")

  def bearer(token: SessionToken): (String, String) =
    "Authorization" -> s"Bearer ${token.value}"

  def errorOf[E](resp: HttpModels.Response)(using JsonValueCodec[E]): Option[E] =
    JsonSupport.fromJson[ApiError[E]](resp.body).toOption.map(_.error)

  def prepare[I, E, O](
      interpreter: SttpClientInterpreter,
      baseUri: Option[Uri],
      endpoint: PublicEndpoint[I, ApiFailure[E], O, Any],
      input: I
  ): PreparedRequest[E, O] =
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
      case ByteArrayBody(bytes, _) => Some(RequestBody.Bytes(bytes))
      case other                   => throw new UnsupportedOperationException(s"Unsupported sttp request body: $other")

    val decode: (Int, Seq[(String, String)], Array[Byte]) => Either[E, O] = (status, respHeaders, bytes) =>
      val meta = ResponseMetadata(StatusCode(status), "", respHeaders.map((k, v) => Header(k, v)))
      evalResponseAs(req.response.delegate, bytes, meta) match
        case DecodeResult.Value(Right(o))          => Right(o)
        case DecodeResult.Value(Left((_, apiErr))) => Left(apiErr.error)
        case failure: DecodeResult.Failure         =>
          val preview = new String(bytes, StandardCharsets.UTF_8).take(500)
          throw new RuntimeException(s"${req.method.method} $url failed with HTTP $status ($failure): $preview")

    PreparedRequest(req.method.method, url, reqHeaders, reqBody, decode)

  def evalResponseAs[T](ra: GenericResponseAs[T, ?], bytes: Array[Byte], meta: ResponseMetadata): T =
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
