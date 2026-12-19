package mpbuilder.ui.files

import mpbuilder.artwork.*
import mpbuilder.backoffice.BackofficeError
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontError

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
