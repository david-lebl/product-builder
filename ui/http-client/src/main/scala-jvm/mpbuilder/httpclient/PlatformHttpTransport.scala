package mpbuilder.httpclient

import sttp.client4.*
import sttp.model.{Header, Method, Uri}

/** JVM transport on sttp client4's synchronous backend (non-2xx responses are returned, not raised). One process-wide
  * backend, opened lazily on first use.
  */
object PlatformHttpTransport extends HttpTransport:

  private lazy val backend: SyncBackend = DefaultSyncBackend()

  private def extractHeaders(h: Seq[Header]): Seq[(String, String)] =
    h.map(hdr => hdr.name -> hdr.value)

  private def buildRequest(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): Request[Either[String, String]] =
    val base     = basicRequest.method(Method.unsafeApply(method), Uri.unsafeParse(url))
    val withBody = body match
      case Some(RequestBody.Bytes(bytes)) => base.body(bytes)
      case Some(RequestBody.Text(text))   => base.body(text)
      case None                           => base
    headers.foldLeft(withBody) { case (req, (k, v)) => req.header(k, v) }

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): HttpTransport.Response =
    val r = buildRequest(method, url, headers, body).response(asStringAlways).send(backend)
    HttpTransport.Response(r.code.code, r.body, extractHeaders(r.headers))

  override def getBytes(url: String, headers: Seq[(String, String)]): HttpTransport.BinaryResponse =
    val r = buildRequest("GET", url, headers, None).response(asByteArrayAlways).send(backend)
    HttpTransport.BinaryResponse(
      r.code.code,
      r.header("Content-Type"),
      r.header("Content-Disposition"),
      r.body,
      extractHeaders(r.headers)
    )
