package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO

/** Sends one request with a binary body and reports how many of its bytes went out — the byte-level progress of a
  * file upload. Platform-specific (DOM-free signature): `XMLHttpRequest` in the browser (`xhr.upload.onprogress`;
  * cancelling the calling fiber aborts the request), Ember on the JVM (progress reported once, when the body is out).
  *
  * Not counted in `HttpClients.activity`: uploads show their own progress.
  */
trait BinaryUpload:
  /** `method url` with `headers` and `body`; `onProgress(sent)` is called as the body goes out. Any HTTP status is
    * returned; only a failed exchange (network error, timeout, aborted) is a [[BinaryUpload.NetworkFailure]].
    */
  def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Array[Byte],
      onProgress: Long => IO[Unit]
  ): EitherT[IO, BinaryUpload.NetworkFailure, BinaryUpload.Response]

object BinaryUpload:
  /** A response of any status (non-2xx responses are returned, not raised), its body read as UTF-8 text. */
  final case class Response(status: Int, body: String) derives CanEqual:
    def isSuccess: Boolean = status >= 200 && status < 300

  /** The exchange did not complete: no response was received (worth retrying). */
  final case class NetworkFailure(detail: String) derives CanEqual

  /** The platform's implementation (see `scala-jvm` / `scala-js`). */
  def default: BinaryUpload = PlatformBinaryUpload
