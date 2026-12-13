package mpbuilder.api
package server

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.api.ApiTapir.ApiFailure
import mpbuilder.identity.SessionToken
import mpbuilder.shared.BlobContent
import sttp.tapir.DecodeResult
import sttp.tapir.server.interceptor.decodefailure.DefaultDecodeFailureHandler
import sttp.tapir.server.interceptor.decodefailure.DefaultDecodeFailureHandler.FailureMessages
import sttp.tapir.server.ziohttp.{ZioHttpInterpreter, ZioHttpServerOptions}
import sttp.tapir.ztapir.ZServerEndpoint
import zio.*
import zio.http.*

/** Tapir + zio-http server building blocks shared by the BFF route modules (`02-i-http`) and `SystemRoutes`. */
object ApiServer:

  private val decodeFailureHandler: DefaultDecodeFailureHandler[Task] =
    DefaultDecodeFailureHandler[Task](
      respond = DefaultDecodeFailureHandler.respond,
      failureMessage = ctx =>
        val base = FailureMessages.failureMessage(ctx)
        ctx.failure match
          case DecodeResult.Error(_, ex) if ex.getMessage != null && ex.getMessage.nonEmpty =>
            s"$base: ${ex.getMessage}"
          case _ => base,
      response = DefaultDecodeFailureHandler.failureResponse
    )

  private val serverOptions: ZioHttpServerOptions[Any] =
    ZioHttpServerOptions
      .customiseInterceptors[Any]
      .decodeFailureHandler(decodeFailureHandler)
      .options

  private val interpreter: ZioHttpInterpreter[Any] =
    ZioHttpInterpreter(serverOptions)

  /** Interprets Tapir `ZServerEndpoint`s into zio-http `Routes`. Pass all endpoints sharing a path prefix
    * together in one call so zio-http doesn't shadow routes with different HTTP methods on the same path.
    */
  def toRoutes(endpoints: List[ZServerEndpoint[Any, Any]]): Routes[Any, Response] =
    interpreter.toHttp(endpoints)

  /** Applies a rate-limit `aspect` only to requests matching `predicate`, leaving other routes untouched. */
  def throttleWhen(aspect: HandlerAspect[Any, Unit])(predicate: Request => Boolean): Middleware[Any] =
    val check = Handler.ok @@ aspect
    HandlerAspect.interceptIncomingHandler(Handler.fromFunctionZIO[Request] { req =>
      if predicate(req) then ZIO.scoped(check.runZIO(req)).as((req, ())) else ZIO.succeed((req, ()))
    })

  /** `Authorization: Bearer <token>` → session token (absent or malformed → `None`). */
  def bearerToken(header: Option[String]): Option[SessionToken] =
    header
      .map(_.trim)
      .filter(_.regionMatches(true, 0, "Bearer ", 0, 7))
      .flatMap(h => SessionToken(h.substring(7).trim).toOption)

  /** An [[ApiFailure]] as a zio-http `Response`, for raw streaming routes. */
  def errorResponse[E](f: ApiFailure[E])(using c: JsonValueCodec[ApiError[E]]): Response =
    val (code, body) = f
    Response(
      status = Status.fromInt(code.code),
      headers = Headers(Header.ContentType(MediaType.application.json)),
      body = Body.fromArray(writeToArray(body)(using c))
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
