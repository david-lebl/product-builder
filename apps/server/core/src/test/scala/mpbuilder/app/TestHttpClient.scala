package mpbuilder.app

import cats.effect.{IO, Resource}
import com.comcast.ip4s.{Host, Port, SocketAddress}
import fs2.{Chunk, Stream}
import fs2.io.net.Network
import mpbuilder.app.http.ServerLoggerFactory.given
import org.http4s.{Header, Headers, Method, Request, Uri}
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import org.http4s.headers.`Content-Length`
import org.typelevel.ci.CIString

import java.io.InputStream
import java.nio.charset.StandardCharsets

/** Cross-platform (JVM + Scala Native) HTTP test client backed by `http4s-ember-client` (plus raw `fs2-io` socket
  * support for `Expect: 100-continue` pre-routing body-limit checks).
  */
private[app] object TestHttpClient:

  final case class Reply(status: Int, body: Array[Byte], headers: Map[String, String]):
    def text: String = new String(body, StandardCharsets.UTF_8)

  sealed trait Body
  object BodyPublishers:
    case object Empty                                           extends Body
    final case class Bytes(data: Array[Byte], chunked: Boolean) extends Body

    def noBody(): Body                           = Empty
    def ofString(s: String): Body                = Bytes(s.getBytes(StandardCharsets.UTF_8), chunked = false)
    def ofByteArray(b: Array[Byte]): Body        = Bytes(b, chunked = false)
    def ofInputStream(f: () => InputStream): Body =
      val in = f()
      try Bytes(in.readAllBytes(), chunked = true)
      finally in.close()

  final case class Req(
      url: String,
      method: Method,
      headers: List[(String, String)],
      body: Body,
      expectContinue: Boolean = false
  )

  final class ReqBuilder(
      url: String,
      headers: List[(String, String)] = Nil,
      method: Method = Method.GET,
      body: Body = BodyPublishers.Empty,
      expectContinueFlag: Boolean = false
  ):
    def header(k: String, v: String): ReqBuilder =
      new ReqBuilder(url, headers :+ (k -> v), method, body, expectContinueFlag)
    def expectContinue(flag: Boolean): ReqBuilder =
      new ReqBuilder(url, headers, method, body, flag)
    def GET(): ReqBuilder        = new ReqBuilder(url, headers, Method.GET, BodyPublishers.Empty, expectContinueFlag)
    def POST(b: Body): ReqBuilder = new ReqBuilder(url, headers, Method.POST, b, expectContinueFlag)
    def PUT(b: Body): ReqBuilder  = new ReqBuilder(url, headers, Method.PUT, b, expectContinueFlag)
    def build(): Req             = Req(url, method, headers, body, expectContinueFlag)

  def newBuilder(url: String): ReqBuilder = new ReqBuilder(url)

  def send(req: Req): IO[Reply] =
    if req.expectContinue then sendExpectContinue(req)
    else EmberClientBuilder.default[IO].build.use(sendWith(_, req))

  private def sendExpectContinue(req: Req): IO[Reply] =
    IO.fromEither(Uri.fromString(req.url)).flatMap { uri =>
      val host = uri.host.map(_.value).getOrElse("127.0.0.1")
      val port = uri.port.getOrElse(80)
      val addr = SocketAddress(Host.fromString(host).get, Port.fromInt(port).get)
      val len = req.body match
        case BodyPublishers.Empty          => 0L
        case BodyPublishers.Bytes(data, _) => data.length.toLong
      val pathAndQuery = uri.path.renderString + (if uri.query.isEmpty then "" else "?" + uri.query.renderString)
      val headerLines  =
        List(
          s"${req.method.name} $pathAndQuery HTTP/1.1",
          s"Host: $host:$port",
          s"Content-Length: $len",
          "Expect: 100-continue",
          "Connection: close"
        ) ++ req.headers.map((k, v) => s"$k: $v")
      val wire = (headerLines.mkString("\r\n") + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII)
      Network[IO].connect(addr).use { socket =>
        socket.write(Chunk.array(wire)) *>
          socket.reads.compile.to(Array).map { bytes =>
            val head   = new String(bytes, StandardCharsets.US_ASCII)
            val status = head.linesIterator.nextOption().flatMap(_.split(' ').lift(1)).flatMap(_.toIntOption).getOrElse(0)
            Reply(status, bytes, Map.empty)
          }
      }
    }

  def sendWith(client: Client[IO], req: Req): IO[Reply] =
    IO.fromEither(Uri.fromString(req.url)).flatMap { uri =>
      val baseHeaders = Headers(req.headers.map((k, v) => Header.Raw(CIString(k), v)))
      val httpReq = req.body match
        case BodyPublishers.Empty =>
          Request[IO](method = req.method, uri = uri, headers = baseHeaders)
        case BodyPublishers.Bytes(data, chunked) =>
          val hs =
            if chunked then baseHeaders
            else baseHeaders.put(`Content-Length`.unsafeFromLong(data.length.toLong))
          Request[IO](method = req.method, uri = uri, headers = hs, body = Stream.emits(data))
      client.run(httpReq).use { res =>
        res.body.compile.to(Array).map { bytes =>
          val respHeaders = res.headers.headers.foldLeft(Map.empty[String, String]) { (acc, h) =>
            val key = h.name.toString.toLowerCase
            if acc.contains(key) then acc else acc.updated(key, h.value)
          }
          Reply(res.status.code, bytes, respHeaders)
        }
      }
    }
