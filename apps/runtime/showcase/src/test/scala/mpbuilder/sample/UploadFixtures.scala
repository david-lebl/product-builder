package mpbuilder.sample

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.identity.SessionToken
import mpbuilder.shared.*
import mpbuilder.storefront.*

import java.nio.charset.StandardCharsets

/** Real file bytes and the begin → send steps of a staged upload, through either BFF facade. */
object UploadFixtures:

  val pdf: Array[Byte]        = ("%PDF-1.7\n" + "x" * 2000 + "\n%%EOF").getBytes(StandardCharsets.US_ASCII)
  val svgPreview: Array[Byte] =
    """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"/>""".getBytes(StandardCharsets.UTF_8)
  val html: Array[Byte] = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8)

  def sizeOf(bytes: Array[Byte]): ByteSize = ByteSize.fromBytes(bytes.length.toLong)

  /** Sends `bytes` as the consecutive parts `ticket` asks for, through `send`; the upload once the last part
    * completed it.
    */
  def sendParts[E](ticket: UploadTicket, bytes: Array[Byte])(
      send: (PartNumber, ByteStream) => EitherT[IO, E, UploadProgress]
  ): EitherT[IO, E, ReceivedUpload] =
    ticket.target match
      case UploadTarget.ThroughApi(partSize) =>
        val parts = UploadParts(ticket.size, partSize)
        parts.all
          .traverse { part =>
            val offset = parts.offsetOf(part).toInt
            send(part, BlobStorage.streamOf(bytes.slice(offset, offset + partSize.toBytes.toInt)))
          }
          .map(progress => completed(progress.last))
      case UploadTarget.Direct(_) => throw new IllegalStateException("not a through-API upload")

  /** The upload a final part completed. */
  def completed(progress: UploadProgress): ReceivedUpload = progress match
    case UploadProgress.Complete(received) => received
    case other                             => throw new IllegalStateException(s"upload not complete: $other")

  /** Stages `bytes` as the session shopper's upload (begin, then send through the API). */
  def stage(
      sf: StorefrontFacade,
      token: SessionToken,
      bytes: Array[Byte] = pdf,
      purpose: UploadPurpose = UploadPurpose.Original,
      fileName: String = "flyer.pdf"
  ): EitherT[IO, StorefrontError, UploadId] =
    sf.beginUpload(token, purpose, NonEmptyString.unsafe(fileName), sizeOf(bytes))
      .flatMap(ticket => sendParts(ticket, bytes)(sf.receiveUpload(token, ticket.id, _, _)).map(_.id))

  /** A payload claiming a freshly staged PDF of the session shopper. */
  def pdfPayload(
      sf: StorefrontFacade,
      token: SessionToken,
      fileName: String = "flyer.pdf",
      pageCount: Option[Int] = Some(2)
  ): EitherT[IO, StorefrontError, ArtworkUploadPayload] =
    stage(sf, token, fileName = fileName).map(id => ArtworkUploadPayload(FileUpload(id), pageCount = pageCount))

  /** Stages `bytes` as the calling staff member's upload. */
  def stageStaff(
      bo: BackofficeFacade,
      token: SessionToken,
      bytes: Array[Byte] = pdf,
      purpose: UploadPurpose = UploadPurpose.Original,
      fileName: String = "prepress.pdf"
  ): EitherT[IO, BackofficeError, UploadId] =
    bo.beginUpload(token, purpose, NonEmptyString.unsafe(fileName), sizeOf(bytes))
      .flatMap(ticket => sendParts(ticket, bytes)(bo.receiveUpload(token, ticket.id, _, _)).map(_.id))
