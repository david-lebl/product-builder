package mpbuilder.httpclient

import kyo.*

import java.nio.charset.StandardCharsets

/** JVM binary uploads on kyo-http's client: the body goes out in one buffered request (no partial progress, so
  * `onProgress` is called once with the whole size after the response arrived). Interruption cancels the request.
  */
object PlatformBinaryUpload extends BinaryUpload:

  /** How long one binary request may take (kyo-http's default of 5 s is sized for JSON calls). */
  private val Timeout: Duration = 10.minutes

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Span[Byte],
      onProgress: Long => Unit < Sync,
  )(using Frame): HttpTransport.Response < (Async & Abort[BinaryUpload.NetworkFailure]) =
    exchange(method, url, headers, body)
      .mapAbort(e => BinaryUpload.NetworkFailure(e.getMessage))
      .map(resp => onProgress(body.size.toLong).andThen(resp))

  /** `method url` with a binary body; any status is returned, failed exchanges raise kyo-http's exception. */
  private[httpclient] def exchange(method: String, url: String, headers: Seq[(String, String)], body: Span[Byte])(using
      Frame
  ): HttpTransport.Response < (Async & Abort[HttpException]) =
    HttpClient.withConfig(_.timeout(Timeout)) {
      val sent = method match
        case "PUT"   => HttpClient.putBinaryResponse(url, body, headers, failOnError = false)
        case "POST"  => HttpClient.postBinaryResponse(url, body, headers, failOnError = false)
        case "PATCH" => HttpClient.patchBinaryResponse(url, body, headers, failOnError = false)
        case other   => Abort.panic(new IllegalArgumentException(s"Unsupported HTTP method for a binary body: $other"))
      sent.map(r => HttpTransport.Response(r.status.code, new String(r.fields.body.toArray, StandardCharsets.UTF_8)))
    }
