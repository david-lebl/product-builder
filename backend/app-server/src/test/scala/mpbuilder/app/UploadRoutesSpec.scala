package mpbuilder.app

import kyo.*
import kyo.test.*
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

import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.{HttpClient as JHttpClient, HttpRequest as JHttpRequest, HttpResponse as JHttpResponse}
import java.nio.charset.StandardCharsets

/** The staged-upload routes and blob downloads over real kyo-http, driven by a plain JDK client. */
class UploadRoutesSpec extends Test[Any]:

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

  private def send(request: JHttpRequest)(using Frame): Reply < Sync =
    Sync.defer {
      val res     = client.send(request, JHttpResponse.BodyHandlers.ofByteArray())
      val headers = Map.from(
        scala.jdk.CollectionConverters
          .MapHasAsScala(res.headers().map())
          .asScala
          .map((k, v) => k.toLowerCase -> v.get(0))
      )
      Reply(res.statusCode(), res.body(), headers)
    }

  private def request(base: String, path: String, token: Option[String] = None): JHttpRequest.Builder =
    val b = JHttpRequest.newBuilder(URI.create(base + path))
    token.fold(b)(t => b.header("Authorization", s"Bearer $t"))

  private def postJson(base: String, path: String, json: String, token: String)(using Frame): Reply < Sync =
    send(
      request(base, path, Some(token))
        .header("Content-Type", "application/json")
        .POST(JHttpRequest.BodyPublishers.ofString(json))
        .build()
    )

  /** The routes of a fresh in-memory runtime (demo artworks seeded) on a random port, closed with the scope. */
  private def serve(throttles: Throttles = Throttles.off, policy: ArtworkStoragePolicy = policy)(using
      Frame
  ): String < (Async & Scope & Abort[Any]) =
    for
      rt <- SampleShowcaseRuntime.make(storagePolicy = policy)
      config = ApiHttpServer.serverConfig(HttpConfig(host = "127.0.0.1", port = 0), policy)
      server <- HttpServer.init(config)(
        ApiHttpServer.handlers(rt.storefront, rt.backoffice, rt.blobs, "memory", Kyo.unit, throttles, policy)*
      )
    yield s"http://127.0.0.1:${server.port}"

  private def guestSession(base: String)(using Frame): String < Sync =
    send(request(base, StorefrontApi.path("session")).POST(JHttpRequest.BodyPublishers.noBody()).build())
      .map(r => JsonSupport.fromJsonUnsafe[ShopperSession](r.text).token.value)

  private def begin(base: String, token: String, bytes: Array[Byte], name: String = "a.pdf")(using
      Frame
  ): Reply < Sync =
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
  private def putPart(base: String, token: String, parts: UploadInstruction.Parts, bytes: Array[Byte], n: Int)(using
      Frame
  ): Reply < Sync =
    val offset = n * parts.partSize.toBytes.toInt
    val body   = bytes.slice(offset, offset + parts.partSize.toBytes.toInt)
    send(
      request(base, parts.url + n, Some(token))
        .header("Content-Type", "application/octet-stream")
        .PUT(JHttpRequest.BodyPublishers.ofByteArray(body))
        .build()
    )

  private def putAll(base: String, token: String, parts: UploadInstruction.Parts, bytes: Array[Byte])(using
      Frame
  ): Seq[Reply] < Sync =
    val count = UploadParts(ByteSize.fromBytes(bytes.length.toLong), parts.partSize).count
    Kyo.foreach(0 until count)(putPart(base, token, parts, bytes, _))

  "Staged upload routes" - {
    "begin → Content-Length parts, the file far beyond the body limit → claim → streamed download".timeout(
      2.minutes
    ) in {
      Scope.run {
        for
          base  <- serve()
          token <- guestSession(base)
          begun <- begin(base, token, bigPdf, "big flyer.pdf")
          parts = partsOf(begun)
          replies <- putAll(base, token, parts, bigPdf)
          receipts = replies.map(r => JsonSupport.fromJsonUnsafe[UploadReceipt](r.text))
          resent <- putPart(base, token, parts, bigPdf, 11)
          draft = DraftArtworkRequest(
            ComponentKey.Main,
            Dimension2D.A5,
            Some(2),
            ArtworkUploadPayload(FileUpload(parts.uploadId))
          )
          claimed <- postJson(base, StorefrontApi.path("artwork", "drafts"), JsonSupport.toJson(draft), token)
          art      = JsonSupport.fromJsonUnsafe[ArtworkSubmissionView](claimed.text)
          original = art.latestRevision.file.original
          download <- send(request(base, BlobPaths.download(original.key)).GET().build())
          demoSvg  <- send(
            request(base, BlobPaths.download(BlobKey.unsafe("artwork/art-seed-0901/r1-preview.svg"))).GET().build()
          )
          missing <- send(request(base, BlobPaths.download(BlobKey.unsafe("artwork/nope/r1-x"))).GET().build())
        yield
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
          assert(demoSvg.status == 200 && FileFormat.sniff(Chunk.from(demoSvg.body)).contains(FileFormat.Svg))
          assert(demoSvg.headers.get("content-type").contains("image/svg+xml"))
          assert(demoSvg.headers.get("content-disposition").exists(_.startsWith("attachment;")))
          assert(demoSvg.headers.get("content-security-policy").exists(_.contains("sandbox")))
          assert(missing.status == 404)
      }
    }

    "staged bytes are never downloadable: neither parts nor an unclaimed whole file".timeout(2.minutes) in {
      Scope.run {
        for
          base    <- serve()
          token   <- guestSession(base)
          partial <- begin(base, token, bigPdf).map(partsOf)
          _       <- putPart(base, token, partial, bigPdf, 0)
          whole   <- begin(base, token, smallPdf).map(partsOf)
          done    <- putPart(base, token, whole, smallPdf, 0)
          partGet <- send(
            request(base, BlobPaths.download(BlobKey.unsafe(s"staging/${partial.uploadId.value}.part0"))).GET().build()
          )
          wholeGet <- send(
            request(base, BlobPaths.download(BlobKey.unsafe(s"staging/${whole.uploadId.value}"))).GET().build()
          )
          // Not even spelled differently (a case-insensitive filesystem would resolve it to the same file):
          upper <- send(
            request(base, BlobPaths.download(BlobKey.unsafe(s"STAGING/${whole.uploadId.value}"))).GET().build()
          )
          mixed <- send(
            request(base, BlobPaths.download(BlobKey.unsafe(s"Staging/${whole.uploadId.value}"))).GET().build()
          )
        yield
          assert(done.status == 200 && done.text.contains("\"kind\":\"complete\""), done.text)
          assert(partGet.status == 404 && wholeGet.status == 404 && upper.status == 404 && mixed.status == 404)
      }
    }

    "typed refusals: over-limit 413, unknown upload 404, wrong format 415 with the first part, out of order 409"
      .timeout(2.minutes) in {
      Scope.run {
        for
          base   <- serve()
          token  <- guestSession(base)
          tooBig <- postJson(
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
          unknown <- send(
            request(base, StorefrontApi.uploadPart(UploadId.unsafe("upl_" + "0" * 32), PartNumber.First), Some(token))
              .PUT(JHttpRequest.BodyPublishers.ofByteArray(smallPdf))
              .build()
          )
          badPart <- send(
            request(base, StorefrontApi.uploadParts(UploadId.unsafe("upl_" + "0" * 32)) + "-1", Some(token))
              .PUT(JHttpRequest.BodyPublishers.ofByteArray(smallPdf))
              .build()
          )
          html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8) ++
            Array.fill[Byte](3 * partSize)(' '.toByte)
          htmlUp <- begin(base, token, html).map(partsOf)
          noAuth <- send(
            request(base, htmlUp.url + 0).PUT(JHttpRequest.BodyPublishers.ofByteArray(html.take(partSize))).build()
          )
          wrong <- putPart(base, token, htmlUp, html, 0)
          // refused after its first KiB while the client is still streaming (chunked): the rest of the part is read
          // and dropped, so the client gets to read the answer
          wrongChk <- send(
            request(base, htmlUp.url + 0, Some(token))
              .PUT(JHttpRequest.BodyPublishers.ofInputStream(() => new ByteArrayInputStream(html.take(partSize))))
              .build()
          )
          pdfUp   <- begin(base, token, bigPdf).map(partsOf)
          skipped <- putPart(base, token, pdfUp, bigPdf, 1)
          short   <- send(
            request(base, pdfUp.url + 0, Some(token))
              .PUT(JHttpRequest.BodyPublishers.ofByteArray(bigPdf.take(partSize - 1)))
              .build()
          )
        yield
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
      Scope.run {
        for
          base   <- serve(policy = policy.copy(maxOpenUploads = 2))
          token  <- guestSession(base)
          first  <- begin(base, token, smallPdf)
          second <- begin(base, token, smallPdf)
          third  <- begin(base, token, smallPdf)
          other  <- guestSession(base).map(begin(base, _, smallPdf))
        yield
          assert(first.status == 201 && second.status == 201, second.text)
          assert(third.status == 429 && third.text.contains("TooManyOpenUploads"), third.text)
          assert(other.status == 201, other.text)
      }
    }

    "announcing a file counts against the uploads throttle".timeout(2.minutes) in {
      val oneUpload =
        RateLimit(perClientMaxRequests = 10, globalMaxRequests = 1, windowSeconds = 600, trustProxyHeaders = false)
      Scope.run {
        for
          base   <- serve(Throttles(oneUpload, RateLimit.guestSessions))
          token  <- guestSession(base)
          first  <- begin(base, token, smallPdf)
          second <- begin(base, token, smallPdf)
        yield
          assert(first.status == 201, first.text)
          assert(second.status == 429, second.text)
      }
    }

    "Content-Length bodies over the body limit (one part + 1 MiB) are refused before routing, JSON and parts alike" in {
      // kyo-http 1.0.0-RC7 buffers every Content-Length body (streaming routes included) and refuses one over
      // `maxContentLength` up front — which is why files travel in parts. `Expect: 100-continue` makes the refusal
      // deterministic (417 instead of a 413 racing the unsent body).
      Scope.run {
        for
          base   <- serve()
          upload <- send(
            request(base, StorefrontApi.uploadPart(UploadId.unsafe("upl_" + "0" * 32), PartNumber.First), Some("t"))
              .expectContinue(true)
              .PUT(JHttpRequest.BodyPublishers.ofByteArray(bigPdf))
              .build()
          )
          json <- send(
            request(base, StorefrontApi.path("artwork", "drafts"), Some("t"))
              .expectContinue(true)
              .header("Content-Type", "application/json")
              .POST(JHttpRequest.BodyPublishers.ofString("\"" + "x" * (2 * bodyLimit) + "\""))
              .build()
          )
        yield
          assert(upload.status == 417)
          assert(json.status == 417)
      }
    }
  }
