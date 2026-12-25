import type { ArtworkId, Instant } from '@mpb/shared'
import type { ArtworkOwner } from './artwork.ts'
import type { StagedUpload, StagedUploadState } from './staged-upload.ts'
import type { ArtworkSubmission } from './submission.ts'
import type { UploadId, UploadOwner } from './uploads.ts'

export * from './artwork-service.ts'
export * from './staged-upload.ts'
export * from './submission.ts'

export type ArtworkRepository = {
  findById(id: ArtworkId): Promise<ArtworkSubmission | undefined>
  /** Ordered by id. */
  findByOwner(owner: ArtworkOwner): Promise<ArtworkSubmission[]>
  save(submission: ArtworkSubmission): Promise<void>
  delete(id: ArtworkId): Promise<void>
}

/** Persistence port for staged uploads. Records are created once and then only changed by compare-and-set state
 * transitions; nothing ever rewrites an upload's owner (except `transferOwner`), purpose, size or transfer.
 */
export type StagedUploadRepository = {
  /** Records a new upload (its id is fresh and random, so it never replaces another). */
  insert(upload: StagedUpload): Promise<void>
  find(id: UploadId): Promise<StagedUpload | undefined>
  /** Atomically replaces the upload's state with `to` if it is still exactly `from`. `false` (and nothing changed) when
   * the upload is gone or in another state — a deleted record is never resurrected.
   */
  transition(id: UploadId, from: StagedUploadState, to: StagedUploadState): Promise<boolean>
  /** Atomically deletes the record; `false` when it was already gone. */
  remove(id: UploadId): Promise<boolean>
  /** Uploads whose expiry is at or before `now`, soonest first. */
  expired(now: Instant): Promise<StagedUpload[]>
  /** How many uploads of `owner` are not expired at `now`. */
  countOpen(owner: UploadOwner, now: Instant): Promise<number>
  /** Gives every upload of `from` to `to`. Returns how many changed owner. */
  transferOwner(from: UploadOwner, to: UploadOwner): Promise<number>
}
