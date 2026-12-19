package mpbuilder.app

import mpbuilder.api.{BeginUploadRequest, BlobPaths, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.server.RateLimit
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.*
import mpbuilder.json.JsonSupport
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.{ArtworkUploadPayload, ShopperSession}
import mpbuilder.storefront.http.api.{DraftArtworkRequest, StorefrontApi}
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.testkit.OxSpec
import ox.{Ox, supervised}

import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.{HttpClient as JHttpClient, HttpRequest as JHttpRequest, HttpResponse as JHttpResponse}
import java.nio.charset.StandardCharsets
import scala.concurrent.duration.*

/** The staged-upload routes and blob downloads over a real Netty server, driven by a plain JDK client. */
class UploadRoutesSpec extends OxSpec:

  /** Small parts, so that the server's body limit (one part + 1 MiB) is far below the files sent. */
  private val policy    = ArtworkStoragePolicy.default.copy(uploadPartSize = 256.kib)
  private val partSize  = policy.uploadPartSize.toBytes.toInt
  private val bodyLimit = ApiHttpServer.maxRequestBytes(policy)

  /** A PDF of 12 parts, more than twice the body limit. */
  private val bigPdf: Array[Byte] =
    ("%PDF-1.7\n" + "x" * (11 * partSize + 1000) + "\n%%EOF").getBytes(StandardCharsets.US_ASCII)

  private val smallPdf: Array[Byte] = ("%PDF-1.7\n" + "x" * 2000 + "\n%%EOF").getBytes(StandardCharsets.US_ASCII)

  private val client = JHttpClient.newBuilder().version(JHttpClient.Version.HTTP_1_1).build()

  private final case class Reply(status: Int, body: Array[Byte], headers: Map[String, String]):
    def text: String = new String(body, StandardCharsets.UTF_8)

  private def send(request: JHttpRequest): Reply =
    val res     = client.send(request, JHttpResponse.BodyHandlers.ofByteArray())
    val headers = Map.from(
      scala.jdk.CollectionConverters
        .MapHasAsScala(res.headers().map())
        .asScala
        .map((k, v) => k.toLowerCase -> v.get(0))
    )
    Reply(res.statusCode(), res.body(), headers)

  private def request(base: String, path: String, token: Option[String] = None): JHttpRequest.Builder =
    val b = JHttpRequest.newBuilder(URI.create(base + path))
    token.fold(b)(t => b.header("Authorization", s"Bearer $t"))

  private def postJson(base: String, path: String, json: String, token: String): Reply =
    send(
      request(base, path, Some(token))
        .header("Content-Type", "application/json")
        .POST(JHttpRequest.BodyPublishers.ofString(json))
        .build()
    )

  /** The routes of a fresh in-memory runtime (demo artworks seeded) on a random port, closed with the scope. */
  private def serve(
      throttles: Throttles = Throttles.off,
      policy: ArtworkStoragePolicy = policy
  )(using Ox): String =
    val rt   = SampleShowcaseRuntime.make(storagePolicy = policy)
    val port = ApiHttpServer.start(
      ApiHttpServer.routes(rt.storefront, rt.backoffice, rt.blobs, "memory", Right(()), throttles, policy),
      HttpConfig(host = "127.0.0.1", port = 0),
      policy
    )
    s"http://127.0.0.1:$port"

  private def guestSession(base: String): String =
    val r = send(request(base, StorefrontApi.path("session")).POST(JHttpRequest.BodyPublishers.noBody()).build())
    JsonSupport.fromJsonUnsafe[ShopperSession](r.text).token.value

  private def begin(base: String, token: String, bytes: Array[Byte], name: String = "a.pdf"): Reply =
    postJson(
      base,
      StorefrontApi.path("uploads"),
      JsonSupport.toJson(
        BeginUploadRequest(UploadPurpose.Original, NonEmptyString.unsafe(name), ByteSize.fromBytes(bytes.length.toLong))
      ),
      token
    )

  private def partsOf(reply: Reply): UploadInstruction.Parts =
    JsonSupport.fromJsonUnsafe[UploadInstruction](reply.text) match
      case parts: UploadInstruction.Parts => parts
      case other                          => throw new IllegalStateException(s"expected a parts instruction: $other")

  /** `PUT`s part `n` of `bytes` as a `Content-Length` body (what browsers send). */
  private def putPart(
      base: String,
      token: String,
      parts: UploadInstruction.Parts,
      bytes: Array[Byte],
      n: Int
  ): Reply =
    val offset = n * parts.partSize.toBytes.toInt
    val body   = bytes.slice(offset, offset + parts.partSize.toBytes.toInt)
    send(
      request(base, parts.url + n, Some(token))
        .header("Content-Type", "application/octet-stream")
        .PUT(JHttpRequest.BodyPublishers.ofByteArray(body))
        .build()
    )

  private def putAll(base: String, token: String, parts: UploadInstruction.Parts, bytes: Array[Byte]): Seq[Reply] =
    val count = UploadParts(ByteSize.fromBytes(bytes.length.toLong), parts.partSize).count
    (0 until count).map(putPart(base, token, parts, bytes, _))

  "Staged upload routes" - {
    "begin → Content-Length parts, the file far beyond the body limit → claim → streamed download".timeout(
      2.minutes
    ) in {
      supervised {
        val base     = serve()
        val token    = guestSession(base)
        val begun    = begin(base, token, bigPdf, "big flyer.pdf")
        val parts    = partsOf(begun)
        val replies  = putAll(base, token, parts, bigPdf)
        val receipts = replies.map(r => JsonSupport.fromJsonUnsafe[UploadReceipt](r.text))
        val resent   = putPart(base, token, parts, bigPdf, 11)
        val draft    = DraftArtworkRequest(
          ComponentKey.Main,
          Dimension2D.A5,
          Some(2),
          ArtworkUploadPayload(FileUpload(parts.uploadId))
        )
        val claimed  = postJson(base, StorefrontApi.path("artwork", "drafts"), JsonSupport.toJson(draft), token)
        val art      = JsonSupport.fromJsonUnsafe[ArtworkSubmissionView](claimed.text)
        val original = art.latestRevision.file.original
        val download = send(request(base, BlobPaths.download(original.key)).GET().build())
        val demoSvg  = send(
          request(base, BlobPaths.download(BlobKey.unsafe("artwork/art-seed-0901/r1-preview.svg"))).GET().build()
        )
        val missing = send(request(base, BlobPaths.download(BlobKey.unsafe("artwork/nope/r1-x"))).GET().build())

        val id = parts.uploadId
        assert(begun.status == 201 && begun.text.contains("\"kind\":\"parts\""), begun.text)
        assert(bigPdf.length > 2 * bodyLimit)
        assert(parts.url == StorefrontApi.uploadParts(id) && parts.url.endsWith(s"/uploads/${id.value}/parts/"))
        assert(parts.partSize == policy.uploadPartSize && parts.headers == UploadInstruction.PartHeaders)
        assert(replies.forall(_.status == 200), replies.map(_.text).mkString("\n"))
        assert(receipts.size == 12)
        assert(receipts.init == (1 to 11).map(n => UploadReceipt.PartStored(id, PartNumber(n).toOption.get)))
        assert(
          receipts.last == UploadReceipt.Complete(
            id,
            NonEmptyString.unsafe("big flyer.pdf"),
            ByteSize.fromBytes(bigPdf.length.toLong),
            Sha256.digest(bigPdf),
            FileFormat.Pdf
          )
        )
        assert(replies.last.text.contains("\"kind\":\"complete\""), replies.last.text)
        // The last part sent again (its answer lost): the same complete receipt.
        assert(
          resent.status == 200 && JsonSupport.fromJsonUnsafe[UploadReceipt](resent.text) == receipts.last,
          resent.text
        )
        assert(claimed.status == 200, claimed.text)
        assert(art.latestRevision.file.fileName.value == "big flyer.pdf" && original.sha256 == Sha256.digest(bigPdf))
        assert(download.status == 200)
        assert(download.body.sameElements(bigPdf))
        assert(download.headers.get("content-type").contains("application/pdf"))
        assert(download.headers.get("content-disposition").exists(_.startsWith("inline;")))
        assert(download.headers.get("x-content-type-options").contains("nosniff"))
        assert(demoSvg.status == 200 && FileFormat.sniff(demoSvg.body).contains(FileFormat.Svg))
        assert(demoSvg.headers.get("content-type").contains("image/svg+xml"))
        assert(demoSvg.headers.get("content-disposition").exists(_.startsWith("attachment;")))
        assert(demoSvg.headers.get("content-security-policy").exists(_.contains("sandbox")))
        assert(missing.status == 404)
      }
    }

    "staged bytes are never downloadable: neither parts nor an unclaimed whole file".timeout(2.minutes) in {
      supervised {
        val base    = serve()
        val token   = guestSession(base)
        val partial = partsOf(begin(base, token, bigPdf))
        val _       = putPart(base, token, partial, bigPdf, 0)
        val whole   = partsOf(begin(base, token, smallPdf))
        val done    = putPart(base, token, whole, smallPdf, 0)
        val partGet = send(
          request(base, BlobPaths.download(BlobKey.unsafe(s"staging/${partial.uploadId.value}.part0"))).GET().build()
        )
        val wholeGet = send(
          request(base, BlobPaths.download(BlobKey.unsafe(s"staging/${whole.uploadId.value}"))).GET().build()
        )
        // Not even spelled differently (a case-insensitive filesystem would resolve it to the same file):
        val upper = send(
          request(base, BlobPaths.download(BlobKey.unsafe(s"STAGING/${whole.uploadId.value}"))).GET().build()
        )
        val mixed = send(
          request(base, BlobPaths.download(BlobKey.unsafe(s"Staging/${whole.uploadId.value}"))).GET().build()
        )
        assert(done.status == 200 && done.text.contains("\"kind\":\"complete\""), done.text)
        assert(partGet.status == 404 && wholeGet.status == 404 && upper.status == 404 && mixed.status == 404)
      }
    }

    "typed refusals: over-limit 413, unknown upload 404, wrong format 415 with the first part, out of order 409"
      .timeout(2.minutes) in {
      supervised {
        val base   = serve()
        val token  = guestSession(base)
        val tooBig = postJson(
          base,
          StorefrontApi.path("uploads"),
          JsonSupport.toJson(
            BeginUploadRequest(
              UploadPurpose.Original,
              NonEmptyString.unsafe("a.pdf"),
              policy.standard.maxFileBytes + 1.bytes
            )
          ),
          token
        )
        val unknown = send(
          request(base, StorefrontApi.uploadPart(UploadId.unsafe("upl_" + "0" * 32), PartNumber.First), Some(token))
            .PUT(JHttpRequest.BodyPublishers.ofByteArray(smallPdf))
            .build()
        )
        val badPart = send(
          request(base, StorefrontApi.uploadParts(UploadId.unsafe("upl_" + "0" * 32)) + "-1", Some(token))
            .PUT(JHttpRequest.BodyPublishers.ofByteArray(smallPdf))
            .build()
        )
        val html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8) ++
          Array.fill[Byte](3 * partSize)(' '.toByte)
        val htmlUp = partsOf(begin(base, token, html))
        val noAuth = send(
          request(base, htmlUp.url + 0).PUT(JHttpRequest.BodyPublishers.ofByteArray(html.take(partSize))).build()
        )
        val wrong = putPart(base, token, htmlUp, html, 0)
        // refused after its first KiB while the client is still streaming (chunked): the rest of the part is read
        // and dropped, so the client gets to read the answer
        val wrongChk = send(
          request(base, htmlUp.url + 0, Some(token))
            .PUT(JHttpRequest.BodyPublishers.ofInputStream(() => new ByteArrayInputStream(html.take(partSize))))
            .build()
        )
        val pdfUp   = partsOf(begin(base, token, bigPdf))
        val skipped = putPart(base, token, pdfUp, bigPdf, 1)
        val short   = send(
          request(base, pdfUp.url + 0, Some(token))
            .PUT(JHttpRequest.BodyPublishers.ofByteArray(bigPdf.take(partSize - 1)))
            .build()
        )
        assert(tooBig.status == 413, tooBig.text)
        assert(unknown.status == 404, unknown.text)
        assert(badPart.status == 400, badPart.text)
        assert(noAuth.status == 401, noAuth.text)
        assert(wrong.status == 415, wrong.text)
        assert(wrongChk.status == 415, wrongChk.text)
        assert(skipped.status == 409 && skipped.text.contains("UnexpectedPart"), skipped.text)
        assert(short.status == 400 && short.text.contains("SizeMismatch"), short.text)
      }
    }

    "too many open uploads per owner: 429 with a typed error".timeout(2.minutes) in {
      supervised {
        val base   = serve(policy = policy.copy(maxOpenUploads = 2))
        val token  = guestSession(base)
        val first  = begin(base, token, smallPdf)
        val second = begin(base, token, smallPdf)
        val third  = begin(base, token, smallPdf)
        val other  = begin(base, guestSession(base), smallPdf)
        assert(first.status == 201 && second.status == 201, second.text)
        assert(third.status == 429 && third.text.contains("TooManyOpenUploads"), third.text)
        assert(other.status == 201, other.text)
      }
    }

    "announcing a file counts against the uploads throttle".timeout(2.minutes) in {
      val oneUpload =
        RateLimit(perClientMaxRequests = 10, globalMaxRequests = 1, windowSeconds = 600, trustProxyHeaders = false)
      supervised {
        val base   = serve(Throttles(oneUpload, RateLimit.guestSessions))
        val token  = guestSession(base)
        val first  = begin(base, token, smallPdf)
        val second = begin(base, token, smallPdf)
        assert(first.status == 201, first.text)
        assert(second.status == 429, second.text)
      }
    }

    "Content-Length bodies over the body limit (one part + 1 MiB) are refused before routing, JSON and parts alike" in {
      // The server checks `Content-Length` before routing and refuses any body over the limit up front —
      // which is why files travel in parts. `Expect: 100-continue` lets it refuse before the body is sent
      // (413 Payload Too Large, without reading a byte of it).
      supervised {
        val base   = serve()
        val upload = send(
          request(base, StorefrontApi.uploadPart(UploadId.unsafe("upl_" + "0" * 32), PartNumber.First), Some("t"))
            .expectContinue(true)
            .PUT(JHttpRequest.BodyPublishers.ofByteArray(bigPdf))
            .build()
        )
        val json = send(
          request(base, StorefrontApi.path("artwork", "drafts"), Some("t"))
            .expectContinue(true)
            .header("Content-Type", "application/json")
            .POST(JHttpRequest.BodyPublishers.ofString("\"" + "x" * (2 * bodyLimit) + "\""))
            .build()
        )
        assert(upload.status == 413)
        assert(json.status == 413)
      }
    }
  }
