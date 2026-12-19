package mpbuilder.ui.files

import mpbuilder.artwork.*
import mpbuilder.identity.SessionToken
import mpbuilder.shared.*

import scala.concurrent.{ExecutionContext, Future}

/** Sends one picked file to a BFF as a staged upload and returns its [[UploadId]] once the server has received and
  * verified the whole file (to be claimed with an artwork command).
  *
  * The transport decides how bytes travel, following the server's [[UploadTicket]]: through the API in
  * [[UploadParts]], or (a transport able to) straight to the store with a presigned request.
  *
  * Implementations: [[UploadTransport.inProcess]] (static demo, tests — calls the client in the same process);
  * the HTTP transport (`ui/http-client`) with byte-level progress.
  */
trait UploadTransport:
  def upload(
      token: SessionToken,
      purpose: UploadPurpose,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit
  ): Future[Either[UploadIssue, UploadId]]

object UploadTransport:

  /** Begins an upload of `size` bytes named `fileName` (a BFF's `beginUpload`, errors translated). */
  type Begin = (SessionToken, UploadPurpose, NonEmptyString, ByteSize) => Future[Either[UploadIssue, UploadTicket]]

  /** Sends one part of an upload (a BFF's `receiveUpload`, errors translated). */
  type Receive = (SessionToken, UploadId, PartNumber, ByteStream) => Future[Either[UploadIssue, UploadProgress]]

  /** Calls a client in the same process: [[UploadTarget.ThroughApi]] parts are sliced from the file with `slicer`
    * and handed over one at a time (progress is reported per part); a [[UploadTarget.Direct]] ticket fails with
    * [[UploadIssue.TransferUnsupported]] — only a networked transport can send to a presigned URL.
    */
  def inProcess(begin: Begin, receive: Receive, slicer: FileSlicer)(using ExecutionContext): UploadTransport =
    new UploadTransport:
      def upload(
          token: SessionToken,
          purpose: UploadPurpose,
          file: BrowserPickedFile,
          onProgress: TransferProgress => Unit
      ): Future[Either[UploadIssue, UploadId]] =
        begin(token, purpose, file.uploadName, file.size).flatMap {
          case Left(err)     => Future.successful(Left(err))
          case Right(ticket) =>
            ticket.target match
              case UploadTarget.ThroughApi(partSize) =>
                sendParts(token, ticket.id, UploadParts(ticket.size, partSize), file.source, onProgress)
              case UploadTarget.Direct(_) => Future.successful(Left(UploadIssue.TransferUnsupported))
        }

      private def sendParts(
          token: SessionToken,
          id: UploadId,
          parts: UploadParts,
          source: UploadSource,
          onProgress: TransferProgress => Unit
      ): Future[Either[UploadIssue, UploadId]] =
        def send(part: PartNumber): Future[Either[UploadIssue, UploadId]] =
          parts.sizeOf(part) match
            case None       => Future.successful(Left(UploadIssue.Empty))
            case Some(size) =>
              val offset = parts.offsetOf(part)
              slicer.slice(source, offset, size.toBytes.toInt).flatMap {
                case Left(err)    => Future.successful(Left(err))
                case Right(bytes) =>
                  receive(token, id, part, BlobStorage.streamOf(bytes)).flatMap {
                    case Left(err)                                 => Future.successful(Left(err))
                    case Right(UploadProgress.PartStored(_, next)) =>
                      onProgress(TransferProgress(ByteSize.fromBytes(offset + size.toBytes), parts.total))
                      send(next)
                    case Right(UploadProgress.Complete(received)) =>
                      onProgress(TransferProgress(ByteSize.fromBytes(offset + size.toBytes), parts.total))
                      Future.successful(Right(received.id))
                  }
              }
        onProgress(TransferProgress(ByteSize.fromBytes(0L), parts.total))
        send(PartNumber.First)

  /** The in-process transport of the storefront client (shopper-owned uploads). */
  def ofStorefront(client: StorefrontClient, slicer: FileSlicer)(using ExecutionContext): UploadTransport =
    inProcess(
      (token, purpose, name, size) =>
        client.beginUpload(token, purpose, name, size).map(_.left.map(UploadIssue.fromStorefront)),
      (token, id, part, body) => client.receiveUpload(token, id, part, body).map(_.left.map(UploadIssue.fromStorefront)),
      slicer
    )

  /** The in-process transport of the backoffice client (staff-owned uploads with staff file limits). */
  def ofBackoffice(client: BackofficeClient, slicer: FileSlicer)(using ExecutionContext): UploadTransport =
    inProcess(
      (token, purpose, name, size) =>
        client.beginUpload(token, purpose, name, size).map(_.left.map(UploadIssue.fromBackoffice)),
      (token, id, part, body) => client.receiveUpload(token, id, part, body).map(_.left.map(UploadIssue.fromBackoffice)),
      slicer
    )
