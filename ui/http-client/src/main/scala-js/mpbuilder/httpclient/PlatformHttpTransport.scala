package mpbuilder.httpclient

import cats.effect.IO

import scala.scalajs.js
import scala.scalajs.js.typedarray.{ArrayBuffer, Int8Array, byteArray2Int8Array}

/** Browser transport on `window.fetch` (non-2xx responses are returned, not raised). */
object PlatformHttpTransport extends HttpTransport:
  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): IO[HttpTransport.Response] =
    val payload: js.Any = body match
      case Some(RequestBody.Text(text))   => text
      case Some(RequestBody.Bytes(bytes)) => byteArray2Int8Array(bytes)
      case None                           => js.undefined
    val init = js.Dynamic.literal(method = method, headers = js.Dictionary(headers*), body = payload)
    fetch(url, init).flatMap { res =>
      IO.fromPromise(IO(res.text().asInstanceOf[js.Promise[String]]))
        .map(text => HttpTransport.Response(res.status.asInstanceOf[Int], text))
    }

  override def getBytes(url: String, headers: Seq[(String, String)]): IO[HttpTransport.BinaryResponse] =
    val init = js.Dynamic.literal(method = "GET", headers = js.Dictionary(headers*))
    fetch(url, init).flatMap { res =>
      val ct = Option(res.headers.get("content-type").asInstanceOf[String])
      val cd = Option(res.headers.get("content-disposition").asInstanceOf[String])
      IO.fromPromise(IO(res.arrayBuffer().asInstanceOf[js.Promise[ArrayBuffer]])).map { buf =>
        HttpTransport.BinaryResponse(res.status.asInstanceOf[Int], ct, cd, new Int8Array(buf).toArray)
      }
    }

  private def fetch(url: String, init: js.Dynamic): IO[js.Dynamic] =
    IO.fromPromise(IO(js.Dynamic.global.fetch(url, init).asInstanceOf[js.Promise[js.Dynamic]]))
