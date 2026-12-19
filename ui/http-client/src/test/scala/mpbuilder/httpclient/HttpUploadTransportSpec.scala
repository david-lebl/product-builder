package mpbuilder.httpclient

import mpbuilder.api.{ApiError, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.artwork.*
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontError
import mpbuilder.storefront.http.api.StorefrontApi
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.testkit.OxSpec
import mpbuilder.ui.files.*

import java.time.Instant
import scala.collection.mutable.ListBuffer

/** The HTTP upload transport against scripted exchanges: how it follows an instruction, where the session token
  * goes, progress, retries and error translation.
  */
class HttpUploadTransportSpec extends OxSpec:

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
      ): HttpTransport.Response =
        HttpTransport.Response(201, JsonSupport.toJson(instruction))

      def getBytes(url: String, headers: Seq[(String, String)]): HttpTransport.BinaryResponse =
        HttpTransport.BinaryResponse(404, None, None, Array.emptyByteArray)

  /** Records every request and answers the n-th with `answer(n)` (reporting the whole body as sent first). */
  private def scripted(answer: Int => Either[String, HttpTransport.Response]): (BinaryUpload, ListBuffer[Sent]) =
    val log    = ListBuffer.empty[Sent]
    val binary = new BinaryUpload:
      def send(
          method: String,
          url: String,
          headers: Seq[(String, String)],
          body: Array[Byte],
          onProgress: Long => Unit
      ): Either[BinaryUpload.NetworkFailure, HttpTransport.Response] =
        val index = log.size
        log += Sent(method, url, headers.toMap, body.toSeq): Unit
        answer(index) match
          case Right(resp) =>
            onProgress(body.length.toLong)
            Right(resp)
          case Left(detail) => Left(BinaryUpload.NetworkFailure(detail))
    (binary, log)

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
      val (binary, log) = scripted(n => Right(if n < 2 then stored(n + 1) else complete))
      val progress      = ListBuffer.empty[Long]
      val result        = transport(parts(StorefrontApi.uploadParts(id)), binary)
        .upload(token, UploadPurpose.Original, file, p => { progress += p.sent.toBytes: Unit })
      val sent     = log.toList
      val reported = progress.toList

      assert(result == Right(id))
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
      val (single, singleLog) = scripted(_ => Right(HttpTransport.Response(200, "")))
      val singleId            = transport(direct, single).upload(token, UploadPurpose.Original, file, _ => ())
      val (foreign, partsLog) = scripted(n => Right(if n < 2 then stored(n + 1) else complete))
      val partsResult         = transport(parts("https://parts.example/u/"), foreign)
        .upload(token, UploadPurpose.Original, file, _ => ())

      assert(singleId == Right(id))
      assert(partsResult == Right(id))
      assert(
        singleLog.toList == List(Sent("PUT", "https://storage.example/b/o?sig=1", Map("x-goog-meta" -> "1"), bytes.toSeq))
      )
      assert(partsLog.map(_.url).head == "https://parts.example/u/0")
      assert(partsLog.forall(!_.headers.contains("Authorization")))
    }

    "re-sends a part once after a network failure; a second failure is Failed" in {
      val (flaky, flakyLog) = scripted {
        case 1 => Left("connection reset")
        case 0 => Right(stored(1))
        case 2 => Right(stored(2))
        case _ => Right(complete)
      }
      val recovered = transport(parts(StorefrontApi.uploadParts(id)), flaky)
        .upload(token, UploadPurpose.Original, file, _ => ())
      val (down, _) = scripted(_ => Left("offline"))
      val failed    = transport(parts(StorefrontApi.uploadParts(id)), down)
        .upload(token, UploadPurpose.Original, file, _ => ())

      assert(recovered == Right(id))
      assert(flakyLog.map(_.url.last).toList == List('0', '1', '1', '2'))
      assert(failed == Left(UploadIssue.Failed))
    }

    "a last part whose answer was lost is sent again and completes with the server's repeated complete receipt" in {
      val (lossy, lossyLog) = scripted {
        case 0 => Right(stored(1))
        case 1 => Right(stored(2))
        case 2 => Left("connection reset after the body was sent")
        case _ => Right(complete)
      }
      val progress = ListBuffer.empty[Long]
      val result   = transport(parts(StorefrontApi.uploadParts(id)), lossy)
        .upload(token, UploadPurpose.Original, file, p => { progress += p.sent.toBytes: Unit })
      val sent     = lossyLog.toList
      val reported = progress.toList

      assert(result == Right(id))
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
      val (refusing, _) = scripted(_ => Right(envelope))
      val refused       = transport(parts(StorefrontApi.uploadParts(id)), refusing)
        .upload(token, UploadPurpose.Original, file, _ => ())
      val (throttled, _) = scripted(_ => Right(HttpTransport.Response(429, "slow down")))
      val limited        = transport(parts(StorefrontApi.uploadParts(id)), throttled)
        .upload(token, UploadPurpose.Original, file, _ => ())

      assert(refused == Left(UploadIssue.UnsupportedFormat(Set(FileFormat.Pdf))))
      assert(limited == Left(UploadIssue.Failed))
    }
  }
