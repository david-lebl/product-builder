package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO
import org.http4s.{Header, Method, Request, Uri}
import org.typelevel.ci.CIString

/** JVM binary uploads on the shared Ember client: the body goes out as a sized entity (`Content-Length`, never
  * chunked); `onProgress` is called once with the whole size after the response arrived. Cancellation cancels the
  * request.
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Array[Byte],
      onProgress: Long => IO[Unit]
  ): EitherT[IO, BinaryUpload.NetworkFailure, BinaryUpload.Response] =
    val run = for
      m   <- IO.fromEither(Method.fromString(method))
      uri <- IO.fromEither(Uri.fromString(url))
      req = Request[IO](m, uri)
        .withEntity(body)
        .putHeaders(headers.map((k, v) => Header.Raw(CIString(k), v))*)
      resp <- PlatformHttpBackend.emberClient
        .run(req)
        .use(res => res.bodyText.compile.string.map(BinaryUpload.Response(res.status.code, _)))
    yield resp

    EitherT(run.attempt.flatMap {
      case Right(resp) => onProgress(body.length.toLong).as(Right(resp))
      case Left(e)     => IO.pure(Left(BinaryUpload.NetworkFailure(String.valueOf(e.getMessage))))
    })
