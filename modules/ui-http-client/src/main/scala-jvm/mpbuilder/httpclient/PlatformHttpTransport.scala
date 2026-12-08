package mpbuilder.httpclient

import kyo.*

/** JVM transport on kyo-http's client (non-2xx responses are returned, not raised). */
object PlatformHttpTransport extends HttpTransport:
  override def send(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody])(using
      Frame
  ): HttpTransport.Response < Async =
    val response = body match
      case Some(RequestBody.Bytes(bytes)) => PlatformBinaryUpload.exchange(method, url, headers, bytes)
      case Some(RequestBody.Text(text))   => textExchange(method, url, headers, text)
      case None                           => textExchange(method, url, headers, "")
    response.orPanic

  override def getBytes(url: String, headers: Seq[(String, String)])(using
      Frame
  ): HttpTransport.BinaryResponse < Async =
    HttpClient
      .getBinaryResponse(url, headers, failOnError = false)
      .map { r =>
        val ct = r.headers.get("Content-Type").toOption
        val cd = r.headers.get("Content-Disposition").toOption
        HttpTransport.BinaryResponse(r.status.code, ct, cd, r.fields.body.toArray)
      }
      .orPanic

  private def textExchange(method: String, url: String, headers: Seq[(String, String)], payload: String)(using
      Frame
  ): HttpTransport.Response < (Async & Abort[HttpException]) =
    val sent = method match
      case "GET"    => HttpClient.getTextResponse(url, headers, failOnError = false)
      case "POST"   => HttpClient.postTextResponse(url, payload, headers, failOnError = false)
      case "PUT"    => HttpClient.putTextResponse(url, payload, headers, failOnError = false)
      case "PATCH"  => HttpClient.patchTextResponse(url, payload, headers, failOnError = false)
      case "DELETE" => HttpClient.deleteTextResponse(url, headers, failOnError = false)
      case other    => Abort.panic(new IllegalArgumentException(s"Unsupported HTTP method $other"))
    sent.map(r => HttpTransport.Response(r.status.code, r.fields.body))
