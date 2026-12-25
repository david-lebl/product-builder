import { ArtworkId, absurd, ByteSize, ContentRejection, type Instant, Shopper, tagged, variant } from '@mpb/shared'
import { z } from 'zod'
import { ArtworkOwner, ArtworkStatus } from './artwork.ts'
import { PartNumber, UploadId, UploadPurpose } from './uploads.ts'

const artworkError = tagged(
  variant('NotFound', { id: ArtworkId }),
  variant('InvalidVersionIndex', { versionIndex: z.int() }),
  variant('CannotApproveFailedPreflight', { id: ArtworkId }),
  variant('AlreadyFinalized', { id: ArtworkId, status: ArtworkStatus }),
  variant('CannotDeleteNonDraft', { id: ArtworkId, owner: ArtworkOwner }),
  variant('TooManyRevisions', { id: ArtworkId, max: z.int() }),
  variant('NotADraft', { id: ArtworkId, owner: ArtworkOwner }),
  /** The bytes break the storage policy (empty, too large, size mismatch, format, unsafe content). */
  variant('FileRejected', { reason: ContentRejection }),
  /** The announced size is over the uploader's limit (refused before any byte is sent). */
  variant('FileTooLarge', { size: ByteSize, max: ByteSize }),
  /** No such upload — also when the caller does not own it, so that its existence is not revealed. */
  variant('UploadNotFound', { id: UploadId }),
  variant('UploadExpired', { id: UploadId }),
  /** The upload's bytes have not arrived (yet). */
  variant('UploadNotReceived', { id: UploadId }),
  variant('UploadAlreadyReceived', { id: UploadId }),
  /** A part was sent through the API for an upload whose bytes go straight to the store. */
  variant('UploadTransferMismatch', { id: UploadId }),
  /** The owner already has the maximum number of open (unclaimed, unexpired) uploads. */
  variant('TooManyOpenUploads', { max: z.int() }),
  /** Parts are accepted in order: `expected` next, or a retry of the one before it. */
  variant('UnexpectedPart', { id: UploadId, part: PartNumber, expected: PartNumber }),
  /** The upload was announced for another purpose (e.g. an original sent as preview). */
  variant('UploadPurposeMismatch', { id: UploadId, expected: UploadPurpose }),
  /** The blob store failed (not the client's fault; retrying may help). */
  variant('StorageUnavailable', { detail: z.string() }),
)
export type ArtworkError = z.infer<typeof artworkError>

// Error texts name the state in the `Case(field,field)` form every stack of the platform uses.
const showInstant = (i: Instant) => i.replace('.000Z', 'Z')
const showShopper = (s: Shopper) => `${s._tag}(${Shopper.ref(s)})`
const showOwner = (o: ArtworkOwner) =>
  o._tag === 'Draft' ? `Draft(${showShopper(o.shopper)})` : `OrderLineRef(${o.orderId},${o.lineIndex})`
const showStatus = (s: ArtworkStatus): string => {
  switch (s._tag) {
    case 'OperatorApproved':
      return `OperatorApproved(${s.approvedBy},${showInstant(s.approvedAt)})`
    case 'ChangesRequested':
      return `ChangesRequested(${s.notes})`
    case 'Rejected':
      return `Rejected(${s.reason})`
    default:
      return s._tag
  }
}

export const ArtworkError = Object.assign(artworkError, {
  message: (e: ArtworkError): string => {
    switch (e._tag) {
      case 'NotFound':
        return `Artwork '${e.id}' not found`
      case 'InvalidVersionIndex':
        return `Artwork version index must be >= 1, got ${e.versionIndex}`
      case 'CannotApproveFailedPreflight':
        return `Artwork '${e.id}' has failed preflight checks and cannot be approved without override`
      case 'AlreadyFinalized':
        return `Artwork '${e.id}' is already finalized in status ${showStatus(e.status)}`
      case 'CannotDeleteNonDraft':
        return `Artwork '${e.id}' belongs to ${showOwner(e.owner)} and cannot be deleted as a draft`
      case 'TooManyRevisions':
        return `Artwork '${e.id}' already has the maximum of ${e.max} revisions`
      case 'NotADraft':
        return `Artwork '${e.id}' is no longer a draft (owner: ${showOwner(e.owner)})`
      case 'FileRejected':
        return ContentRejection.message(e.reason)
      case 'FileTooLarge':
        return `The file is ${ByteSize.show(e.size)}, more than the maximum of ${ByteSize.show(e.max)}`
      case 'UploadNotFound':
        return `Upload '${e.id}' not found`
      case 'UploadExpired':
        return `Upload '${e.id}' has expired; please upload the file again`
      case 'UploadNotReceived':
        return `The file of upload '${e.id}' has not been received`
      case 'UploadAlreadyReceived':
        return `The file of upload '${e.id}' was already received`
      case 'UploadTransferMismatch':
        return `Upload '${e.id}' is sent straight to the file store, not through the API`
      case 'TooManyOpenUploads':
        return `Too many uploads in progress (at most ${e.max}); finish or wait for some of them first`
      case 'UnexpectedPart':
        return `Upload '${e.id}' expects part ${e.expected} next, not part ${e.part}`
      case 'UploadPurposeMismatch':
        return `Upload '${e.id}' is not a ${e.expected.toLowerCase()} file`
      case 'StorageUnavailable':
        return `File storage is unavailable: ${e.detail}`
      default:
        return absurd(e)
    }
  },
})
