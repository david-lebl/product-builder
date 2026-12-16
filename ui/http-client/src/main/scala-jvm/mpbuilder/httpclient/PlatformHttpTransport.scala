package mpbuilder.httpclient

import zio.*
import zio.http.{Body, Client, Headers, Method, Request, URL}

/** JVM transport on zio-http's client (non-2xx responses are returned, not raised). One process-wide client, opened
  * on first use in the global scope.
  */
object PlatformHttpTransport extends HttpTransport:

  private lazy val client: Client =
    Unsafe.unsafe { implicit u =>
      Runtime.default.unsafe
        .run(Client.default.build.provideEnvironment(ZEnvironment(Scope.global)).map(_.get[Client]))
        .getOrThrowFiberFailure()
    }

  /** `method url` with `body`; any status is returned, a failed exchange is a defect. */
  private[httpclient] def exchange(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Body
  ): Task[zio.http.Response] =
    for
      target <- ZIO.fromEither(URL.decode(url))
      res    <- client.batched(
        Request(
          method = Method.fromString(method),
          url = target,
          headers = Headers(headers.map((k, v) => zio.http.Header.Custom(k, v))),
          body = body
        )
      )
    yield res

  private def extractHeaders(h: Headers): Seq[(String, String)] =
    h.toSeq.map(hdr => hdr.headerName -> hdr.renderedValue)

  override def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): UIO[HttpTransport.Response] =
    val payload = body match
      case Some(RequestBody.Bytes(bytes)) => Body.fromChunk(bytes)
      case Some(RequestBody.Text(text))   => Body.fromString(text)
      case None                           => Body.empty
    exchange(method, url, headers, payload)
      .flatMap(r => r.body.asString.map(HttpTransport.Response(r.status.code, _, extractHeaders(r.headers))))
      .orDie

  override def getBytes(url: String, headers: Seq[(String, String)]): UIO[HttpTransport.BinaryResponse] =
    exchange("GET", url, headers, Body.empty).flatMap { r =>
      r.body.asArray.map(bytes =>
        HttpTransport.BinaryResponse(
          r.status.code,
          r.headers.get("Content-Type"),
          r.headers.get("Content-Disposition"),
          bytes,
          extractHeaders(r.headers)
        )
      )
    }.orDie
