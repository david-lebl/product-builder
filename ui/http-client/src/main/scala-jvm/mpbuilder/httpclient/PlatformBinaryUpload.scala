package mpbuilder.httpclient

import kyo.*
import mpbuilder.ui.shared.Cats

/** JVM binary uploads on the Ember transport: the body goes out in one buffered request (no partial progress, so
  * `onProgress` is called once with the whole size after the response arrived). Interruption cancels the request.
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Span[Byte],
      onProgress: Long => Unit < Sync
  )(using Frame): HttpTransport.Response < (Async & Abort[BinaryUpload.NetworkFailure]) =
    Abort
      .run[Throwable](
        Cats.get(PlatformHttpTransport.send(method, url, headers, Some(RequestBody.Bytes(body.toArray))))
      )
      .map {
        case Result.Success(resp) => onProgress(body.size.toLong).andThen(resp)
        case Result.Failure(e)    => Abort.fail(BinaryUpload.NetworkFailure(e.getMessage))
        case Result.Panic(e)      => Abort.fail(BinaryUpload.NetworkFailure(e.getMessage))
      }
