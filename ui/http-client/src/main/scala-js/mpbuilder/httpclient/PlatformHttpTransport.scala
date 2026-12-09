package mpbuilder.httpclient

import kyo.*

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.typedarray.byteArray2Int8Array

/** Browser transport on `window.fetch` (kyo-http's Scala.js client targets Node sockets). */
object PlatformHttpTransport extends HttpTransport:
  override def send(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody])(using
      Frame
  ): HttpTransport.Response < Async =
    val payload: js.Any = body match
      case Some(RequestBody.Text(text))   => text
      case Some(RequestBody.Bytes(bytes)) => byteArray2Int8Array(bytes.toArrayUnsafe)
      case None                           => js.undefined
    val init = js.Dynamic.literal(method = method, headers = js.Dictionary(headers*), body = payload)
    Async.fromFuture {
      js.Dynamic.global.fetch(url, init).asInstanceOf[js.Promise[js.Dynamic]].toFuture.flatMap { res =>
        res
          .text()
          .asInstanceOf[js.Promise[String]]
          .toFuture
          .map(text => HttpTransport.Response(res.status.asInstanceOf[Int], text))
      }
    }

  override def getBytes(url: String, headers: Seq[(String, String)])(using
      Frame
  ): HttpTransport.BinaryResponse < Async =
    val init = js.Dynamic.literal(method = "GET", headers = js.Dictionary(headers*))
    Async.fromFuture {
      js.Dynamic.global.fetch(url, init).asInstanceOf[js.Promise[js.Dynamic]].toFuture.flatMap { res =>
        val hdrs = res.headers
        val ct   = Option(hdrs.get("content-type").asInstanceOf[String])
        val cd   = Option(hdrs.get("content-disposition").asInstanceOf[String])
        res
          .arrayBuffer()
          .asInstanceOf[js.Promise[scala.scalajs.js.typedarray.ArrayBuffer]]
          .toFuture
          .map { buf =>
            val arr = new scala.scalajs.js.typedarray.Int8Array(buf)
            HttpTransport.BinaryResponse(res.status.asInstanceOf[Int], ct, cd, arr.toArray)
          }
      }
    }
