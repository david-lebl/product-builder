import { type ArtworkSubmissionView, ArtworkSubmissionView as Submission } from '@mpb/artwork-core'
import type { ArtworkSubmission } from '@mpb/artwork-core/ports'
import { type AsyncResult, type BlobError, type BlobStorage, Bytes, isNonEmpty, ok } from '@mpb/shared'
import { artworkFiles } from './artwork-files.ts'
import submissionsJson from './data/artwork-submissions.json' with { type: 'json' }

const stored = Submission.pick({
  id: true,
  owner: true,
  componentKey: true,
  versionIndex: true,
  status: true,
  revisions: true,
  source: true,
})
const decode = (raw: unknown): ArtworkSubmission => {
  const s: Pick<ArtworkSubmissionView, keyof ArtworkSubmission> = stored.parse(raw)
  if (!isNonEmpty(s.revisions)) throw new Error(`Demo artwork '${s.id}' has no revision`)
  return { ...s, revisions: s.revisions }
}

/** The artworks attached to the demo orders ([[SampleSeedOrders]]), with the files they reference. */
export const SampleArtworks = {
  submissions: submissionsJson.map(decode),

  /** Writes the files the demo artworks reference into `blobs` (idempotent: same keys, same bytes). */
  seedFiles: async (blobs: BlobStorage): AsyncResult<void, BlobError> => {
    for (const { key, contentType, text } of artworkFiles) {
      const r = await blobs.put(key, contentType, Bytes.streamOf(new TextEncoder().encode(text)))
      if (!r.ok) return r
    }
    return ok()
  },
}
