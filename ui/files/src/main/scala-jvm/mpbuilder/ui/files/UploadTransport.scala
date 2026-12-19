package mpbuilder.ui.files

import mpbuilder.artwork.*
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.identity.SessionToken
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade

/** Sends one picked file to a BFF as a staged upload and returns its [[UploadId]] once the server has received and
  * verified the whole file (to be claimed with an artwork command).
  *
  * The transport decides how bytes travel, following the server's [[UploadTicket]]: through the API in
  * [[UploadParts]], or (a transport able to) straight to the store with a presigned request.
  *
  * Implementations: [[UploadTransport.inProcess]] (in-process tests — calls the facade directly);
  * the HTTP transport (`ui/http-client`).
  */
trait UploadTransport:
  def upload(
      token: SessionToken,
      purpose: UploadPurpose,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit
  ): Either[UploadIssue, UploadId]

object UploadTransport:

  /** Begins an upload of `size` bytes named `fileName` (a BFF's `beginUpload`, errors translated). */
  type Begin = (SessionToken, UploadPurpose, NonEmptyString, ByteSize) => Either[UploadIssue, UploadTicket]

  /** Sends one part of an upload (a BFF's `receiveUpload`, errors translated). */
  type Receive = (SessionToken, UploadId, PartNumber, ByteStream) => Either[UploadIssue, UploadProgress]

  /** Calls a facade in the same process: [[UploadTarget.ThroughApi]] parts are sliced from the file with `slicer`
    * and handed over one at a time (progress is reported per part); a [[UploadTarget.Direct]] ticket fails with
    * [[UploadIssue.TransferUnsupported]] — only a networked transport can send to a presigned URL.
    */
  def inProcess(begin: Begin, receive: Receive, slicer: FileSlicer): UploadTransport =
    new UploadTransport:
      def upload(
          token: SessionToken,
          purpose: UploadPurpose,
          file: BrowserPickedFile,
          onProgress: TransferProgress => Unit
      ): Either[UploadIssue, UploadId] =
        begin(token, purpose, file.uploadName, file.size).flatMap { ticket =>
          ticket.target match
            case UploadTarget.ThroughApi(partSize) =>
              sendParts(token, ticket.id, UploadParts(ticket.size, partSize), file.source, onProgress)
            case UploadTarget.Direct(_) => Left(UploadIssue.TransferUnsupported)
        }

      private def sendParts(
          token: SessionToken,
          id: UploadId,
          parts: UploadParts,
          source: UploadSource,
          onProgress: TransferProgress => Unit
      ): Either[UploadIssue, UploadId] =
        @scala.annotation.tailrec
        def send(part: PartNumber): Either[UploadIssue, UploadId] =
          parts.sizeOf(part) match
            case None       => Left(UploadIssue.Empty)
            case Some(size) =>
              val offset = parts.offsetOf(part)
              val step   = for
                bytes    <- slicer.slice(source, offset, size.toBytes.toInt)
                progress <- receive(token, id, part, BlobStorage.streamOf(bytes))
              yield progress
              step match
                case Left(err)                                 => Left(err)
                case Right(UploadProgress.PartStored(_, next)) =>
                  onProgress(TransferProgress(ByteSize.fromBytes(offset + size.toBytes), parts.total))
                  send(next)
                case Right(UploadProgress.Complete(received)) =>
                  onProgress(TransferProgress(ByteSize.fromBytes(offset + size.toBytes), parts.total))
                  Right(received.id)
        onProgress(TransferProgress(ByteSize.fromBytes(0L), parts.total))
        send(PartNumber.First)

  /** The in-process transport of the storefront facade (shopper-owned uploads). */
  def ofStorefront(facade: StorefrontFacade, slicer: FileSlicer): UploadTransport =
    inProcess(
      (token, purpose, name, size) =>
        facade.beginUpload(token, purpose, name, size).left.map(UploadIssue.fromStorefront),
      (token, id, part, body) => facade.receiveUpload(token, id, part, body).left.map(UploadIssue.fromStorefront),
      slicer
    )

  /** The in-process transport of the backoffice facade (staff-owned uploads with staff file limits). */
  def ofBackoffice(facade: BackofficeFacade, slicer: FileSlicer): UploadTransport =
    inProcess(
      (token, purpose, name, size) =>
        facade.beginUpload(token, purpose, name, size).left.map(UploadIssue.fromBackoffice),
      (token, id, part, body) => facade.receiveUpload(token, id, part, body).left.map(UploadIssue.fromBackoffice),
      slicer
    )
