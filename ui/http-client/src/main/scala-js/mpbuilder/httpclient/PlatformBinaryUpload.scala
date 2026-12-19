package mpbuilder.httpclient

import scala.concurrent.{Future, Promise}
import scala.scalajs.js
import scala.scalajs.js.typedarray.byteArray2Int8Array

/** Browser binary uploads on `XMLHttpRequest` — unlike `fetch`, it reports upload progress
  * (`xhr.upload.onprogress`).
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Array[Byte],
      onProgress: Long => Unit
  ): Future[Either[BinaryUpload.NetworkFailure, HttpTransport.Response]] =
    val promise = Promise[Either[BinaryUpload.NetworkFailure, HttpTransport.Response]]()
    val xhr     = js.Dynamic.newInstance(js.Dynamic.global.XMLHttpRequest)()
    def failed(reason: String): js.Function1[js.Dynamic, Unit] =
      _ => { val _ = promise.trySuccess(Left(BinaryUpload.NetworkFailure(s"$method $url: $reason"))) }

    val _ = xhr.open(method, url)
    headers.foreach((name, value) => { val _ = xhr.setRequestHeader(name, value) })
    xhr.upload.onprogress = { (e: js.Dynamic) =>
      if e.lengthComputable.asInstanceOf[Boolean] then onProgress(e.loaded.asInstanceOf[Double].toLong)
    }: js.Function1[js.Dynamic, Unit]
    xhr.onload = { (_: js.Dynamic) =>
      val _ = promise.trySuccess(
        Right(HttpTransport.Response(xhr.status.asInstanceOf[Int], xhr.responseText.asInstanceOf[String]))
      )
    }: js.Function1[js.Dynamic, Unit]
    xhr.onerror = failed("network error")
    xhr.ontimeout = failed("timed out")
    xhr.onabort = failed("aborted")
    val _ = xhr.send(byteArray2Int8Array(body))
    promise.future
