package mpbuilder.httpclient

import zio.*

/** JVM binary uploads on zio-http's client: the body goes out in one buffered request (no partial progress, so
  * `onProgress` is called once with the whole size after the response arrived). Interruption cancels the request.
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Chunk[Byte],
      onProgress: Long => UIO[Unit]
  ): IO[BinaryUpload.NetworkFailure, HttpTransport.Response] =
    PlatformHttpTransport
      .exchange(method, url, headers, zio.http.Body.fromChunk(body))
      .flatMap(r => r.body.asString.map(HttpTransport.Response(r.status.code, _)))
      .mapError(e => BinaryUpload.NetworkFailure(String.valueOf(e.getMessage)))
      .tap(_ => onProgress(body.size.toLong))
