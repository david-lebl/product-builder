package mpbuilder.rustfixtures

import mpbuilder.httpclient.{HttpTransport, RequestBody}
import mpbuilder.shared.Sha256
import zio.*
import zio.json.ast.Json

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.Base64
import scala.collection.mutable
import scala.jdk.CollectionConverters.*

/** One recorded HTTP exchange. */
final case class Exchange(
    method: String,
    path: String,
    requestHeaders: List[(String, String)],
    requestBody: Option[RequestBody],
    status: Int,
    responseHeaders: List[(String, String)],
    responseBody: Array[Byte],
    note: Option[String]
):
  def responseText: String = new String(responseBody, StandardCharsets.UTF_8)
  def contentType: String  = responseHeaders.collectFirst { case ("content-type", v) => v }.getOrElse("")
  def bff: String          =
    if path.startsWith("/api/v1/storefront") then "storefront"
    else if path.startsWith("/api/v1/admin") then "backoffice"
    else "system"

/** An [[HttpTransport]] over the JDK client that records every exchange (the HTTP client facades and the raw checks
  * share it), so the transcripts show exactly what the Scala server answers.
  */
final class RecordingTransport(base: String, onExchange: UIO[Unit] = ZIO.unit) extends HttpTransport:

  private val client   = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
  val exchanges        = mutable.ListBuffer.empty[Exchange]
  private var nextNote = Option.empty[String]

  /** Annotates the next recorded exchange (what the check is about). */
  def note(text: String): UIO[Unit] = ZIO.succeed { nextNote = Some(text) }

  def send(
      method: String,
      url: String,
      headers: Seq[(String, String)],
      body: Option[RequestBody]
  ): UIO[HttpTransport.Response] =
    exchange(method, url, headers, body).map(e => HttpTransport.Response(e.status, e.responseText))

  def getBytes(url: String, headers: Seq[(String, String)]): UIO[HttpTransport.BinaryResponse] =
    exchange("GET", url, headers, None).map { e =>
      def h(name: String) = e.responseHeaders.collectFirst { case (`name`, v) => v }
      HttpTransport.BinaryResponse(e.status, h("content-type"), h("content-disposition"), e.responseBody)
    }

  /** A raw request (relative `path` with query), recorded like the facade calls. */
  def raw(
      method: String,
      path: String,
      headers: Seq[(String, String)] = Nil,
      body: Option[RequestBody] = None
  ): UIO[Exchange] =
    exchange(method, base + path, headers, body)

  def exchange(method: String, url: String, headers: Seq[(String, String)], body: Option[RequestBody]): UIO[Exchange] =
    ZIO.succeedBlocking {
      val publisher = body match
        case Some(RequestBody.Text(t))  => HttpRequest.BodyPublishers.ofString(t, StandardCharsets.UTF_8)
        case Some(RequestBody.Bytes(b)) => HttpRequest.BodyPublishers.ofByteArray(b.toArray)
        case None                       => HttpRequest.BodyPublishers.noBody()
      val builder = HttpRequest.newBuilder(URI.create(url)).method(method, publisher)
      headers.foreach((k, v) => builder.header(k, v))
      val res        = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
      val uri        = URI.create(url)
      val path       = uri.getRawPath + Option(uri.getRawQuery).fold("")("?" + _)
      val resHeaders = res
        .headers()
        .map()
        .asScala
        .toList
        .map((k, vs) => k.toLowerCase -> vs.asScala.mkString(", "))
        .filterNot((k, _) => k == "date" || k == ":status")
        .sortBy(_._1)
      val e = Exchange(method, path, headers.toList, body, res.statusCode(), resHeaders, res.body(), nextNote)
      nextNote = None
      exchanges += e
      e
    } <* onExchange

  // ── Writing ────────────────────────────────────────────────────────────────

  /** `http/<bff>/<nnn>-<METHOD>-<path>.json`, one exchange per file. */
  def writeAll(dir: Path): Unit =
    val counters = mutable.Map.empty[String, Int].withDefaultValue(0)
    exchanges.foreach { e =>
      val n = counters(e.bff) + 1
      counters(e.bff) = n
      val name = e.path
        .stripPrefix("/api/v1/storefront")
        .stripPrefix("/api/v1/admin")
        .takeWhile(_ != '?')
        .split('/')
        .filter(_.nonEmpty)
        .mkString("_")
        .replaceAll("[^A-Za-z0-9._-]", "~")
        .take(60)
      val file = dir.resolve(e.bff).resolve(f"$n%03d-${e.method}-${if name.isEmpty then "root" else name}.json")
      Golden.write(file, RecordingTransport.render(e, dir) + "\n")
    }

object RecordingTransport:

  private def str(s: String): Json = Json.Str(s)

  private def bytesInfo(bytes: Array[Byte], embed: Boolean): Json =
    Json.Obj(
      (List(
        "length" -> Json.Num(bytes.length),
        "sha256" -> str(Sha256.digest(bytes).value)
      ) ++ Option.when(embed && bytes.length <= 2048)("base64" -> str(Base64.getEncoder.encodeToString(bytes))))*
    )

  private def jsonOrText(text: String): Json =
    zio.json.JsonDecoder[Json].decodeJson(text).getOrElse(str(text))

  /** Header values worth recording: the bearer token is redacted, everything else as sent. */
  private def requestHeader(k: String, v: String): (String, Json) =
    if k.equalsIgnoreCase("authorization") then k -> str(if v.startsWith("Bearer ") then "Bearer <token>" else v)
    else k                                        -> str(v)

  def render(e: Exchange, dir: Path): String =
    import zio.json.EncoderOps
    val requestBody: List[(String, Json)] = e.requestBody match
      case None                       => List("requestBody" -> Json.Null)
      case Some(RequestBody.Text(t))  => List("requestBody" -> jsonOrText(t))
      case Some(RequestBody.Bytes(b)) =>
        List("requestBody" -> Json.Null, "requestBodyBytes" -> bytesInfo(b.toArray, embed = true))
    val ct                                 = e.contentType
    val responseBody: List[(String, Json)] =
      if e.path == "/openapi.json" then
        Golden.write(dir.resolve("openapi.json"), Golden.pretty(e.responseText) + "\n")
        List("responseBody" -> str("<the generated OpenAPI document: see rust/fixtures/http/openapi.json>"))
      else if e.responseBody.isEmpty then List("responseBody" -> Json.Null)
      else if ct.contains("json") then List("responseBody" -> jsonOrText(e.responseText))
      else if ct.startsWith("text/") then
        val t = e.responseText
        List("responseBody" -> str(t.take(3000))) ++ Option.when(t.length > 3000)(
          "responseBodyTruncated" -> Json.Bool(true)
        )
      else
        List("responseBody" -> Json.Null, "responseBodyBytes" -> bytesInfo(e.responseBody, embed = !ct.contains("pdf")))
    val fields: List[(String, Json)] =
      e.note.map(n => "note" -> str(n)).toList ++
        List(
          "method"         -> str(e.method),
          "path"           -> str(e.path),
          "requestHeaders" -> Json.Obj(e.requestHeaders.map(requestHeader)*)
        ) ++ requestBody ++ List(
          "status"          -> Json.Num(e.status),
          "responseHeaders" -> Json.Obj(e.responseHeaders.map((k, v) => k -> str(v))*)
        ) ++ responseBody
    Json.Obj(fields*).toJsonPretty
