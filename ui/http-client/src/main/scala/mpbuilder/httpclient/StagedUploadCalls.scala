package mpbuilder.httpclient

import kyo.*
import mpbuilder.api.UploadInstruction
import mpbuilder.artwork.*
import mpbuilder.shared.*

/** The staged-upload wire mapping shared by the HTTP facades (`beginUpload` / `receiveUpload`). */
private[httpclient] object StagedUploadCalls:

  /** The ticket an [[UploadInstruction]] stands for (the inverse of `UploadInstruction.of`): `Parts` travel through
    * the API (the facade knows its part URLs), `Single` is a direct request to the store.
    */
  def ticketOf(instruction: UploadInstruction, size: ByteSize): UploadTicket =
    instruction match
      case UploadInstruction.Parts(id, _, partSize, _, expiresAt) =>
        UploadTicket(id, UploadTarget.ThroughApi(partSize), size, expiresAt)
      case UploadInstruction.Single(id, method, url, headers, expiresAt) =>
        UploadTicket(id, UploadTarget.Direct(PresignedRequest(method, url, headers, expiresAt)), size, expiresAt)

  /** The bytes of one part, collected to be sent as one binary body (a part is bounded by the upload's part size). */
  def collectPart(body: ByteStream)(using Frame): Span[Byte] < (Async & Abort[ArtworkError]) =
    BlobStorage
      .collect(body)
      .map(Span.fromUnsafe)
      .mapAbort {
        case BlobError.Rejected(reason) => ArtworkError.FileRejected(reason)
        case other                      => ArtworkError.StorageUnavailable(other.message)
      }
