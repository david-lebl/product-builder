import { join } from 'node:path'
import { type ArtworkService, ArtworkStoragePolicy } from '@mpb/artwork-core'
import { type ArtworkSubmission, createArtworkService } from '@mpb/artwork-core/ports'
import { type Database, migrationSet } from '@mpb/platform-db'
import type { BlobStorage, DirectUploads, EventBus } from '@mpb/shared'
import { createPostgresArtworkRepository } from './artwork-repository.ts'
import { createPostgresStagedUploadRepository } from './staged-upload-repository.ts'

export { createPostgresArtworkRepository, createPostgresStagedUploadRepository }

export const artworkMigrations = migrationSet('artwork', join(import.meta.dirname, '../migrations'), 'V1__artwork.sql')

/** `ArtworkService` backed by PostgreSQL; `directUploads` when the blob store lets clients upload straight to it. */
export const createPostgresArtworkService = (deps: {
  db: Database
  eventBus: EventBus
  blobs: BlobStorage
  policy?: ArtworkStoragePolicy
  directUploads?: DirectUploads | undefined
}): ArtworkService =>
  createArtworkService({
    repo: createPostgresArtworkRepository(deps.db),
    uploads: createPostgresStagedUploadRepository(deps.db),
    eventBus: deps.eventBus,
    blobs: deps.blobs,
    policy: deps.policy ?? ArtworkStoragePolicy.default,
    directUploads: deps.directUploads,
  })

/** Stores demo submissions into an empty database; `false` when it already holds any. */
export async function seedArtworkIfEmpty(db: Database, submissions: readonly ArtworkSubmission[]): Promise<boolean> {
  const existing = await db.run(sql => sql`SELECT 1 FROM artwork.submissions LIMIT 1`)
  if (existing.length > 0) return false
  const repo = createPostgresArtworkRepository(db)
  for (const s of submissions) await repo.save(s)
  return true
}
