package mpbuilder.api

import mpbuilder.shared.ByteSize
import mpbuilder.artwork.*
import mpbuilder.shared.*
import zio.schema.annotation.{caseName, discriminatorName}

import java.time.Instant

/** `POST <bff>/uploads`: announces a file before any byte is sent (`sizeBytes` is exact and checked against the
  * caller's limit up front).
  */
final case class BeginUploadRequest(purpose: UploadPurpose, fileName: NonEmptyString, sizeBytes: ByteSize)

/** `POST <bff>/uploads` answer: where and how the client sends the file's bytes. On the wire a flat object whose
  * `kind` says which transfer to run (`"parts"` / `"single"`), so a client handles a future direct-to-store mode
  * without knowing which store is behind it.
  */
@discriminatorName("kind")
enum UploadInstruction derives CanEqual:
  /** Through the API, in consecutive parts: `PUT {url}{n}` for `n = 0 until ceil(size / partSize)` with `headers`,
    * each body exactly `partSize` bytes of the file starting at `n * partSize` (the last one: the non-empty rest).
    * Each answer is an [[UploadReceipt]]; a failed part may be sent again.
    */
  @caseName("parts")
  case Parts(uploadId: UploadId, url: String, partSize: ByteSize, headers: Map[String, String], expiresAt: Instant)

  /** One request with the whole file as its body: `method url` with `headers` (e.g. a presigned store URL). */
  @caseName("single")
  case Single(uploadId: UploadId, method: TransferMethod, url: String, headers: Map[String, String], expiresAt: Instant)

  def uploadId: UploadId
  def expiresAt: Instant

object UploadInstruction:
  /** Parts sent through the API are raw, untyped octets (the format is detected from the content). */
  val PartHeaders: Map[String, String] = Map("Content-Type" -> MediaType.OctetStream.value)

  /** The instruction for `ticket`; `partsUrl` is the BFF's part URL prefix for an upload id (part number appended). */
  def of(ticket: UploadTicket, partsUrl: UploadId => String): UploadInstruction =
    ticket.target match
      case UploadTarget.ThroughApi(partSize) =>
        Parts(ticket.id, partsUrl(ticket.id), partSize, PartHeaders, ticket.expiresAt)
      case UploadTarget.Direct(request) =>
        Single(ticket.id, request.method, request.url, request.headers, request.expiresAt)

/** `PUT <bff>/uploads/{uploadId}/parts/{part}` answer (`kind`: `"partStored"` / `"complete"`). */
@discriminatorName("kind")
enum UploadReceipt derives CanEqual:
  /** The part was stored; send `nextPart` next. */
  @caseName("partStored")
  case PartStored(uploadId: UploadId, nextPart: PartNumber)

  /** That was the last part: the announced file name and what the server verified about the whole file. */
  @caseName("complete")
  case Complete(
      uploadId: UploadId,
      fileName: NonEmptyString,
      sizeBytes: ByteSize,
      sha256: Sha256Digest,
      format: FileFormat
  )

  /** The facade-level progress this receipt reports (what an HTTP client hands back to its callers). */
  def progress: UploadProgress = this match
    case PartStored(id, next)                         => UploadProgress.PartStored(id, next)
    case Complete(id, fileName, size, sha256, format) =>
      UploadProgress.Complete(ReceivedUpload(id, fileName, VerifiedContent(format, size, sha256)))

object UploadReceipt:
  def of(progress: UploadProgress): UploadReceipt = progress match
    case UploadProgress.PartStored(id, next) => PartStored(id, next)
    case UploadProgress.Complete(received)   =>
      Complete(received.id, received.fileName, received.content.size, received.content.sha256, received.content.format)
