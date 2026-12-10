package mpbuilder.httpclient

import kyo.*
import mpbuilder.ui.shared.KyoOps.*

/** JVM binary uploads on zio-http's client: the body goes out in one buffered request (no partial progress, so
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
    val exchange = PlatformHttpTransport
      .exchange(method, url, headers, zio.http.Body.fromArray(body.toArray))
      .flatMap(r => r.body.asString.map(HttpTransport.Response(r.status.code, _)))
      .mapError(e => BinaryUpload.NetworkFailure(String.valueOf(e.getMessage)))
    ZIOs.get(exchange).map(resp => onProgress(body.size.toLong).andThen(resp))
