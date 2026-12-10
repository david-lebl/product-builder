package mpbuilder.httpclient

import kyo.*
import mpbuilder.ui.shared.KyoOps.*

import scala.scalajs.js
import scala.scalajs.js.typedarray.byteArray2Int8Array

/** Browser binary uploads on `XMLHttpRequest` — unlike `fetch`, it reports upload progress
  * (`xhr.upload.onprogress`).
  *
  * The request completes a Kyo promise from its `load` / `error` / `timeout` / `abort` callbacks, and the calling
  * fiber awaits that promise. Interrupting the fiber (cancel, another pick, leaving the page) interrupts the
  * promise, whose interrupt hook calls `xhr.abort()`, so the browser stops sending at once.
  */
object PlatformBinaryUpload extends BinaryUpload:

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Span[Byte],
      onProgress: Long => Unit < Sync
  )(using Frame): HttpTransport.Response < (Async & Abort[BinaryUpload.NetworkFailure]) =
    Promise.init[Result[BinaryUpload.NetworkFailure, HttpTransport.Response], Any].map { promise =>
      Sync.Unsafe
        .defer {
          val xhr = js.Dynamic.newInstance(js.Dynamic.global.XMLHttpRequest)()
          def settle(result: Result[BinaryUpload.NetworkFailure, HttpTransport.Response]): Unit =
            promise.unsafe.completeDiscard(Result.succeed(result))
          def failed(reason: String): js.Function1[js.Dynamic, Unit] =
            _ => settle(Result.fail(BinaryUpload.NetworkFailure(s"$method $url: $reason")))

          val _ = xhr.open(method, url)
          headers.foreach((name, value) => xhr.setRequestHeader(name, value))
          xhr.upload.onprogress = { (e: js.Dynamic) =>
            if e.lengthComputable.asInstanceOf[Boolean] then
              Sync.Unsafe.evalOrThrow(onProgress(e.loaded.asInstanceOf[Double].toLong))
          }: js.Function1[js.Dynamic, Unit]
          xhr.onload = { (_: js.Dynamic) =>
            settle(
              Result
                .succeed(HttpTransport.Response(xhr.status.asInstanceOf[Int], xhr.responseText.asInstanceOf[String]))
            )
          }: js.Function1[js.Dynamic, Unit]
          xhr.onerror = failed("network error")
          xhr.ontimeout = failed("timed out")
          xhr.onabort = failed("aborted")
          promise.unsafe.onInterrupt { _ =>
            val _ = xhr.abort()
          }
          val _ = xhr.send(byteArray2Int8Array(body.toArrayUnsafe))
        }
        .andThen(promise.get)
        .map(Abort.get(_))
    }
