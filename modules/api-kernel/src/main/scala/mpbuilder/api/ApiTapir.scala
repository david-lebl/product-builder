package mpbuilder.api

import com.github.plokhotnyuk.jsoniter_scala.core.{JsonReaderException, JsonValueCodec, readFromString, writeToString}
import mpbuilder.identity.SessionToken
import mpbuilder.shared.Validation
import sttp.model.StatusCode
import sttp.tapir.*

/** Shared Tapir endpoint building blocks (JVM + Scala.js): base path, jsoniter JSON bodies,
  * typed path segment codecs, bearer header, and the typed `ApiError` failure envelope.
  */
object ApiTapir:

  /** Error output carried by every BFF endpoint: HTTP status derived from the error case + `ApiError[E]` JSON. */
  type ApiFailure[E] = (StatusCode, ApiError[E])

  /** Base endpoint under `/api/v1`. */
  val api: PublicEndpoint[Unit, Unit, Unit, Any] =
    endpoint.in("api" / ApiConventions.apiVersion)

  /** Optional `Authorization` header (bearer token). Kept as `Option[String]` so absent or malformed tokens
    * reach the handler and return the typed JSON `401 ApiError` envelope.
    */
  val authorizationHeader: EndpointInput[Option[String]] =
    header[Option[String]]("Authorization")

  /** Formats a `SessionToken` as an `Authorization: Bearer <token>` header value. */
  def bearerValue(token: SessionToken): Option[String] =
    Some(s"Bearer ${token.value}")

  /** Formats an optional `SessionToken` as an `Authorization: Bearer <token>` header value. */
  def bearerValue(token: Option[SessionToken]): Option[String] =
    token.map(t => s"Bearer ${t.value}")

  /** JSON codec backed by jsoniter-scala (`JsonValueCodec[A]`) and described in OpenAPI by Tapir's `Schema[A]`. */
  def jsoniterCodec[A](using codec: JsonValueCodec[A], schema: Schema[A]): Codec.JsonCodec[A] =
    Codec.json[A] { s =>
      try DecodeResult.Value(readFromString[A](s)(using codec))
      catch case e: JsonReaderException => DecodeResult.Error(s, e)
    }(a => writeToString[A](a)(using codec))

  /** JSON body (`application/json`) encoded/decoded with jsoniter-scala. */
  def jsonBody[A](using JsonValueCodec[A], Schema[A]): EndpointIO.Body[String, A] =
    stringBodyUtf8AnyFormat(jsoniterCodec[A])

  /** Typed error output: dynamic HTTP status + `ApiError[E]` JSON envelope. */
  def apiErrorOut[E](using JsonValueCodec[ApiError[E]], Schema[ApiError[E]]): EndpointOutput[ApiFailure[E]] =
    statusCode.and(jsonBody[ApiError[E]])

  /** Builds an [[ApiFailure]] from a facade error, assigning the HTTP status via [[ApiConventions.statusOf]]. */
  def apiFailure[E <: Product](e: E, message: String): ApiFailure[E] =
    (StatusCode(ApiConventions.statusOf(e)), ApiError(message, e))

  /** Plain-text Tapir `Codec` for validated opaque path/query/header types. */
  def opaqueCodec[A](decode: String => Validation[String, A], encode: A => String)(using
      Schema[A]
  ): Codec.PlainCodec[A] =
    Codec.string.mapDecode(raw =>
      decode(raw).toEither match
        case Right(a)   => DecodeResult.Value(a)
        case Left(errs) => DecodeResult.Error(raw, new IllegalArgumentException(errs.mkString("; ")))
    )(encode)

  /** Plain-text Tapir `Codec` for singleton-case Scala 3 enums (by case name). */
  def enumCodec[E <: scala.reflect.Enum](values: Array[E])(using Schema[E]): Codec.PlainCodec[E] =
    Codec.string.mapDecode(raw =>
      values.find(_.toString == raw) match
        case Some(v) => DecodeResult.Value(v)
        case None    => DecodeResult.Error(raw, new IllegalArgumentException(s"unknown value '$raw'"))
    )(_.toString)

  /** Shared system probe endpoints (`/healthz`, `/readyz`). */
  object SystemEndpoints:
    import ApiKernelCodecs.given
    import ApiKernelSchemas.given

    val healthz: PublicEndpoint[Unit, Unit, HealthStatus, Any] =
      endpoint.get
        .in("healthz")
        .out(jsonBody[HealthStatus])
        .tag("System")
        .summary("Liveness probe")

    val readyz: PublicEndpoint[Unit, HealthStatus, HealthStatus, Any] =
      endpoint.get
        .in("readyz")
        .out(jsonBody[HealthStatus])
        .errorOut(statusCode(StatusCode.ServiceUnavailable).and(jsonBody[HealthStatus]))
        .tag("System")
        .summary("Readiness probe (database reachable)")

    val all: List[AnyEndpoint] = List(healthz, readyz)
