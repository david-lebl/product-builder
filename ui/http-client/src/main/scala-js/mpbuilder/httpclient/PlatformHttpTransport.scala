package mpbuilder.httpclient

import zio.*

import scala.scalajs.js
import scala.scalajs.js.typedarray.byteArray2Int8Array

/** Browser transport on `window.fetch`. */
object PlatformHttpTransport extends HttpTransport:

  private def extractHeaders(hdrs: js.Dynamic): Seq[(String, String)] =
    val buf = scala.collection.mutable.ArrayBuffer.empty[(String, String)]
    hdrs.forEach(
      ((value: String, key: String) => { val _ = buf += (key -> value) }): js.Function2[String, String, Unit]
    )
    buf.toSeq

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): UIO[HttpTransport.Response] =
    val payload: js.Any = body match
      case Some(RequestBody.Text(text))   => text
      case Some(RequestBody.Bytes(bytes)) => byteArray2Int8Array(bytes.toArray)
      case None                           => js.undefined
    val init = js.Dynamic.literal(method = method, headers = js.Dictionary(headers*), body = payload)
    ZIO.fromFuture { implicit ec =>
      js.Dynamic.global.fetch(url, init).asInstanceOf[js.Promise[js.Dynamic]].toFuture.flatMap { res =>
        val respHeaders = extractHeaders(res.headers)
        res
          .text()
          .asInstanceOf[js.Promise[String]]
          .toFuture
          .map(text => HttpTransport.Response(res.status.asInstanceOf[Int], text, respHeaders))
      }
    }.orDie

  override def getBytes(url: String, headers: Seq[(String, String)]): UIO[HttpTransport.BinaryResponse] =
    val init = js.Dynamic.literal(method = "GET", headers = js.Dictionary(headers*))
    ZIO.fromFuture { implicit ec =>
      js.Dynamic.global.fetch(url, init).asInstanceOf[js.Promise[js.Dynamic]].toFuture.flatMap { res =>
        val hdrs        = res.headers
        val ct          = Option(hdrs.get("content-type").asInstanceOf[String])
        val cd          = Option(hdrs.get("content-disposition").asInstanceOf[String])
        val respHeaders = extractHeaders(hdrs)
        res
          .arrayBuffer()
          .asInstanceOf[js.Promise[scala.scalajs.js.typedarray.ArrayBuffer]]
          .toFuture
          .map { buf =>
            val arr = new scala.scalajs.js.typedarray.Int8Array(buf)
            HttpTransport.BinaryResponse(res.status.asInstanceOf[Int], ct, cd, arr.toArray, respHeaders)
          }
      }
    }.orDie
