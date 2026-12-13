package mpbuilder.api
package server

import cats.effect.IO
import io.circe.{Decoder, Encoder}
import mpbuilder.identity.SessionToken
import mpbuilder.shared.Validation
import sttp.capabilities.fs2.Fs2Streams
import sttp.model.StatusCode
import mpbuilder.api.ApiKernelCodecs.given
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*

/** Tapir building blocks shared by the BFF route modules (`02-i-http`).
  *
  * Facade errors travel as the [[ApiError]] envelope (`{"message": …, "error": <typed error>}`) with the status
  * derived from the error case ([[ApiConventions.statusOf]]): one error output per BFF, whose status code is part of
  * the value.
  */
object ApiServer:

  /** Base path of every versioned API: `/api/v1`. */
  val api: EndpointInput[Unit] = "api" / ApiConventions.apiVersion

  /** A facade failure as it goes on the wire: status + envelope. */
  type Failure[E] = (StatusCode, ApiError[E])

  /** The error output of a BFF's endpoints. */
  def errorOutput[E: Encoder: Decoder: Schema]: EndpointOutput[Failure[E]] =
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

  /** The optional `Authorization` header (bearer session token). */
  val authorization: EndpointInput[Option[String]] =
    header[Option[String]]("Authorization").description("`Bearer <session token>`")

  /** `Authorization: Bearer <token>` → session token (absent or malformed → `None`). */
  def bearerToken(header: Option[String]): Option[SessionToken] =
    header
      .map(_.trim)
      .filter(_.regionMatches(true, 0, "Bearer ", 0, 7))
      .flatMap(h => SessionToken(h.substring(7).trim).toOption)

  /** Runs `f` over a streamed request `body` and, when it is refused, reads and drops what is left of the body (at
    * most `maxDiscarded` bytes — the most a well-behaved client sends, e.g. one upload part) before the refusal is
    * answered. Ember closes a connection whose request body was not read, so a client still sending the part would
    * otherwise never read the answer. Ember's body stream counts from zero again when it is run a second time, so
    * what is left is `Content-Length` minus what `f` consumed (without a length: up to `maxDiscarded`).
    */
  def consumingBody[E, A](
      body: mpbuilder.shared.ByteStream,
      contentLength: Option[Long],
      maxDiscarded: mpbuilder.shared.ByteSize
  )(f: mpbuilder.shared.ByteStream => IO[Either[E, A]]): IO[Either[E, A]] =
    IO.ref(0L).flatMap { consumed =>
      f(body.chunks.evalTap(c => consumed.update(_ + c.size)).unchunks).flatTap {
        case Right(_) => IO.unit
        case Left(_)  =>
          consumed.get.flatMap { n =>
            val left = contentLength.fold(maxDiscarded.toBytes)(_ - n).min(maxDiscarded.toBytes)
            if left > 0 then body.take(left).compile.drain.attempt.void else IO.unit
          }
      }
    }

  /** The request's `Content-Length`, when it has one (see [[consumingBody]]). */
  val contentLength: EndpointInput[Option[Long]] = header[Option[Long]]("Content-Length")

  /** A raw octet-stream body: upload parts in, stored files out. */
  def octets = streamBinaryBody(Fs2Streams[IO])(CodecFormat.OctetStream())
