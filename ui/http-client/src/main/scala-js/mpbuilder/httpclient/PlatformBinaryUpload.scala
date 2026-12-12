package mpbuilder.httpclient

import zio.*

import scala.scalajs.js
import scala.scalajs.js.typedarray.byteArray2Int8Array

/** Browser binary uploads on `XMLHttpRequest` — unlike `fetch`, it reports upload progress
  * (`xhr.upload.onprogress`).
  *
  * The request resumes the calling fiber from its `load` / `error` / `timeout` / `abort` callbacks. Interrupting the
  * fiber (cancel, another pick, leaving the page) runs the interrupt hook, which calls `xhr.abort()`, so the browser
  * stops sending at once.
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Chunk[Byte],
      onProgress: Long => UIO[Unit]
  ): IO[BinaryUpload.NetworkFailure, HttpTransport.Response] =
    ZIO.runtime[Any].flatMap { runtime =>
      ZIO.asyncInterrupt[Any, BinaryUpload.NetworkFailure, HttpTransport.Response] { resume =>
        val xhr = js.Dynamic.newInstance(js.Dynamic.global.XMLHttpRequest)()
        def failed(reason: String): js.Function1[js.Dynamic, Unit] =
          _ => resume(ZIO.fail(BinaryUpload.NetworkFailure(s"$method $url: $reason")))

        val _ = xhr.open(method, url)
        headers.foreach((name, value) => xhr.setRequestHeader(name, value))
        xhr.upload.onprogress = { (e: js.Dynamic) =>
          if e.lengthComputable.asInstanceOf[Boolean] then
            Unsafe.unsafe { implicit u =>
              val _ = runtime.unsafe.fork(onProgress(e.loaded.asInstanceOf[Double].toLong))
            }
        }: js.Function1[js.Dynamic, Unit]
        xhr.onload = { (_: js.Dynamic) =>
          resume(
            ZIO.succeed(HttpTransport.Response(xhr.status.asInstanceOf[Int], xhr.responseText.asInstanceOf[String]))
          )
        }: js.Function1[js.Dynamic, Unit]
        xhr.onerror = failed("network error")
        xhr.ontimeout = failed("timed out")
        xhr.onabort = failed("aborted")
        val _ = xhr.send(byteArray2Int8Array(body.toArray))
        Left(ZIO.succeed { val _ = xhr.abort() })
      }
    }
