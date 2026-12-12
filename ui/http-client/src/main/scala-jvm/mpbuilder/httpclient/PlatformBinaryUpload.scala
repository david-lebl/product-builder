package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO

/** JVM binary uploads on the Ember transport: the body goes out in one buffered request (no partial progress, so
  * `onProgress` is called once with the whole size after the response arrived). Cancellation cancels the request.
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Array[Byte],
      onProgress: Long => IO[Unit]
  ): EitherT[IO, BinaryUpload.NetworkFailure, HttpTransport.Response] =
    EitherT(
      PlatformHttpTransport.send(method, url, headers, Some(RequestBody.Bytes(body))).attempt.flatMap {
        case Right(resp) => onProgress(body.length.toLong).as(Right(resp))
        case Left(e)     => IO.pure(Left(BinaryUpload.NetworkFailure(String.valueOf(e.getMessage))))
      }
    )
