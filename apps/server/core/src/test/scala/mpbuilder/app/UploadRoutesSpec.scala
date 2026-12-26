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

import java.nio.charset.StandardCharsets

/** The staged-upload routes and blob downloads over real kyo-http, driven by `kyo.HttpClient`. */
class UploadRoutesSpec extends Test[Any]:

  /** Small parts, so that the server's body limit (one part + 1 MiB) is far below the files sent. */
  private val policy    = ArtworkStoragePolicy.default.copy(uploadPartSize = 256.kib)
  private val partSize  = policy.uploadPartSize.toBytes.toInt
  private val bodyLimit = ApiHttpServer.maxRequestBytes(policy)

  /** A PDF of 12 parts, more than twice the body limit. */
  private val bigPdf: Array[Byte] =
    ("%PDF-1.7\n" + "x" * (11 * partSize + 1000) + "\n%%EOF").getBytes(StandardCharsets.US_ASCII)

  private val smallPdf: Array[Byte] = ("%PDF-1.7\n" + "x" * 2000 + "\n%%EOF").getBytes(StandardCharsets.US_ASCII)

  private final case class Reply(status: Int, body: Array[Byte], headers: Map[String, String]):
    def text: String = new String(body, StandardCharsets.UTF_8)

  private def authHeaders(token: Option[String], extra: (String, String)*): Seq[(String, String)] =
    token.map(t => "Authorization" -> s"Bearer $t").toSeq ++ extra

  private val inspectedHeaders = List(
    "content-type",
    "content-disposition",
    "x-content-type-options",
    "content-security-policy",
    "access-control-allow-origin",
    "access-control-allow-headers",
    "retry-after"
  )

  private def extractHeaders(h: HttpHeaders): Map[String, String] =
    inspectedHeaders.flatMap(name => h.get(name).toOption.map(name -> _)).toMap

  private def get(base: String, path: String, token: Option[String] = None)(using Frame): Reply < Async =
    HttpClient
      .getBinaryResponse(base + path, authHeaders(token), failOnError = false)
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

  private def postEmpty(base: String, path: String, token: Option[String] = None)(using Frame): Reply < Async =
    HttpClient
      .postBinaryResponse(base + path, Span.empty[Byte], authHeaders(token), failOnError = false)
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

  private def postJson(base: String, path: String, json: String, token: String, extra: (String, String)*)(using
      Frame
  ): Reply < Async =
    HttpClient
      .postBinaryResponse(
        base + path,
        Span.fromUnsafe(json.getBytes(StandardCharsets.UTF_8)),
        authHeaders(Some(token), (("Content-Type" -> "application/json") +: extra)*),
        failOnError = false
      )
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

  private def putBytes(
      base: String,
      path: String,
      bytes: Array[Byte],
      token: Option[String] = None,
      extra: (String, String)*
  )(using
      Frame
  ): Reply < Async =
    HttpClient
      .putBinaryResponse(
        base + path,
        Span.fromUnsafe(bytes),
        authHeaders(token, (("Content-Type" -> "application/octet-stream") +: extra)*),
        failOnError = false
      )
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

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

  private def guestSession(base: String)(using Frame): String < Async =
    postEmpty(base, StorefrontApi.path("session"))
      .map(r => JsonSupport.fromJsonUnsafe[ShopperSession](r.text).token.value)

  private def begin(base: String, token: String, bytes: Array[Byte], name: String = "a.pdf")(using
      Frame
  ): Reply < Async =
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
  ): Reply < Async =
    val offset = n * parts.partSize.toBytes.toInt
    val body   = bytes.slice(offset, offset + parts.partSize.toBytes.toInt)
    putBytes(base, parts.url + n, body, Some(token))

  private def putAll(base: String, token: String, parts: UploadInstruction.Parts, bytes: Array[Byte])(using
      Frame
  ): Seq[Reply] < Async =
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
          download <- get(base, BlobPaths.download(original.key))
          demoSvg  <- get(base, BlobPaths.download(BlobKey.unsafe("artwork/art-seed-0901/r1-preview.svg")))
          missing  <- get(base, BlobPaths.download(BlobKey.unsafe("artwork/nope/r1-x")))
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
          partGet  <- get(base, BlobPaths.download(BlobKey.unsafe(s"staging/${partial.uploadId.value}.part0")))
          wholeGet <- get(base, BlobPaths.download(BlobKey.unsafe(s"staging/${whole.uploadId.value}")))
          // Not even spelled differently (a case-insensitive filesystem would resolve it to the same file):
          upper <- get(base, BlobPaths.download(BlobKey.unsafe(s"STAGING/${whole.uploadId.value}")))
          mixed <- get(base, BlobPaths.download(BlobKey.unsafe(s"Staging/${whole.uploadId.value}")))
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
          unknown <- putBytes(base, StorefrontApi.uploadPart(UploadId.unsafe("upl_" + "0" * 32), PartNumber.First), smallPdf, Some(token))
          badPart <- putBytes(base, StorefrontApi.uploadParts(UploadId.unsafe("upl_" + "0" * 32)) + "-1", smallPdf, Some(token))
          html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8) ++
            Array.fill[Byte](3 * partSize)(' '.toByte)
          htmlUp   <- begin(base, token, html).map(partsOf)
          noAuth   <- putBytes(base, htmlUp.url + 0, html.take(partSize))
          wrong    <- putPart(base, token, htmlUp, html, 0)
          wrongChk <- putBytes(base, htmlUp.url + 0, html.take(partSize), Some(token))
          pdfUp    <- begin(base, token, bigPdf).map(partsOf)
          skipped  <- putPart(base, token, pdfUp, bigPdf, 1)
          short    <- putBytes(base, pdfUp.url + 0, bigPdf.take(partSize - 1), Some(token))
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
      Scope.run {
        for
          base   <- serve()
          upload <- Abort.run[HttpException](
            HttpClient.putBinaryResponse(
              base + StorefrontApi.uploadPart(UploadId.unsafe("upl_" + "0" * 32), PartNumber.First),
              Span.fromUnsafe(bigPdf),
              Seq("Authorization" -> "Bearer t", "Expect" -> "100-continue"),
              failOnError = false
            )
          )
          json <- Abort.run[HttpException](
            HttpClient.postBinaryResponse(
              base + StorefrontApi.path("artwork", "drafts"),
              Span.fromUnsafe(("\"" + "x" * (2 * bodyLimit) + "\"").getBytes(StandardCharsets.UTF_8)),
              Seq("Authorization" -> "Bearer t", "Content-Type" -> "application/json", "Expect" -> "100-continue"),
              failOnError = false
            )
          )
        yield
          assert(upload.foldError(r => r.status.code == 413 || r.status.code == 417, _ => true))
          assert(json.foldError(r => r.status.code == 413 || r.status.code == 417, _ => true))
      }
    }
  }
