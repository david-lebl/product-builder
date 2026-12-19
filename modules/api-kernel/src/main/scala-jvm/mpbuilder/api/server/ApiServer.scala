package mpbuilder.api
package server

import mpbuilder.identity.SessionToken
import mpbuilder.shared.{BlobContent, BlobError, ByteStream}
import sttp.model.{Header, HeaderNames}
import sttp.shared.Identity
import sttp.tapir.DecodeResult
import sttp.tapir.model.ServerRequest
import sttp.tapir.server.interceptor.{
  CustomiseInterceptors,
  EndpointInterceptor,
  RequestHandler,
  RequestInterceptor,
  Responder
}
import sttp.tapir.server.interceptor.decodefailure.DefaultDecodeFailureHandler
import sttp.tapir.server.interceptor.decodefailure.DefaultDecodeFailureHandler.FailureMessages

import java.io.{IOException, InputStream}

/** Direct-style Tapir (`Identity` monad) server building blocks shared by the BFF route modules (`02-i-http`),
  * `SystemRoutes` and `ApiHttpServer`.
  */
object ApiServer:

  /** Streaming download payload returned by [[download]], ready for Tapir's `inputStreamBody` and `headers` outputs. */
  final case class Download(body: InputStream, headers: List[Header]):
    def addHeader(name: String, value: String): Download =
      copy(headers = headers :+ Header(name, value))

  /** Decode-failure handler that appends the underlying exception message (e.g. jsoniter validation detail) to
    * Tapir's standard 400 failure text.
    */
  val decodeFailureHandler: DefaultDecodeFailureHandler[Identity] =
    DefaultDecodeFailureHandler[Identity](
      respond = DefaultDecodeFailureHandler.respond,
      failureMessage = ctx =>
        val base = FailureMessages.failureMessage(ctx)
        ctx.failure match
          case DecodeResult.Error(_, ex) if ex.getMessage != null && ex.getMessage.nonEmpty =>
            s"$base: ${ex.getMessage}"
          case _ => base,
      response = DefaultDecodeFailureHandler.failureResponse
    )

  /** Installs [[decodeFailureHandler]] onto any Tapir sync server's `customiseInterceptors` builder (e.g.
    * `NettySyncServerOptions.customiseInterceptors`).
    */
  def customiseInterceptors[O](base: CustomiseInterceptors[Identity, O]): CustomiseInterceptors[Identity, O] =
    base.decodeFailureHandler(decodeFailureHandler)

  /** Applies `interceptor` only to requests matching `predicate`, leaving other requests untouched. */
  def throttleWhen(interceptor: RequestInterceptor[Identity])(
      predicate: ServerRequest => Boolean
  ): RequestInterceptor[Identity] =
    new RequestInterceptor[Identity]:
      override def apply[R, B](
          responder: Responder[Identity, B],
          endpointHandler: EndpointInterceptor[Identity] => RequestHandler[Identity, R, B]
      ): RequestHandler[Identity, R, B] =
        val wrapped = interceptor(responder, endpointHandler)
        val bypass  = endpointHandler(EndpointInterceptor.noop[Identity])
        RequestHandler.from[Identity, R, B] { (request, endpoints, monad) =>
          if predicate(request) then wrapped(request, endpoints)(using monad)
          else bypass(request, endpoints)(using monad)
        }

  /** `Authorization: Bearer <token>` → session token (absent or malformed → `None`). */
  def bearerToken(header: Option[String]): Option[SessionToken] =
    header
      .map(_.trim)
      .filter(_.regionMatches(true, 0, "Bearer ", 0, 7))
      .flatMap(h => SessionToken(h.substring(7).trim).toOption)

  /** Lazily adapts a [[BlobContent]]'s [[ByteStream]] into a `java.io.InputStream`. A store failure after reading
    * begins raises `IOException`; closing the stream (or reaching EOF) closes the underlying reader.
    */
  def toInputStream(content: BlobContent): InputStream =
    new InputStream:
      private var reader: ByteStream.Reader = null
      private var current: Array[Byte]      = Array.emptyByteArray
      private var pos: Int                  = 0
      private var closed: Boolean           = false
      private var eof: Boolean              = false

      private def ioError(e: BlobError): IOException =
        new IOException(s"Reading '${content.info.key.value}' failed: ${e.message}")

      private def ensureReader(): ByteStream.Reader =
        if reader != null then reader
        else
          content.body.open() match
            case Right(opened) =>
              reader = opened
              opened
            case Left(err) =>
              eof = true
              throw ioError(err)

      private def fill(): Boolean =
        while pos >= current.length do
          if eof || closed then return false
          ensureReader().next() match
            case Right(Some(chunk)) =>
              current = chunk
              pos = 0
            case Right(None) =>
              eof = true
              current = Array.emptyByteArray
              pos = 0
              close()
              return false
            case Left(err) =>
              eof = true
              current = Array.emptyByteArray
              pos = 0
              close()
              throw ioError(err)
        true

      override def read(): Int =
        if !fill() then -1
        else
          val b = current(pos) & 0xff
          pos += 1
          b

      override def read(buf: Array[Byte], off: Int, len: Int): Int =
        val _ = java.util.Objects.checkFromIndexSize(off, len, buf.length)
        if len == 0 then 0
        else if !fill() then -1
        else
          val n = math.min(len, current.length - pos)
          System.arraycopy(current, pos, buf, off, n)
          pos += n
          n

      override def close(): Unit =
        if !closed then
          closed = true
          val r = reader
          reader = null
          if r != null then r.close()

  /** A stored object as a streaming [[Download]], with its stored `Content-Type`, `Content-Length` and `headers`. */
  def download(content: BlobContent, headers: (String, String)*): Download =
    Download(
      body = toInputStream(content),
      headers = Header(HeaderNames.ContentType, content.info.contentType.value) ::
        Header.contentLength(content.info.size.toBytes) ::
        headers.map { case (k, v) => Header(k, v) }.toList
    )
