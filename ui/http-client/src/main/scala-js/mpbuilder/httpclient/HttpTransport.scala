package mpbuilder.httpclient

import scala.concurrent.{ExecutionContext, Future}

/** An asynchronous raw HTTP exchange (browser / Scala.js). Transport failures reject the returned `Future`. */
trait HttpTransport:
  def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): Future[HttpTransport.Response]

  def getBytes(url: String, headers: Seq[(String, String)]): Future[HttpTransport.BinaryResponse]

object HttpTransport:
  type Response = HttpModels.Response
  val Response: HttpModels.Response.type = HttpModels.Response

  type BinaryResponse = HttpModels.BinaryResponse
  val BinaryResponse: HttpModels.BinaryResponse.type = HttpModels.BinaryResponse

  /** Extracts the filename from a `Content-Disposition` header value. */
  def fileNameOf(contentDisposition: Option[String]): Option[String] =
    HttpModels.fileNameOf(contentDisposition)

  /** The platform's default transport (`window.fetch`). */
  def default: HttpTransport = PlatformHttpTransport

  /** Reports every exchange of `underlying`: `started` before it, `finished` after it completes (on success or
    * failure) — e.g. the page's network activity bar.
    */
  def tracked(underlying: HttpTransport, started: => Unit, finished: => Unit): HttpTransport =
    new HttpTransport:
      private def wrap[A](run: => Future[A]): Future[A] =
        started
        try
          val f = run
          f.onComplete(_ => finished)(using ExecutionContext.parasitic)
          f
        catch
          case e: Throwable =>
            finished
            throw e

      def send(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody]): Future[Response] =
        wrap(underlying.send(method, url, headers, body))

      def getBytes(url: String, headers: Seq[(String, String)]): Future[BinaryResponse] =
        wrap(underlying.getBytes(url, headers))
