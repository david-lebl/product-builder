package mpbuilder.httpclient

import kyo.*
import mpbuilder.ui.shared.KyoOps.*

/** Sends one request with a binary body and reports how many of its bytes went out — the byte-level progress of a
  * file upload. Platform-specific (DOM-free signature): `XMLHttpRequest` in the browser (`xhr.upload.onprogress`;
  * interrupting the calling fiber aborts the request), kyo-http's client on the JVM (progress reported once, when
  * the body is out).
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
      body: Span[Byte],
      onProgress: Long => Unit < Sync
  )(using Frame): HttpTransport.Response < (Async & Abort[BinaryUpload.NetworkFailure])

object BinaryUpload:
  /** The exchange did not complete: no response was received (worth retrying). */
  final case class NetworkFailure(detail: String) derives CanEqual

  /** The platform's implementation (see `scala-jvm` / `scala-js`). */
  def default: BinaryUpload = PlatformBinaryUpload
