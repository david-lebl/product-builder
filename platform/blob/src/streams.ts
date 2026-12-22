import { type BlobError, BlobFailure, type ByteStream } from '@mpb/shared'

export const readChunkSize = 64 * 1024

/** A re-iterable stream over `read()` whose failures are [[BlobFailure]]s, as consumers of a `ByteStream` expect. */
export const storageFailures = (
  read: () => AsyncIterable<Uint8Array>,
  detail: (e: unknown) => string = e => (e instanceof Error ? e.message : String(e)),
): ByteStream => ({
  async *[Symbol.asyncIterator]() {
    try {
      yield* read()
    } catch (e) {
      if (e instanceof BlobFailure) throw e
      const error: BlobError = { _tag: 'StorageFailure', detail: detail(e) }
      throw new BlobFailure(error)
    }
  },
})
