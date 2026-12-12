package mpbuilder.bench

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.util.Arrays

/** Times a staged artwork upload through the storefront API (begin upload, then PUT every part). */
object Upload:
  def run(port: Int, purposeJson: String, options: Options): Int =
    val size = options.int("size", 16 * 1024 * 1024)
    val runs = options.int("runs", 5)
    options.done()
    val purpose = ujson.read(purposeJson)
    val base    = s"http://127.0.0.1:$port"
    val client  = HttpClient.newBuilder.version(HttpClient.Version.HTTP_1_1).build

    def send(method: String, path: String, headers: Map[String, String], body: Array[Byte] = Array.emptyByteArray) =
      val builder = HttpRequest.newBuilder(URI.create(base + path))
        .method(method, HttpRequest.BodyPublishers.ofByteArray(body))
      headers.foreach((name, value) => builder.header(name, value))
      val response = client.send(builder.build, HttpResponse.BodyHandlers.ofString)
      if response.statusCode / 100 != 2 then
        throw IllegalStateException(s"$method $path answered ${response.statusCode}: ${response.body.take(500)}")
      response.body

    val token = ujson.read(send("POST", "/api/v1/storefront/session", Map.empty))("session")("token").str
    val auth  = Map("Authorization" -> s"Bearer $token")
    // A PDF signature is enough for the content check; the rest is filler.
    val body = Arrays.copyOf("%PDF-1.7\n".getBytes, size)
    Arrays.fill(body, 9, size - 7, 'x'.toByte)
    "\n%%EOF\n".getBytes.copyToArray(body, size - 7)

    val timings = (1 to runs).map { _ =>
      val started = System.nanoTime
      val begin   = ujson.Obj("purpose" -> purpose, "fileName" -> "big.pdf", "sizeBytes" -> size)
      val instruction = ujson.read(
        send("POST", "/api/v1/storefront/uploads", auth + ("Content-Type" -> "application/json"), ujson.write(begin).getBytes)
      )
      val partSize = instruction("partSize").num.toInt
      for (offset, number) <- (0 until size by partSize).zipWithIndex do
        send(
          "PUT",
          instruction("url").str + number,
          auth + ("Content-Type" -> "application/octet-stream"),
          Arrays.copyOfRange(body, offset, math.min(size, offset + partSize))
        )
      (System.nanoTime - started) / 1e9
    }.sorted

    val best = timings.head
    println(
      f"size=${size >> 20}MiB runs=$runs best=$best%.3fs median=${timings(timings.size / 2)}%.3fs " +
        f"MiB/s=${size / 1048576.0 / best}%.0f"
    )
    0
