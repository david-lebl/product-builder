package mpbuilder.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.ApiSchemas.given
import mpbuilder.identity.SessionToken
import mpbuilder.shared.Validation
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.jsoniter.*

/** Cross-compiled Tapir building blocks shared by the BFF endpoint contracts (`01-i-http-api`), the http4s server
  * routes (`02-i-http`), and the HTTP clients (`ui/http-client`).
  *
  * Facade errors travel as the [[ApiError]] envelope (`{"message": …, "error": <typed error>}`) with the status
  * derived from the error case ([[ApiConventions.statusOf]]): one error output per BFF, whose status code is part of
  * the value.
  */
object ApiEndpoints:

  /** Base path of every versioned API: `/api/v1`. */
  val api: EndpointInput[Unit] = "api" / ApiConventions.apiVersion

  /** A facade failure as it goes on the wire: status + envelope. */
  type Failure[E] = (StatusCode, ApiError[E])

  /** The error output of a BFF's endpoints. */
  def errorOutput[E: JsonValueCodec: Schema]: EndpointOutput[Failure[E]] =
    statusCode.and(jsonBody[ApiError[E]].description("The typed facade error and a human-readable message"))

  def failure[E <: Product](e: E, message: String): Failure[E] =
    (StatusCode(ApiConventions.statusOf(e)), ApiError(message, e))

  /** Path / query codec for validated opaque types. */
  def opaqueCodec[A](
      decode: String => Validation[String, A],
      encode: A => String
  ): Codec[String, A, CodecFormat.TextPlain] =
    Codec.string.mapDecode(raw =>
      decode(raw).fold(
        errs => DecodeResult.Error(raw, new IllegalArgumentException(errs.toList.mkString("; "))),
        DecodeResult.Value(_)
      )
    )(encode)

  /** Path codec for singleton-case enums (by case name). */
  def enumCodec[E <: scala.reflect.Enum](values: Array[E]): Codec[String, E, CodecFormat.TextPlain] =
    Codec.string.mapDecode(raw =>
      values
        .find(_.toString == raw)
        .fold[DecodeResult[E]](DecodeResult.Error(raw, new IllegalArgumentException(s"unknown value '$raw'")))(
          DecodeResult.Value(_)
        )
    )(_.toString)

  /** `Authorization: Bearer <token>` → session token (absent or malformed → `None`). */
  def bearerToken(header: Option[String]): Option[SessionToken] =
    header
      .map(_.trim)
      .filter(_.regionMatches(true, 0, "Bearer ", 0, 7))
      .flatMap(h => SessionToken(h.substring(7).trim).toOption)

  /** The `Authorization` bearer header mapped directly to `Option[SessionToken]`. Malformed or absent headers decode to
    * `None` rather than failing at Tapir's decode layer, so routes answer with the BFF's typed `401 ApiError`.
    */
  val authorization: EndpointInput[Option[SessionToken]] =
    header[Option[String]]("Authorization")
      .description("`Bearer <session token>`")
      .map(bearerToken)(_.map(t => s"Bearer ${t.value}"))

  /** The request's `Content-Length`, when it has one (used by the server to drain refused upload bodies). */
  val contentLength: EndpointInput[Option[Long]] = header[Option[Long]]("Content-Length")
