package mpbuilder.api
package server

import mpbuilder.identity.SessionToken
import mpbuilder.shared.{BlobContent, ByteSize, ByteStream}
import zio.*
import zio.http.*
import zio.http.codec.*
import zio.http.endpoint.{AuthType, Endpoint}
import zio.prelude.Validation
import com.github.plokhotnyuk.jsoniter_scala.core.*
import zio.schema.Schema
import zio.schema.codec.{BinaryCodec, DecodeError}
import zio.stream.ZStream

import scala.collection.mutable.ListBuffer

/** zio-http building blocks shared by the BFF route modules (`02-i-http`).
  *
  * Facade errors travel as the [[ApiError]] envelope (`{"message": …, "error": <typed error>}`) with a status
  * derived from the error case ([[ApiConventions.statusOf]]). A zio-http endpoint maps one error *type* to one
  * status, so the envelope has one case class per status ([[Failure]]), all with the same wire shape.
  */
object ApiServer:

  /** Base path of every versioned API: `/api/v1`. */
  val api: PathCodec[Unit] = PathCodec.literal("api") / ApiConventions.apiVersion

  /** Path segment for validated opaque types. */
  def opaque[A](name: String)(decode: String => Validation[String, A], encode: A => String): PathCodec[A] =
    PathCodec.string(name).transformOrFailLeft(raw => decode(raw).toEither.left.map(_.mkString("; ")))(encode)

  /** Path segment for singleton-case enums (by case name). */
  def enumSegment[E <: scala.reflect.Enum](name: String, values: Array[E]): PathCodec[E] =
    PathCodec
      .string(name)
      .transformOrFailLeft(raw => values.find(_.toString == raw).toRight(s"unknown value '$raw'"))(_.toString)

  /** Decodes a path segment of a plain (non-endpoint) route inside its handler. On a plain route zio-http turns a
    * failing path codec into a defect (500 + an ERROR log), so plain routes capture the raw text
    * (`PathCodec.string`) and decode it here: a bad value is answered `400` with the body the endpoint routes send.
    */
  def pathSegment[A](codec: PathCodec[A], raw: String): IO[Response, A] =
    ZIO.fromEither(codec.decode(Path.root / raw)).mapError { detail =>
      val body = zio.json.ast.Json.Obj(
        "name"    -> zio.json.ast.Json.Str("MalformedPath"),
        "message" -> zio.json.ast.Json.Str(s"Malformed path segment '$raw': $detail")
      )
      Response(
        status = Status.BadRequest,
        headers = Headers(Header.ContentType(MediaType.application.json)),
        body = Body.fromString(body.toString)
      )
    }

  /** The optional `Authorization` header (bearer session token). */
  val authorizationHeader: HeaderCodec[Option[String]] = HeaderCodec.headerAs[String]("Authorization").optional

  /** `Authorization: Bearer <token>` → session token (absent or malformed → `None`). */
  def bearerToken(header: Option[String]): Option[SessionToken] =
    header
      .map(_.trim)
      .filter(_.regionMatches(true, 0, "Bearer ", 0, 7))
      .flatMap(h => SessionToken(h.substring(7).trim).toOption)

  /** Runs `f` over a streamed request `body` and, when it fails, reads and drops what is left of the body (up to
    * `maxDiscarded` bytes — the most a well-behaved client sends, e.g. one upload part) before the failure is
    * answered, so a client still sending the rest reads the answer instead of stalling on a full socket.
    *
    * Binary bodies are declared as `inStream[Chunk[Byte]](using octets)`, never `inStream[Byte]`: zio-http validates
    * a body stream element by element, which for `Byte` means one effect per byte and one-byte chunks downstream.
    */
  def consumingBody[E, A](body: ZStream[Any, Nothing, Chunk[Byte]], maxDiscarded: ByteSize)(
      f: ByteStream => IO[E, A]
  ): IO[E, A] =
    val bytes: ByteStream = body.flattenChunks
    f(bytes).tapError(_ => bytes.take(maxDiscarded.toBytes).runDrain.ignore)

  /** Raw `application/octet-stream` request bodies, streamed as the chunks they arrive in (documented as binary). */
  val octets: HttpContentCodec[Chunk[Byte]] =
    val raw = new zio.schema.codec.BinaryCodec[Chunk[Byte]]:
      def encode(value: Chunk[Byte]): Chunk[Byte]                                                   = value
      def decode(whole: Chunk[Byte]): Either[zio.schema.codec.DecodeError, Chunk[Byte]]             = Right(whole)
      def streamDecoder: zio.stream.ZPipeline[Any, zio.schema.codec.DecodeError, Byte, Chunk[Byte]] =
        zio.stream.ZPipeline.identity[Byte].chunks
      def streamEncoder: zio.stream.ZPipeline[Any, Nothing, Chunk[Byte], Byte] =
        zio.stream.ZPipeline.identity[Chunk[Byte]].flattenChunks
    HttpContentCodec.Choices(
      scala.collection.immutable.ListMap(
        MediaType.application.`octet-stream` ->
          BinaryCodecWithSchema(raw, Schema.primitive(using zio.schema.StandardType.BinaryType))
      )
    )

  // ── JSON bodies ────────────────────────────────────────────────────────────

  /** JSON request/response bodies: encoded and decoded by the jsoniter codec, described in the OpenAPI document by the
    * zio-schema `Schema` (`JsonSchemaContractSpec` checks both agree). Routes import `ApiServer.given` so this takes
    * precedence over zio-http's own Schema-based codec.
    */
  given jsonContent[A](using codec: JsonValueCodec[A], schema: Schema[A]): HttpContentCodec[A] =
    HttpContentCodec.Choices(
      scala.collection.immutable.ListMap(
        MediaType.application.json -> BinaryCodecWithSchema(jsonBinaryCodec(codec), schema)
      )
    )

  private def jsonBinaryCodec[A](codec: JsonValueCodec[A]): BinaryCodec[A] = JsoniterBinaryCodec(codec)

  /** zio-schema's `BinaryCodec` over a jsoniter codec (a named class, so tests can tell it from zio-http's own). */
  final class JsoniterBinaryCodec[A](codec: JsonValueCodec[A]) extends BinaryCodec[A]:
    def encode(value: A): Chunk[Byte]                      = Chunk.fromArray(writeToArray(value)(using codec))
    def decode(whole: Chunk[Byte]): Either[DecodeError, A] =
      try Right(readFromArray(whole.toArray)(using codec))
      catch case e: JsonReaderException => Left(DecodeError.ReadError(Cause.fail(e), e.getMessage))
    def streamEncoder: zio.stream.ZPipeline[Any, Nothing, A, Byte] =
      zio.stream.ZPipeline.mapChunks(_.flatMap(encode))
    def streamDecoder: zio.stream.ZPipeline[Any, DecodeError, Byte, A] =
      zio.stream.ZPipeline.fromSink(zio.stream.ZSink.collectAll[Byte].mapZIO(bytes => ZIO.fromEither(decode(bytes))))

  // ── Error envelopes ────────────────────────────────────────────────────────

  /** The error envelope, one case class per HTTP status. */
  sealed trait Failure[+E]:
    def message: String
    def error: E

  object Failure:
    final case class BadRequest[+E](message: String, error: E)           extends Failure[E]
    final case class Unauthorized[+E](message: String, error: E)         extends Failure[E]
    final case class Forbidden[+E](message: String, error: E)            extends Failure[E]
    final case class NotFound[+E](message: String, error: E)             extends Failure[E]
    final case class Conflict[+E](message: String, error: E)             extends Failure[E]
    final case class Gone[+E](message: String, error: E)                 extends Failure[E]
    final case class PayloadTooLarge[+E](message: String, error: E)      extends Failure[E]
    final case class UnsupportedMediaType[+E](message: String, error: E) extends Failure[E]
    final case class UnprocessableEntity[+E](message: String, error: E)  extends Failure[E]
    final case class TooManyRequests[+E](message: String, error: E)      extends Failure[E]
    final case class ServiceUnavailable[+E](message: String, error: E)   extends Failure[E]

    /** The envelope for `e`, with the status [[ApiConventions.statusOf]] assigns to its case. */
    def of[E <: Product](e: E, message: String): Failure[E] =
      ApiConventions.statusOf(e) match
        case 401 => Unauthorized(message, e)
        case 403 => Forbidden(message, e)
        case 404 => NotFound(message, e)
        case 409 => Conflict(message, e)
        case 410 => Gone(message, e)
        case 413 => PayloadTooLarge(message, e)
        case 415 => UnsupportedMediaType(message, e)
        case 422 => UnprocessableEntity(message, e)
        case 429 => TooManyRequests(message, e)
        case 503 => ServiceUnavailable(message, e)
        case _   => BadRequest(message, e)

    /** The envelope case `F` on the wire: an [[ApiError]]. */
    private def envelope[F <: Failure[E], E](make: (String, E) => F)(using
        c: JsonValueCodec[ApiError[E]],
        s: Schema[ApiError[E]]
    ): HttpContentCodec[F] =
      val codec = new JsonValueCodec[F]:
        def nullValue: F                               = null.asInstanceOf[F]
        def encodeValue(x: F, out: JsonWriter): Unit   = c.encodeValue(ApiError(x.message, x.error), out)
        def decodeValue(in: JsonReader, default: F): F =
          val a = c.decodeValue(in, c.nullValue)
          make(a.message, a.error)
      jsonContent(using codec, s.transform(a => make(a.message, a.error), f => ApiError(f.message, f.error)))

    private def error[F](status: Status)(codec: HttpContentCodec[F]) =
      HttpCodec.content[F]("error-response")(using codec) ++ HttpCodec.status(status)

    /** Response codec: every envelope with its status. */
    def codec[E](using
        JsonValueCodec[ApiError[E]],
        Schema[ApiError[E]]
    ): HttpCodec[HttpCodecType.Status & HttpCodecType.Content, Failure[E]] =
      HttpCodec
        .enumeration[Failure[E]]
        .f11(
          error[BadRequest[E]](Status.BadRequest)(envelope(BadRequest.apply)),
          error[Unauthorized[E]](Status.Unauthorized)(envelope(Unauthorized.apply)),
          error[Forbidden[E]](Status.Forbidden)(envelope(Forbidden.apply)),
          error[NotFound[E]](Status.NotFound)(envelope(NotFound.apply)),
          error[Conflict[E]](Status.Conflict)(envelope(Conflict.apply)),
          error[Gone[E]](Status.Gone)(envelope(Gone.apply)),
          error[PayloadTooLarge[E]](Status.RequestEntityTooLarge)(envelope(PayloadTooLarge.apply)),
          error[UnsupportedMediaType[E]](Status.UnsupportedMediaType)(envelope(UnsupportedMediaType.apply)),
          error[UnprocessableEntity[E]](Status.UnprocessableEntity)(envelope(UnprocessableEntity.apply)),
          error[TooManyRequests[E]](Status.TooManyRequests)(envelope(TooManyRequests.apply)),
          error[ServiceUnavailable[E]](Status.ServiceUnavailable)(envelope(ServiceUnavailable.apply))
        )

  /** The status an envelope is answered with. */
  def statusOf(f: Failure[?]): Status = f match
    case _: Failure.BadRequest[?]           => Status.BadRequest
    case _: Failure.Unauthorized[?]         => Status.Unauthorized
    case _: Failure.Forbidden[?]            => Status.Forbidden
    case _: Failure.NotFound[?]             => Status.NotFound
    case _: Failure.Conflict[?]             => Status.Conflict
    case _: Failure.Gone[?]                 => Status.Gone
    case _: Failure.PayloadTooLarge[?]      => Status.RequestEntityTooLarge
    case _: Failure.UnsupportedMediaType[?] => Status.UnsupportedMediaType
    case _: Failure.UnprocessableEntity[?]  => Status.UnprocessableEntity
    case _: Failure.TooManyRequests[?]      => Status.TooManyRequests
    case _: Failure.ServiceUnavailable[?]   => Status.ServiceUnavailable

  /** An envelope as a response, for the plain (non-endpoint) routes. */
  def errorResponse[E](f: Failure[E])(using c: JsonValueCodec[ApiError[E]]): Response =
    Response(
      status = statusOf(f),
      headers = Headers(Header.ContentType(MediaType.application.json)),
      body = Body.fromArray(writeToArray(ApiError(f.message, f.error))(using c))
    )

  /** A stored object streamed as the response body, with the content type it was stored with and `headers`. A store
    * failure after the response started aborts the transfer (the client sees a truncated body).
    */
  def download(content: BlobContent, headers: (String, String)*): Response =
    val body =
      content.body.mapError(e => new java.io.IOException(s"Reading '${content.info.key.value}' failed: ${e.message}"))
    Response(
      status = Status.Ok,
      headers = Headers("Content-Type" -> content.info.contentType.value, headers*),
      body = Body.fromStream(body, content.info.size.toBytes)
    )

  /** Collects a BFF's endpoints (for OpenAPI) while implementing them. */
  final class RouteRegistry[E](using JsonValueCodec[ApiError[E]], Schema[ApiError[E]]):
    private val documented = ListBuffer.empty[Endpoint[?, ?, ?, ?, ?]]
    private val errorCodec = Failure.codec[E]

    def endpoints: List[Endpoint[?, ?, ?, ?, ?]] = documented.toList

    /** Declares the typed error envelope on `ep`. */
    def withErrors[P, I, O, A <: AuthType](ep: Endpoint[P, I, ZNothing, O, A]): Endpoint[P, I, Failure[E], O, A] =
      ep.copy(error = errorCodec)

    /** Implements `ep` (recording it for the OpenAPI document). */
    def route[P, I, O, A <: AuthType](ep: Endpoint[P, I, Failure[E], O, A])(f: I => IO[Failure[E], O])(using
        Trace
    ): Routes[Any, Nothing] =
      documented += ep
      Routes(ep.implement(f))

  extension [P, I, Err, O, A <: AuthType](ep: Endpoint[P, I, Err, O, A])
    /** OpenAPI tag + summary. */
    def doc(tag: String, summary: String): Endpoint[P, I, Err, O, A] = ep.tag(tag) ?? Doc.p(summary)
