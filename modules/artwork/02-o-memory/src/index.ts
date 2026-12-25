import type { UploadId } from '@mpb/artwork-core'
import { type ArtworkService, ArtworkStoragePolicy } from '@mpb/artwork-core'
import {
  type ArtworkRepository,
  type ArtworkSubmission,
  createArtworkService,
  StagedUpload,
  type StagedUploadRepository,
} from '@mpb/artwork-core/ports'
import { type ArtworkId, type BlobStorage, deepEqual, type EventBus, Instant } from '@mpb/shared'

export function createMemoryArtworkRepository(initial: readonly ArtworkSubmission[] = []): ArtworkRepository {
  const submissions = new Map<ArtworkId, ArtworkSubmission>(initial.map(s => [s.id, s]))
  return {
    findById: async id => submissions.get(id),
    findByOwner: async owner =>
      [...submissions.values()].filter(s => deepEqual(s.owner, owner)).sort((a, b) => (a.id < b.id ? -1 : 1)),
    save: async s => {
      submissions.set(s.id, s)
    },
    delete: async id => {
      submissions.delete(id)
    },
  }
}

/** Every write completes without awaiting, so it is atomic. */
export function createMemoryStagedUploadRepository(): StagedUploadRepository {
  const uploads = new Map<UploadId, StagedUpload>()
  return {
    insert: async u => {
      uploads.set(u.id, u)
    },
    find: async id => uploads.get(id),
    transition: async (id, from, to) => {
      const u = uploads.get(id)
      if (!u || !deepEqual(u.state, from)) return false
      uploads.set(id, { ...u, state: to })
      return true
    },
    remove: async id => uploads.delete(id),
    expired: async now =>
      [...uploads.values()]
        .filter(u => StagedUpload.isExpired(u, now))
        .sort((a, b) => Instant.compare(a.expiresAt, b.expiresAt)),
    countOpen: async (owner, now) =>
      [...uploads.values()].filter(u => deepEqual(u.owner, owner) && !StagedUpload.isExpired(u, now)).length,
    transferOwner: async (from, to) => {
      const moved = [...uploads.values()].filter(u => deepEqual(u.owner, from))
      for (const u of moved) uploads.set(u.id, { ...u, owner: to })
      return moved.length
    },
  }
}

/** In-memory `ArtworkService` over `blobs` (the files `initial` references must already be stored there). Bytes always
 * travel through the API here (no direct uploads).
 */
export const createMemoryArtworkService = (deps: {
  eventBus: EventBus
  blobs: BlobStorage
  policy?: ArtworkStoragePolicy
  initial?: readonly ArtworkSubmission[]
}): ArtworkService =>
  createArtworkService({
    repo: createMemoryArtworkRepository(deps.initial),
    uploads: createMemoryStagedUploadRepository(),
    eventBus: deps.eventBus,
    blobs: deps.blobs,
    policy: deps.policy ?? ArtworkStoragePolicy.default,
  })
