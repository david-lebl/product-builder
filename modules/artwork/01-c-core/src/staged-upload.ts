import {
  absurd,
  BlobKey,
  type ByteSize,
  deepEqual,
  err,
  Instant,
  type NonEmptyString,
  ok,
  type Result,
  type VerifiedContent,
} from '@mpb/shared'
import type { ArtworkError } from './artwork-error.ts'
import {
  type BeginUploadCmd,
  PartNumber,
  StagingArea,
  type UploadId,
  type UploadOwner,
  UploadParts,
  type UploadPurpose,
} from './uploads.ts'

/** How the bytes of a staged upload travel, fixed when it begins. */
export type UploadTransfer =
  /** Through the API, as consecutive [[UploadParts]] (the size is kept, so a later policy change never re-splits an
   * upload in flight).
   */
  | { _tag: 'ThroughApi'; partSize: ByteSize }
  /** Straight to the store with a presigned request; verified when claimed. */
  | { _tag: 'Direct' }

/** Lifecycle of a staged upload's bytes. Every change is a compare-and-set on the repository
 * (`StagedUploadRepository.transition`), so concurrent requests can never overwrite each other's progress:
 * ```
 *  through the API:
 *   Receiving(0) ─part k (k = next, or k = next-1 again)→ Receiving(k+1) ─last part, assembled & verified→ Received
 *        ↑                                                                            │ file refused
 *        └──────────────────────────────── parts discarded ←─────────────────────────┘
 *  direct:
 *   Receiving(0) ─claim: object moved out of the client's reach & verified→ Received
 *
 *  both:
 *   Received ─claim reserves it→ Claiming ─bytes moved, submission recorded→ (record removed)
 *                                   └─ move or recording failed: bytes moved back→ Received
 * ```
 */
export type StagedUploadState =
  /** Parts `0 until next` of a through-API upload are stored. (A direct upload stays at part 0 until it is claimed: its
   * bytes go to the store without the API noticing.)
   */
  | { _tag: 'Receiving'; next: PartNumber }
  /** The whole file is held (at [[StagedUpload.receivedKey]]) and was verified. */
  | { _tag: 'Received'; content: VerifiedContent }
  /** A claim reserved the upload and is moving its verified bytes. Never claimable by another request; purged like any
   * other upload if the claim never finishes.
   */
  | { _tag: 'Claiming'; content: VerifiedContent }

export const StagedUploadState = {
  Receiving: (next: PartNumber): StagedUploadState => ({ _tag: 'Receiving', next }),
  Received: (content: VerifiedContent): StagedUploadState => ({ _tag: 'Received', content }),
  Claiming: (content: VerifiedContent): StagedUploadState => ({ _tag: 'Claiming', content }),
}

/** What receiving one part means for an upload (see [[StagedUpload.acceptPart]]). */
export type PartIntake =
  /** Store the part, which must have exactly `size` bytes; the upload is at `Receiving(next)`. */
  | { _tag: 'Store'; parts: UploadParts; size: ByteSize; next: PartNumber }
  /** The last part sent again after the upload completed (its answer was lost): nothing to store, answer as before. */
  | { _tag: 'Replay'; content: VerifiedContent }

/** A file announced by its owner and waiting to be claimed by an artwork submission. Its bytes live under
 * [[StagedUpload.stagingKey]] (assembled from [[StagedUpload.partKey]]s when sent through the API) until the claim
 * moves them to the artwork's own key.
 */
export type StagedUpload = {
  id: UploadId
  owner: UploadOwner
  purpose: UploadPurpose
  fileName: NonEmptyString
  /** Exact size the owner announced. */
  declaredSize: ByteSize
  transfer: UploadTransfer
  state: StagedUploadState
  createdAt: Instant
  expiresAt: Instant
}

type Check = Result<void, ArtworkError>
/** Someone else's upload is reported as missing, so that its existence is not revealed. */
const checkUsable = (u: StagedUpload, caller: UploadOwner, now: Instant): Check => {
  if (!deepEqual(caller, u.owner)) return err({ _tag: 'UploadNotFound', id: u.id })
  return StagedUpload.isExpired(u, now) ? err({ _tag: 'UploadExpired', id: u.id }) : ok()
}

// Upload ids are validated, so every key built from one is well-formed.
const staging = (id: UploadId, suffix = '') => BlobKey.unsafe(`${StagingArea.Folder}/${id}${suffix}`)

