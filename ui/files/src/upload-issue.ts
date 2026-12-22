import type { ArtworkError } from '@mpb/artwork-core'
import type { BackofficeError } from '@mpb/backoffice-api'
import { absurd, type ByteSize, type ContentRejection, type FileFormat } from '@mpb/shared'
import type { StorefrontError } from '@mpb/storefront-api'

/** Why an upload (or claiming its file) failed, as the UI explains it: every case has its own translated message, so no
 * server text (English, with internal ids) ever reaches the user.
 */
export type UploadIssue =
  | { _tag: 'Empty' }
  | { _tag: 'UnsupportedFormat'; allowed: readonly FileFormat[] }
  | { _tag: 'TooLarge'; max: ByteSize }
  /** The file contains active content (e.g. script in an SVG). */
  | { _tag: 'Unsafe' }
  /** The staged upload expired before it was claimed. */
  | { _tag: 'Expired' }
  /** The browser could not read the picked file (moved, deleted, permission revoked). */
  | { _tag: 'Unreadable' }
  /** The server asked for a transfer this client cannot perform (e.g. a direct-to-store URL in-process). */
  | { _tag: 'TransferUnsupported' }
  /** The staged upload no longer exists (purged, already attached elsewhere, or not this user's). */
  | { _tag: 'UploadGone' }
  /** The transfer got out of step with the server (a part out of order, sent twice, or of the wrong size, or the file
   * was not fully received); picking the file again starts over.
   */
  | { _tag: 'Interrupted' }
  /** The upload was announced for another use (e.g. a print file attached as a preview). */
  | { _tag: 'WrongPurpose' }
  /** The user has too many uploads in progress. */
  | { _tag: 'TooManyUploads'; max: number }
  /** The artwork already holds the maximum number of revisions. */
  | { _tag: 'TooManyRevisions'; max: number }
  /** The artwork or order no longer accepts files (approved, in production, no longer a draft). */
  | { _tag: 'Locked' }
  /** No (suitable) session: the user must sign in again (or with another kind of account). */
  | { _tag: 'SignInRequired' }
  /** The signed-in user may not attach files here. */
  | { _tag: 'NotAllowed' }
  /** The server refused to attach the file for another business reason. */
  | { _tag: 'Refused' }
  /** Anything else (storage outage, network, throttling); retrying later may help. */
  | { _tag: 'Failed' }

function fromRejection(r: ContentRejection): UploadIssue {
  switch (r._tag) {
    case 'Empty':
      return { _tag: 'Empty' }
    case 'TooLarge':
      return { _tag: 'TooLarge', max: r.max }
    case 'UnsupportedFormat':
      return { _tag: 'UnsupportedFormat', allowed: r.allowed }
    case 'UnsafeContent':
      return { _tag: 'Unsafe' }
    case 'SizeMismatch':
      return { _tag: 'Interrupted' }
    default:
      return absurd(r)
  }
}

/** The issue behind an artwork-context error. */
function fromArtwork(e: ArtworkError): UploadIssue {
  switch (e._tag) {
    case 'FileRejected':
      return fromRejection(e.reason)
    case 'FileTooLarge':
      return { _tag: 'TooLarge', max: e.max }
    case 'UploadExpired':
      return { _tag: 'Expired' }
    case 'UploadNotFound':
      return { _tag: 'UploadGone' }
    case 'UploadNotReceived':
    case 'UploadAlreadyReceived':
    case 'UnexpectedPart':
      return { _tag: 'Interrupted' }
    case 'UploadTransferMismatch':
      return { _tag: 'TransferUnsupported' }
    case 'UploadPurposeMismatch':
      return { _tag: 'WrongPurpose' }
    case 'TooManyOpenUploads':
      return { _tag: 'TooManyUploads', max: e.max }
    case 'TooManyRevisions':
      return { _tag: 'TooManyRevisions', max: e.max }
    case 'AlreadyFinalized':
    case 'NotADraft':
    case 'CannotDeleteNonDraft':
      return { _tag: 'Locked' }
    case 'NotFound':
    case 'InvalidVersionIndex':
    case 'CannotApproveFailedPreflight':
      return { _tag: 'Refused' }
    case 'StorageUnavailable':
      return { _tag: 'Failed' }
    default:
      return absurd(e)
  }
}

export const UploadIssue = {
  fromArtwork,
  fromStorefront: (e: StorefrontError): UploadIssue => {
    switch (e._tag) {
      case 'ArtworkFailure':
        return fromArtwork(e.error)
      case 'IdentityFailure':
      case 'NotACustomerSession':
      case 'NotAShopperSession':
        return { _tag: 'SignInRequired' }
      case 'OrderNotOwned':
      case 'DraftArtworkNotOwned':
        return { _tag: 'NotAllowed' }
      case 'OrderAlreadyAcceptedForArtwork':
        return { _tag: 'Locked' }
      default:
        return { _tag: 'Refused' }
    }
  },
  fromBackoffice: (e: BackofficeError): UploadIssue => {
    switch (e._tag) {
      case 'ArtworkFailure':
        return fromArtwork(e.error)
      case 'Unauthenticated':
      case 'IdentityFailure':
      case 'NotAnEmployeeSession':
        return { _tag: 'SignInRequired' }
      case 'Forbidden':
        return { _tag: 'NotAllowed' }
      default:
        return { _tag: 'Refused' }
    }
  },
}
