package mpbuilder.httpclient

import scala.concurrent.Future

/** Sends one request with a binary body and reports how many of its bytes went out — the byte-level progress of a
  * file upload.
  *
  * Not counted by the page's network activity: uploads show their own progress.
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
      onProgress: Long => Unit
  ): Future[Either[BinaryUpload.NetworkFailure, HttpTransport.Response]]

object BinaryUpload:
  type NetworkFailure = HttpModels.NetworkFailure
  val NetworkFailure: HttpModels.NetworkFailure.type = HttpModels.NetworkFailure

  /** The platform's default implementation (`XMLHttpRequest`). */
  def default: BinaryUpload = PlatformBinaryUpload