export const StagedUpload = {
  begin: (
    id: UploadId,
    cmd: BeginUploadCmd,
    transfer: UploadTransfer,
    now: Instant,
    expiresAt: Instant,
  ): StagedUpload => ({
    id,
    owner: cmd.owner,
    purpose: cmd.purpose,
    fileName: cmd.fileName,
    declaredSize: cmd.size,
    transfer,
    state: StagedUploadState.Receiving(PartNumber.First),
    createdAt: now,
    expiresAt,
  }),

  isExpired: (u: StagedUpload, now: Instant): boolean => !Instant.isBefore(now, u.expiresAt),

  /** The parts of a through-API upload. */
  parts: (u: StagedUpload): UploadParts | undefined =>
    u.transfer._tag === 'ThroughApi' ? UploadParts.make(u.declaredSize, u.transfer.partSize) : undefined,

  /** Whether `sender` may send `part` now, and what to do with it. */
  acceptPart: (
    u: StagedUpload,
    sender: UploadOwner,
    part: PartNumber,
    now: Instant,
  ): Result<PartIntake, ArtworkError> => {
    const usable = checkUsable(u, sender, now)
    if (!usable.ok) return usable
    const parts = StagedUpload.parts(u)
    if (!parts) return err({ _tag: 'UploadTransferMismatch', id: u.id })
    if (u.state._tag === 'Receiving') {
      const { next } = u.state
      const size = UploadParts.sizeOf(parts, part)
      return size !== undefined && (part === next || PartNumber.next(part) === next)
        ? ok({ _tag: 'Store', parts, size, next })
        : err(StagedUpload.conflict(u, part))
    }
    return u.state._tag === 'Received' && UploadParts.isLast(parts, part)
      ? ok({ _tag: 'Replay', content: u.state.content })
      : err(StagedUpload.conflict(u, part))
  },

  /** Why `part` does not fit the upload's current state. */
  conflict: (u: StagedUpload, part: PartNumber): ArtworkError => {
    switch (u.state._tag) {
      case 'Receiving':
        return { _tag: 'UnexpectedPart', id: u.id, part, expected: u.state.next }
      case 'Received':
      case 'Claiming':
        return { _tag: 'UploadAlreadyReceived', id: u.id }
      default:
        return absurd(u.state)
    }
  },

  /** Whether `claimant` may claim this upload as a `purpose` file now. */
  checkClaim: (u: StagedUpload, claimant: UploadOwner, purpose: UploadPurpose, now: Instant): Check => {
    const usable = checkUsable(u, claimant, now)
    if (!usable.ok) return usable
    return u.purpose === purpose ? ok() : err({ _tag: 'UploadPurposeMismatch', id: u.id, expected: purpose })
  },

  /** Where the whole file is kept: `staging/<uploadId>` — assembled there from the parts of a through-API upload, or
   * written there by the client of a direct upload.
   */
  stagingKey: (id: UploadId): BlobKey => staging(id),

  /** Where the bytes of a direct upload are verified and kept once claimed: `staging/<uploadId>.claimed`. No presigned
   * request ever names it, so the client cannot change what was verified before it is promoted.
   */
  quarantineKey: (id: UploadId): BlobKey => staging(id, '.claimed'),

  /** Where a part waits for the others: `staging/<uploadId>.part<n>` — a sibling of the file's key rather than a child,
   * which a filesystem store could not hold next to the file itself.
   */
  partKey: (id: UploadId, part: PartNumber): BlobKey => staging(id, `.part${part}`),

  /** Where the verified bytes of a `Received` upload are. */
  receivedKey: (u: StagedUpload): BlobKey =>
    u.transfer._tag === 'Direct' ? StagedUpload.quarantineKey(u.id) : StagedUpload.stagingKey(u.id),

  /** Every key that may hold bytes of the upload, whatever its state (deleting a missing object is a no-op). */
  allKeys: (u: StagedUpload): BlobKey[] => {
    const parts = StagedUpload.parts(u)
    return [
      StagedUpload.stagingKey(u.id),
      StagedUpload.quarantineKey(u.id),
      ...(parts ? UploadParts.all(parts).map(p => StagedUpload.partKey(u.id, p)) : []),
    ]
  },
}
