import type {
  ArtworkId,
  AsyncResult,
  BlobKey,
  ByteStream,
  Case,
  DesignSnapshotId,
  EmployeeId,
  NonEmptyString,
  Result,
  Sha256Digest,
  Shopper,
} from '@mpb/shared'
import type { ArtworkOwner, ArtworkSubmissionView, PreflightRequirement, StoredFile } from './artwork.ts'
import type { ArtworkError } from './artwork-error.ts'
import type {
  BeginUploadCmd,
  PartNumber,
  UploadArtworkCmd,
  UploadId,
  UploadOwner,
  UploadProgress,
  UploadRevisionCmd,
  UploadTicket,
} from './uploads.ts'

/** The artwork module's inbound port.
 *
 * Files arrive in two steps, independent of where the bytes travel: `beginUpload` stages an upload and says where to
 * send its bytes; `upload` / `uploadRevision` then claim the staged uploads, which moves the verified bytes to the
 * artwork's own keys. Unclaimed uploads expire (`purgeExpiredUploads`).
 */
export type ArtworkService = {
  /** Stages an upload of `cmd.size` bytes (checked against the uploader's limit for its purpose); refused with
   * `TooManyOpenUploads` while the owner has the policy's maximum of open uploads.
   */
  beginUpload(cmd: BeginUploadCmd): AsyncResult<UploadTicket, ArtworkError>

  /** Receives `part` of a `ThroughApi` upload owned by `owner`. Parts arrive in order — the next one, or again the
   * previous one (a retry) — and must have exactly their expected size; the first one must already be of an allowed
   * format. The last part completes the upload: the parts are assembled and the whole file is verified on its way into
   * storage. A refused part is never kept and may be sent again; a refused file discards every part, and the upload
   * starts over from part 0. Sending the last part again once the upload is complete (its answer was lost) answers
   * `Complete` again without storing anything. A request that loses a race with a concurrent one for the same upload
   * fails with a conflict (`UnexpectedPart` / `UploadAlreadyReceived`).
   */
  receiveUpload(
    id: UploadId,
    owner: UploadOwner,
    part: PartNumber,
    body: ByteStream,
  ): AsyncResult<UploadProgress, ArtworkError>

  /** Deletes expired staged uploads and every key that may hold their bytes (best effort), whatever their state.
   * Returns how many were purged. (For object stores, a lifecycle rule deleting old `staging/` objects catches whatever
   * a failed delete leaves behind.)
   */
  purgeExpiredUploads(): Promise<number>

  /** Claims `cmd.file`'s staged uploads and records the submission. A refused upload leaves no files behind. */
  upload(cmd: UploadArtworkCmd): AsyncResult<ArtworkSubmissionView, ArtworkError>
  /** Like `upload` for a new revision; one over the uploader's cap is refused before anything is claimed. */
  uploadRevision(cmd: UploadRevisionCmd): AsyncResult<ArtworkSubmissionView, ArtworkError>

  runPreflight(
    artworkId: ArtworkId,
    requirement: PreflightRequirement,
  ): AsyncResult<ArtworkSubmissionView, ArtworkError>
  approve(
    artworkId: ArtworkId,
    operatorId: EmployeeId,
    overrideWarningsOrFailures?: boolean,
  ): AsyncResult<ArtworkSubmissionView, ArtworkError>
  requestChanges(artworkId: ArtworkId, notes: NonEmptyString): AsyncResult<ArtworkSubmissionView, ArtworkError>
  reject(
    artworkId: ArtworkId,
    operatorId: EmployeeId,
    reason: NonEmptyString,
  ): AsyncResult<ArtworkSubmissionView, ArtworkError>

  /** Claims a draft for a new owner (checkout). Fails with `NotADraft` when the artwork is no longer a draft. */
  reassignOwner(artworkId: ArtworkId, newOwner: ArtworkOwner): AsyncResult<ArtworkSubmissionView, ArtworkError>
  /** Copies a draft's latest revision (stored files included) into a new draft `newId` of the same owner and component,
   * keeping its preflight result. Fails with `NotADraft` once the source belongs to an order.
   */
  copyDraft(sourceId: ArtworkId, newId: ArtworkId): AsyncResult<ArtworkSubmissionView, ArtworkError>
  /** Deletes a draft together with its stored files. */
  deleteDraft(artworkId: ArtworkId): AsyncResult<void, ArtworkError>
  /** Moves every draft and every unclaimed staged upload of `from` to `to` (a guest signing in). Returns how many
   * drafts moved.
   */
  transferDrafts(from: Shopper, to: Shopper): Promise<number>

  /** Claims a staged `DesignAsset` upload owned by `owner`, moving (or deduplicating) its verified bytes into
   * `destinationKey(sha256)`. Returns the original file name and the verified file.
   */
  claimDesignAssetUpload(
    uploadId: UploadId,
    owner: UploadOwner,
    destinationKey: (sha256: Sha256Digest) => Result<BlobKey, string>,
  ): AsyncResult<readonly [NonEmptyString, StoredFile], ArtworkError>
  /** Attaches a frozen Design Studio snapshot id to an artwork submission (called at checkout). */
  attachDesignSnapshot(
    artworkId: ArtworkId,
    snapshotId: DesignSnapshotId,
  ): AsyncResult<ArtworkSubmissionView, ArtworkError>

  getById(artworkId: ArtworkId): AsyncResult<ArtworkSubmissionView, Case<ArtworkError, 'NotFound'>>
  listByOwner(owner: ArtworkOwner): Promise<ArtworkSubmissionView[]>
}
