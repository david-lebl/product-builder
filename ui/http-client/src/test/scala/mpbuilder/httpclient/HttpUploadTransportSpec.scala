package mpbuilder.httpclient

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import kyo.test.*
import mpbuilder.api.{ApiError, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.artwork.*
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import mpbuilder.shared.*
import mpbuilder.shared.ByteSize
import mpbuilder.storefront.StorefrontError
import mpbuilder.storefront.http.api.StorefrontApi
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.ui.shared.files.*

import java.time.Instant

/** The HTTP upload transport against scripted exchanges: how it follows an instruction, where the session token
  * goes, progress, retries and error translation.
  */
class HttpUploadTransportSpec extends Test[Any]:

  private val base    = "https://api.test"
  private val token   = SessionToken.unsafe("tok-1")
  private val id      = UploadId.unsafe("upl_" + "a" * 32)
  private val expires = Instant.parse("2030-01-01T00:00:00Z")
  private val bytes   = Array.tabulate[Byte](10)(_.toByte)
  private val file    = BrowserPickedFile.inMemory("art.pdf", bytes)

  /** One binary request the transport sent. */
  private final case class Sent(method: String, url: String, headers: Map[String, String], body: Seq[Byte])

  /** Answers the `POST /uploads` announcement with `instruction`. */
  private def announcing(instruction: UploadInstruction): HttpTransport =
    new HttpTransport:
      def send(
          method: String,
          url: String,
          headers: Seq[(String, String)],
          body: Option[RequestBody]
      ): zio.UIO[HttpTransport.Response] =
        zio.ZIO.succeed(HttpTransport.Response(201, JsonSupport.toJson(instruction)))

      def getBytes(url: String, headers: Seq[(String, String)]): zio.UIO[HttpTransport.BinaryResponse] =
        zio.ZIO.succeed(HttpTransport.BinaryResponse(404, None, None, Array.emptyByteArray))

  /** Records every request and answers the n-th with `answer(n)` (reporting the whole body as sent first). */
  private def scripted(answer: Int => Either[String, HttpTransport.Response])(using
      Frame
  ): (BinaryUpload, AtomicRef[List[Sent]]) < Sync =
    AtomicRef.init(List.empty[Sent]).map { log =>
      val binary = new BinaryUpload:
        def send(
            method: String,
            url: String,
            headers: Seq[(String, String)],
            body: Span[Byte],
            onProgress: Long => Unit < Sync
        )(using
            Frame
        ): HttpTransport.Response < (Async & Abort[BinaryUpload.NetworkFailure]) =
          log.updateAndGet(_ :+ Sent(method, url, headers.toMap, body.toArray.toSeq)).map { all =>
            answer(all.size - 1) match
              case Right(resp)  => onProgress(body.size.toLong).andThen(resp)
              case Left(detail) => Abort.fail(BinaryUpload.NetworkFailure(detail))
          }
      (binary, log)
    }

  private def receipt(r: UploadReceipt): HttpTransport.Response = HttpTransport.Response(200, JsonSupport.toJson(r))

  private val stored   = (n: Int) => receipt(UploadReceipt.PartStored(id, PartNumber(n).toOption.get))
  private val complete = receipt(
    UploadReceipt.Complete(
      id,
      NonEmptyString.unsafe("art.pdf"),
      ByteSize.fromBytes(10L),
      Sha256.digest(bytes),
      FileFormat.Pdf
    )
  )

  private def parts(url: String) =
    UploadInstruction.Parts(id, url, ByteSize.fromBytes(4L), UploadInstruction.PartHeaders, expires)

  private def transport(instruction: UploadInstruction, binary: BinaryUpload) =
    HttpClients.storefrontUploads(base, FileSlicer.inMemory, announcing(instruction), binary)

  "HttpUploadTransport" - {
    "sends each part to the resolved API URL with the bearer token and reports progress per part" in {
      for
        (binary, log) <- scripted(n => Right(if n < 2 then stored(n + 1) else complete))
        progress      <- AtomicRef.init(List.empty[Long])
        result        <- transport(parts(StorefrontApi.uploadParts(id)), binary)
          .upload(token, UploadPurpose.Original, file, p => progress.update(_ :+ p.sent.toBytes))
        sent     <- log.get
        reported <- progress.get
      yield
        assert(result == id)
        assert(sent.map(_.url) == (0 to 2).map(n => s"$base${StorefrontApi.uploadParts(id)}$n"))
        assert(sent.map(_.body) == List(bytes.slice(0, 4).toSeq, bytes.slice(4, 8).toSeq, bytes.slice(8, 10).toSeq))
        assert(sent.forall(s => s.method == "PUT" && s.headers.get("Authorization").contains("Bearer tok-1")))
        assert(sent.forall(_.headers.get("Content-Type").contains("application/octet-stream")))
        assert(reported == List(4L, 8L, 10L))
    }

    "never sends the session token to another host" in {
      val direct = UploadInstruction.Single(
        id,
        TransferMethod.Put,
        "https://storage.example/b/o?sig=1",
        Map("x-goog-meta" -> "1"),
        expires
      )
      for
        (single, singleLog) <- scripted(_ => Right(HttpTransport.Response(200, "")))
        singleId            <- transport(direct, single).upload(token, UploadPurpose.Original, file, _ => Kyo.unit)
        (foreign, partsLog) <- scripted(n => Right(if n < 2 then stored(n + 1) else complete))
        _                   <- transport(parts("https://parts.example/u/"), foreign).upload(
          token,
          UploadPurpose.Original,
          file,
          _ => Kyo.unit
        )
        singleSent <- singleLog.get
        partsSent  <- partsLog.get
      yield
        assert(singleId == id)
        assert(
          singleSent == List(Sent("PUT", "https://storage.example/b/o?sig=1", Map("x-goog-meta" -> "1"), bytes.toSeq))
        )
        assert(partsSent.map(_.url).head == "https://parts.example/u/0")
        assert(partsSent.forall(!_.headers.contains("Authorization")))
    }

    "re-sends a part once after a network failure; a second failure is Failed" in {
      for
        (flaky, flakyLog) <- scripted {
          case 1 => Left("connection reset")
          case 0 => Right(stored(1))
          case 2 => Right(stored(2))
          case _ => Right(complete)
        }
        recovered <- transport(parts(StorefrontApi.uploadParts(id)), flaky)
          .upload(token, UploadPurpose.Original, file, _ => Kyo.unit)
        flakySent <- flakyLog.get
        (down, _) <- scripted(_ => Left("offline"))
        failed    <- Abort.run[UploadIssue](
          transport(parts(StorefrontApi.uploadParts(id)), down)
            .upload(token, UploadPurpose.Original, file, _ => Kyo.unit)
        )
      yield
        assert(recovered == id)
        assert(flakySent.map(_.url.last) == List('0', '1', '1', '2'))
        assert(failed == Result.fail(UploadIssue.Failed))
    }

    "a last part whose answer was lost is sent again and completes with the server's repeated complete receipt" in {
      for
        (lossy, lossyLog) <- scripted {
          case 0 => Right(stored(1))
          case 1 => Right(stored(2))
          case 2 => Left("connection reset after the body was sent")
          case _ => Right(complete)
        }
        progress <- AtomicRef.init(List.empty[Long])
        result   <- transport(parts(StorefrontApi.uploadParts(id)), lossy)
          .upload(token, UploadPurpose.Original, file, p => progress.update(_ :+ p.sent.toBytes))
        sent     <- lossyLog.get
        reported <- progress.get
      yield
        assert(result == id)
        assert(sent.map(_.url.last) == List('0', '1', '2', '2'))
        assert(sent.drop(2).forall(_.body == bytes.slice(8, 10).toSeq))
        assert(reported.lastOption.contains(10L))
    }

    "translates the API's error envelope; other failures are Failed" in {
      val rejected = StorefrontError.ArtworkFailure(
        ArtworkError.FileRejected(ContentRejection.UnsupportedFormat(None, Set(FileFormat.Pdf)))
      )
      val envelope =
        HttpTransport.Response(415, JsonSupport.toJson(ApiError(rejected.message, rejected: StorefrontError)))
      for
        (refusing, _) <- scripted(_ => Right(envelope))
        refused       <- Abort.run[UploadIssue](
          transport(parts(StorefrontApi.uploadParts(id)), refusing)
            .upload(token, UploadPurpose.Original, file, _ => Kyo.unit)
        )
        (throttled, _) <- scripted(_ => Right(HttpTransport.Response(429, "slow down")))
        limited        <- Abort.run[UploadIssue](
          transport(parts(StorefrontApi.uploadParts(id)), throttled)
            .upload(token, UploadPurpose.Original, file, _ => Kyo.unit)
        )
      yield
        assert(refused == Result.fail(UploadIssue.UnsupportedFormat(Set(FileFormat.Pdf))))
        assert(limited == Result.fail(UploadIssue.Failed))
    }
  }
