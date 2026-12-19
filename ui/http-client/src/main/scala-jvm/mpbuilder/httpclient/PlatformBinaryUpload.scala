package mpbuilder.httpclient

import scala.util.control.NonFatal

/** JVM binary uploads on sttp client4's synchronous backend: the body goes out in one buffered request (no partial
  * progress, so `onProgress` is called once with the whole size after the response arrived).
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Array[Byte],
      onProgress: Long => Unit
  ): Either[BinaryUpload.NetworkFailure, HttpTransport.Response] =
    try
      val resp = PlatformHttpTransport.send(method, url, headers, Some(RequestBody.Bytes(body)))
      onProgress(body.length.toLong)
      Right(resp)
    catch
      case NonFatal(e) =>
        Left(BinaryUpload.NetworkFailure(Option(e.getMessage).filter(_.nonEmpty).getOrElse(e.toString)))
