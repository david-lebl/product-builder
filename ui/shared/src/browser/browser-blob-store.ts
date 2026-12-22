import {
  type AsyncResult,
  type BlobError,
  BlobFailure,
  type BlobInfo,
  type BlobKey,
  type BlobStorage,
  ByteSize,
  Bytes,
  blobResult,
  err,
  type MediaType,
  ok,
} from '@mpb/shared'
import type { BlobLinks } from '@mpb/ui-files'

export type BrowserBlobStore = BlobStorage & BlobLinks

/** The static demo's blob storage: objects live in the page as `Blob`s, each with an object URL, so the same store also
 * answers [[BlobLinks]] (`blob:` URLs for thumbnails, previews and downloads). Everything is gone on reload, like the
 * rest of the in-memory demo. Replacing, moving or deleting an object revokes its old URL.
 */
export function createBrowserBlobStore(): BrowserBlobStore {
  const entries = new Map<BlobKey, { info: BlobInfo; blob: Blob; url: string }>()

  const drop = (key: BlobKey) => {
    const entry = entries.get(key)
    if (entry) URL.revokeObjectURL(entry.url)
    entries.delete(key)
  }
  const store = (info: BlobInfo, blob: Blob) => {
    drop(info.key)
    entries.set(info.key, { info, blob, url: URL.createObjectURL(blob) })
  }
  const transfer = async (
    from: BlobKey,
    to: BlobKey,
    keepSource: boolean,
    newType?: MediaType,
  ): AsyncResult<BlobInfo, BlobError> => {
    const entry = entries.get(from)
    if (!entry) return err({ _tag: 'NotFound', key: from })
    const contentType = newType ?? entry.info.contentType
    const info = { key: to, contentType, size: entry.info.size }
    if (!keepSource) drop(from)
    // `slice` re-types the same bytes without copying them.
    store(info, entry.blob.slice(0, entry.blob.size, contentType))
    return ok(info)
  }
  async function* read(blob: Blob): AsyncGenerator<Uint8Array> {
    try {
      yield new Uint8Array(await blob.arrayBuffer())
    } catch (e) {
      throw new BlobFailure({ _tag: 'StorageFailure', detail: `could not read a stored blob: ${e}` })
    }
  }

  return {
    url: key => entries.get(key)?.url,
    put: (key, contentType, body) =>
      blobResult(async () => {
        const bytes = await Bytes.collect(body)
        const info = { key, contentType, size: ByteSize.bytes(bytes.length) }
        store(info, new Blob([bytes], { type: contentType }))
        return info
      }),
    stat: async key => ok(entries.get(key)?.info),
    open: async key => {
      const entry = entries.get(key)
      return ok(entry && { info: entry.info, body: { [Symbol.asyncIterator]: () => read(entry.blob) } })
    },
    copy: (from, to) => transfer(from, to, true),
    move: (from, to, contentType) => transfer(from, to, false, contentType),
    delete: async key => {
      drop(key)
      return ok()
    },
  }
}
