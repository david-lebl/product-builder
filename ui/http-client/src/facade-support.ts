import type { Download, UploadInstruction } from '@mpb/api-kernel'
import type { ArtworkError, UploadTicket } from '@mpb/artwork-core'
import {
  type AsyncResult,
  type BlobContent,
  BlobError,
  type BlobKey,
  ByteSize,
  type ByteStream,
  Bytes,
  blobResult,
  err,
  type MediaType,
  ok,
} from '@mpb/shared'

/** The ticket an [[UploadInstruction]] stands for (the inverse of `UploadInstruction.from`): `parts` travel through the
 * API (the facade knows its part URLs), `single` is a direct request to the store.
 */
export function ticketOf(instruction: UploadInstruction, size: ByteSize): UploadTicket {
  const { uploadId: id, expiresAt } = instruction
  if (instruction.kind === 'parts')
    return { id, target: { _tag: 'ThroughApi', partSize: instruction.partSize }, size, expiresAt }
  const { method, url, headers } = instruction
  return { id, target: { _tag: 'Direct', request: { method, url, headers, expiresAt } }, size, expiresAt }
}

/** One part, collected to be sent as one binary body (a part is bounded by the upload's part size). */
export async function collectPart(body: ByteStream): AsyncResult<ByteStream, ArtworkError> {
  const r = await blobResult(() => Bytes.collect(body))
  if (r.ok) return ok(Bytes.streamOf(r.value))
  return err(
    r.error._tag === 'Rejected'
      ? { _tag: 'FileRejected', reason: r.error.reason }
      : { _tag: 'StorageUnavailable', detail: BlobError.message(r.error) },
  )
}

/** The `filename` of a download's `Content-Disposition`. */
export const fileNameOf = (download: Download): string | undefined =>
  /filename="?([^";]+)/.exec(download.headers?.['content-disposition'] ?? '')?.[1]?.trim() || undefined

/** Downloaded bytes as a re-readable blob. */
export const blobOf = (key: BlobKey, contentType: MediaType, bytes: Uint8Array): BlobContent => ({
  info: { key, contentType, size: ByteSize.bytes(bytes.length) },
  body: { [Symbol.asyncIterator]: () => Bytes.streamOf(bytes) },
})
