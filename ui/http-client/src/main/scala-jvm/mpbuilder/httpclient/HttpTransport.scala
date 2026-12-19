package mpbuilder.httpclient

/** A synchronous raw HTTP exchange (JVM). Transport failures (connection refused, …) are thrown as exceptions. */
trait HttpTransport:
  def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): HttpTransport.Response

  def getBytes(url: String, headers: Seq[(String, String)]): HttpTransport.BinaryResponse

object HttpTransport:
  type Response = HttpModels.Response
  val Response: HttpModels.Response.type = HttpModels.Response

  type BinaryResponse = HttpModels.BinaryResponse
  val BinaryResponse: HttpModels.BinaryResponse.type = HttpModels.BinaryResponse

  /** Extracts the filename from a `Content-Disposition` header value. */
  def fileNameOf(contentDisposition: Option[String]): Option[String] =
    HttpModels.fileNameOf(contentDisposition)

  /** The platform's default transport. */
  def default: HttpTransport = PlatformHttpTransport

  /** Reports every exchange of `underlying`: `started` before it, `finished` after it (on success or failure). */
  def tracked(underlying: HttpTransport, started: => Unit, finished: => Unit): HttpTransport =
    new HttpTransport:
      def send(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody]): Response =
        started
        try underlying.send(method, url, headers, body)
        finally finished

      def getBytes(url: String, headers: Seq[(String, String)]): BinaryResponse =
        started
        try underlying.getBytes(url, headers)
        finally finished
