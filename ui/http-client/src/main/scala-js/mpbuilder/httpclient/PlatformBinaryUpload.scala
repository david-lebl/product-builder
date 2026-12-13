package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO
import cats.effect.unsafe.IORuntime

import scala.scalajs.js
import scala.scalajs.js.typedarray.byteArray2Int8Array

/** Browser binary uploads on `XMLHttpRequest` — unlike `fetch`, it reports upload progress
  * (`xhr.upload.onprogress`).
  *
  * The request completes an `IO.async` callback from its `load` / `error` / `timeout` / `abort` handlers. Cancelling
  * the calling fiber (cancel, another pick, leaving the page) runs the async's finalizer, which calls `xhr.abort()`,
  * so the browser stops sending at once.
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Array[Byte],
      onProgress: Long => IO[Unit]
  ): EitherT[IO, BinaryUpload.NetworkFailure, HttpTransport.Response] =
    EitherT(IO.async[Either[BinaryUpload.NetworkFailure, HttpTransport.Response]] { cb =>
      IO {
        val xhr = js.Dynamic.newInstance(js.Dynamic.global.XMLHttpRequest)()
        def failed(reason: String): js.Function1[js.Dynamic, Unit] =
          _ => cb(Right(Left(BinaryUpload.NetworkFailure(s"$method $url: $reason"))))

        val _ = xhr.open(method, url)
        headers.foreach((name, value) => xhr.setRequestHeader(name, value))
        xhr.upload.onprogress = { (e: js.Dynamic) =>
          if e.lengthComputable.asInstanceOf[Boolean] then
            onProgress(e.loaded.asInstanceOf[Double].toLong).unsafeRunAndForget()(using IORuntime.global)
        }: js.Function1[js.Dynamic, Unit]
        xhr.onload = { (_: js.Dynamic) =>
          cb(Right(Right(HttpTransport.Response(xhr.status.asInstanceOf[Int], xhr.responseText.asInstanceOf[String]))))
        }: js.Function1[js.Dynamic, Unit]
        xhr.onerror = failed("network error")
        xhr.ontimeout = failed("timed out")
        xhr.onabort = failed("aborted")
        val _ = xhr.send(byteArray2Int8Array(body))
        Some(IO { val _ = xhr.abort() })
      }
    })
