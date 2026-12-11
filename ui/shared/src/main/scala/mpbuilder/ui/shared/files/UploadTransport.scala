package mpbuilder.ui.shared.files

import kyo.*
import mpbuilder.ui.shared.Cats
import mpbuilder.ui.shared.KyoOps.*
import mpbuilder.artwork.*
import mpbuilder.identity.SessionToken
import mpbuilder.shared.*
import mpbuilder.shared.ByteSize
import mpbuilder.backoffice.{BackofficeError, BackofficeFacade}
import mpbuilder.storefront.{StorefrontError, StorefrontFacade}

/** Why an upload (or claiming its file) failed, as the UI explains it: every case has its own translated message,
  * so no server text (English, with internal ids) ever reaches the user.
  */
enum UploadIssue derives CanEqual:
  case Empty
  case UnsupportedFormat(allowed: Set[FileFormat])
  case TooLarge(max: ByteSize)

  /** The file contains active content (e.g. script in an SVG). */
  case Unsafe

  /** The staged upload expired before it was claimed. */
  case Expired

  /** The browser could not read the picked file (moved, deleted, permission revoked). */
  case Unreadable

  /** The server asked for a transfer this client cannot perform (e.g. a direct-to-store URL in-process). */
  case TransferUnsupported

  /** The staged upload no longer exists (purged, already attached elsewhere, or not this user's). */
  case UploadGone

  /** The transfer got out of step with the server (a part out of order, sent twice, or of the wrong size, or the
    * file was not fully received); picking the file again starts over.
    */
  case Interrupted

  /** The upload was announced for another use (e.g. a print file attached as a preview). */
  case WrongPurpose

  /** The user has too many uploads in progress. */
  case TooManyUploads(max: Int)

  /** The artwork already holds the maximum number of revisions. */
  case TooManyRevisions(max: Int)

  /** The artwork or order no longer accepts files (approved, in production, no longer a draft). */
  case Locked

  /** No (suitable) session: the user must sign in again (or with another kind of account). */
  case SignInRequired

  /** The signed-in user may not attach files here. */
  case NotAllowed

  /** The server refused to attach the file for another business reason. */
  case Refused

  /** Anything else (storage outage, network, throttling); retrying later may help. */
  case Failed

object UploadIssue:

  /** The issue behind an artwork-context error. */
  def fromArtwork(error: ArtworkError): UploadIssue = error match
    case ArtworkError.FileRejected(rejection) =>
      rejection match
        case ContentRejection.Empty                         => Empty
        case ContentRejection.TooLarge(max)                 => TooLarge(max)
        case ContentRejection.UnsupportedFormat(_, allowed) => UnsupportedFormat(allowed)
        case ContentRejection.UnsafeContent(_)              => Unsafe
        case ContentRejection.SizeMismatch(_, _)            => Interrupted
    case ArtworkError.FileTooLarge(_, max) => TooLarge(max)
    case ArtworkError.UploadExpired(_)     => Expired
    case ArtworkError.UploadNotFound(_)    => UploadGone
    case ArtworkError.UploadNotReceived(_) | ArtworkError.UploadAlreadyReceived(_) |
        ArtworkError.UnexpectedPart(_, _, _) =>
      Interrupted
    case ArtworkError.UploadTransferMismatch(_)   => TransferUnsupported
    case ArtworkError.UploadPurposeMismatch(_, _) => WrongPurpose
    case ArtworkError.TooManyOpenUploads(max)     => TooManyUploads(max)
    case ArtworkError.TooManyRevisions(_, max)    => TooManyRevisions(max)
    case ArtworkError.AlreadyFinalized(_, _) | ArtworkError.NotADraft(_, _) | ArtworkError.CannotDeleteNonDraft(_, _) =>
      Locked
    case ArtworkError.NotFound(_) | ArtworkError.InvalidVersionIndex(_) |
        ArtworkError.CannotApproveFailedPreflight(_) =>
      Refused
    case ArtworkError.StorageUnavailable(_) => Failed

  def fromStorefront(error: StorefrontError): UploadIssue = error match
    case StorefrontError.ArtworkFailure(artwork) => fromArtwork(artwork)
    case StorefrontError.IdentityFailure(_) | StorefrontError.NotACustomerSession |
        StorefrontError.NotAShopperSession =>
      SignInRequired
    case StorefrontError.OrderNotOwned(_) | StorefrontError.DraftArtworkNotOwned(_) => NotAllowed
    case StorefrontError.OrderAlreadyAcceptedForArtwork(_, _)                       => Locked
    case _                                                                          => Refused

  def fromBackoffice(error: BackofficeError): UploadIssue = error match
    case BackofficeError.ArtworkFailure(artwork) => fromArtwork(artwork)
    case BackofficeError.Unauthenticated(_) | BackofficeError.IdentityFailure(_) |
        BackofficeError.NotAnEmployeeSession =>
      SignInRequired
    case BackofficeError.Forbidden(_, _) => NotAllowed
    case _                               => Refused

/** How many of an upload's `total` bytes have been sent. */
final case class TransferProgress(sent: ByteSize, total: ByteSize) derives CanEqual:
  /** Whole percent sent, `0..100`. */
  def percent: Int =
    if total.toBytes <= 0 then 0 else ((sent.toBytes.toDouble / total.toBytes.toDouble) * 100).toInt.max(0).min(100)

  /** Every byte is out (the server is now verifying). */
  def isComplete: Boolean = total.toBytes > 0 && sent.toBytes >= total.toBytes

/** Sends one picked file to a BFF as a staged upload and returns its [[UploadId]] once the server has received and
  * verified the whole file (to be claimed with an artwork command).
  *
  * The transport decides how bytes travel, following the server's [[UploadTicket]]: through the API in
  * [[UploadParts]], or (a transport able to) straight to the store with a presigned request. Interrupting the
  * calling fiber stops sending.
  *
  * Implementations: [[UploadTransport.inProcess]] (static demo, tests — calls the facade in the same process);
  * the HTTP transport (`ui/http-client`) with byte-level progress.
  */
trait UploadTransport:
  def upload(
      token: SessionToken,
      purpose: UploadPurpose,
      file: BrowserPickedFile,
      onProgress: TransferProgress => Unit < Sync
  )(using Frame): UploadId < (Async & Abort[UploadIssue])

object UploadTransport:

  /** Begins an upload of `size` bytes named `fileName` (a BFF's `beginUpload`, errors translated). */
  type Begin = (SessionToken, UploadPurpose, NonEmptyString, ByteSize) => UploadTicket < (Async & Abort[UploadIssue])

  /** Sends one part of an upload (a BFF's `receiveUpload`, errors translated). */
  type Receive = (SessionToken, UploadId, PartNumber, ByteStream) => UploadProgress < (Async & Abort[UploadIssue])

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
          onProgress: TransferProgress => Unit < Sync
      )(using Frame): UploadId < (Async & Abort[UploadIssue]) =
        begin(token, purpose, file.uploadName, file.size).map { ticket =>
          ticket.target match
            case UploadTarget.ThroughApi(partSize) =>
              sendParts(token, ticket.id, UploadParts(ticket.size, partSize), file.source, onProgress)
            case UploadTarget.Direct(_) => Abort.fail(UploadIssue.TransferUnsupported)
        }

      private def sendParts(
          token: SessionToken,
          id: UploadId,
          parts: UploadParts,
          source: UploadSource,
          onProgress: TransferProgress => Unit < Sync
      )(using Frame): UploadId < (Async & Abort[UploadIssue]) =
        def send(part: PartNumber): UploadId < (Async & Abort[UploadIssue]) =
          parts.sizeOf(part) match
            case None       => Abort.fail(UploadIssue.Empty)
            case Some(size) =>
              val offset = parts.offsetOf(part)
              for
                bytes    <- slicer.slice(source, offset, size.toBytes.toInt)
                progress <- receive(token, id, part, BlobStorage.streamOf(bytes.toArray))
                _        <- onProgress(TransferProgress(ByteSize.fromBytes(offset + size.toBytes), parts.total))
                done     <- progress match
                  case UploadProgress.PartStored(_, next) => send(next)
                  case UploadProgress.Complete(received)  => Kyo.lift(received.id)
              yield done
        onProgress(TransferProgress(ByteSize.fromBytes(0L), parts.total)).andThen(send(PartNumber.First))

  /** The in-process transport of the storefront facade (shopper-owned uploads). */
  def ofStorefront(facade: StorefrontFacade, slicer: FileSlicer): UploadTransport =
    inProcess(
      (token, purpose, name, size) =>
        Cats.get(facade.beginUpload(token, purpose, name, size).leftMap(UploadIssue.fromStorefront)),
      (token, id, part, body) =>
        Cats.get(facade.receiveUpload(token, id, part, body).leftMap(UploadIssue.fromStorefront)),
      slicer
    )

  /** The in-process transport of the backoffice facade (staff-owned uploads with staff file limits). */
  def ofBackoffice(facade: BackofficeFacade, slicer: FileSlicer): UploadTransport =
    inProcess(
      (token, purpose, name, size) =>
        Cats.get(facade.beginUpload(token, purpose, name, size).leftMap(UploadIssue.fromBackoffice)),
      (token, id, part, body) =>
        Cats.get(facade.receiveUpload(token, id, part, body).leftMap(UploadIssue.fromBackoffice)),
      slicer
    )
