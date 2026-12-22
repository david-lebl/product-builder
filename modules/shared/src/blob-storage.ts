import { z } from 'zod'
import { ByteSize } from './byte-size.ts'
import { FileFormat } from './file-format.ts'
import type { MediaType } from './media-type.ts'
import { type Brand, type Newtype, stringType } from './newtype.ts'
import { type AsyncResult, absurd, err, ok, type Result } from './result.ts'
import { tagged, variant } from './schema.ts'
import { Instant } from './time.ts'

/** Location of an object inside a [[BlobStorage]]: a relative, slash-separated path none of whose segments is empty or
 * starts with `.` (no traversal, no hidden names), safe as a filesystem path and an object-store name alike.
 */
export type BlobKey = Brand<string, 'BlobKey'>
const blobKey: Newtype<BlobKey, string> = stringType<BlobKey>(raw =>
  /^[A-Za-z0-9][A-Za-z0-9._/-]{0,511}$/.test(raw) && !raw.split('/').some(s => !s || s.startsWith('.'))
    ? ok(raw)
    : err(`Invalid blob storage key: '${raw}'`),
)
export const BlobKey = Object.assign(blobKey, {
  /** Appends one or more path segments (validated as a whole). */
  child: (k: BlobKey, segment: string): Result<BlobKey, string> => blobKey.of(`${k}/${segment}`),
  /** Last path segment. */
  fileName: (k: BlobKey): string => k.slice(k.lastIndexOf('/') + 1),
})

/** What a store knows about one object. */
export type BlobInfo = { key: BlobKey; contentType: MediaType; size: ByteSize }

/** Bytes as they travel between HTTP, the ingest pipeline and the stores. A failing stream throws [[BlobFailure]]. */
export type ByteStream = AsyncIterable<Uint8Array>

/** A stored object opened for reading; `body` reads lazily, releases the object when iteration ends and may be iterated
 * again.
 */
export type BlobContent = { info: BlobInfo; body: ByteStream }

/** Why ingested bytes were refused. */
const contentRejection = tagged(
  variant('Empty'),
  variant('TooLarge', { max: ByteSize }),
  /** The stream ended with a different number of bytes than the client declared up front. */
  variant('SizeMismatch', { declared: ByteSize, received: ByteSize }),
  variant('UnsupportedFormat', { detected: FileFormat.optional(), allowed: z.array(FileFormat) }),
  variant('UnsafeContent', { reason: z.string() }),
)
export type ContentRejection = z.infer<typeof contentRejection>
export const ContentRejection = Object.assign(contentRejection, {
  message: (r: ContentRejection): string => {
    switch (r._tag) {
      case 'Empty':
        return 'The file is empty'
      case 'TooLarge':
        return `The file exceeds the maximum of ${ByteSize.show(r.max)}`
      case 'SizeMismatch':
        return `Expected ${r.declared} bytes but received ${r.received}`
      case 'UnsupportedFormat':
        return `File type ${r.detected ?? 'unknown'} is not accepted (allowed: ${[...r.allowed].sort().join(', ')})`
      case 'UnsafeContent':
        return `File rejected: ${r.reason}`
      default:
        return absurd(r)
    }
  },
})

export type BlobError =
  | { _tag: 'InvalidKey'; raw: string }
  | { _tag: 'NotFound'; key: BlobKey }
  | { _tag: 'Rejected'; reason: ContentRejection }
  | { _tag: 'StorageFailure'; detail: string }
export const BlobError = {
  message: (e: BlobError): string => {
    switch (e._tag) {
      case 'InvalidKey':
        return `Invalid blob storage key: '${e.raw}'`
      case 'NotFound':
        return `Blob '${e.key}' not found`
      case 'Rejected':
        return ContentRejection.message(e.reason)
      case 'StorageFailure':
        return `Blob storage failure: ${e.detail}`
      default:
        return absurd(e)
    }
  },
}

/** Carries a [[BlobError]] through a [[ByteStream]]; stores turn it back into a typed failure ([[blobResult]]). */
export class BlobFailure extends Error {
  readonly blobError: BlobError
  constructor(blobError: BlobError) {
    super(BlobError.message(blobError))
    this.blobError = blobError
  }
}

/** Runs `f`, turning a thrown [[BlobFailure]] into its error and anything else into a `StorageFailure`. */
export async function blobResult<A>(f: () => Promise<A>): AsyncResult<A, BlobError> {
  try {
    return ok(await f())
  } catch (cause) {
    if (cause instanceof BlobFailure) return err(cause.blobError)
    return err({ _tag: 'StorageFailure', detail: cause instanceof Error ? cause.message : String(cause) })
  }
}

/** Outbound port for binary object storage; every operation streams. */
export type BlobStorage = {
  /** Stores `body`, replacing any previous object. Atomic: visible only once `body` completed; when it fails nothing is
   * left behind and the stream's error is returned.
   */
  put(key: BlobKey, contentType: MediaType, body: ByteStream): AsyncResult<BlobInfo, BlobError>
  stat(key: BlobKey): AsyncResult<BlobInfo | undefined, BlobError>
  open(key: BlobKey): AsyncResult<BlobContent | undefined, BlobError>
  /** Server-side copy keeping the content type; `NotFound` when `from` is missing. */
  copy(from: BlobKey, to: BlobKey): AsyncResult<BlobInfo, BlobError>
  /** Moves `from` to `to`, (re)typing it (staged uploads are promoted this way); `NotFound` when missing. */
  move(from: BlobKey, to: BlobKey, contentType: MediaType): AsyncResult<BlobInfo, BlobError>
  /** Idempotent. */
  delete(key: BlobKey): AsyncResult<void, BlobError>
}

export const TransferMethod = z.enum(['PUT', 'POST'])
export type TransferMethod = z.infer<typeof TransferMethod>

/** A pre-authorised request a client may send an object's bytes with. */
export const PresignedRequest = z.object({
  method: TransferMethod,
  url: z.string(),
  headers: z.record(z.string(), z.string()),
  expiresAt: Instant,
})
export type PresignedRequest = z.infer<typeof PresignedRequest>

/** Optional store capability: direct client uploads. Requests must be create-only (never overwrite an object). */
export type DirectUploads = {
  presignUpload(key: BlobKey, size: ByteSize, expiresAt: Instant): AsyncResult<PresignedRequest, BlobError>
}

export const Bytes = {
  streamOf: async function* (...chunks: Uint8Array[]): AsyncGenerator<Uint8Array> {
    yield* chunks
  },
  /** Drains `body` into one array — only for small objects. */
  collect: async (body: ByteStream): Promise<Uint8Array<ArrayBuffer>> => {
    const chunks: Uint8Array[] = []
    for await (const c of body) chunks.push(c)
    return Bytes.concat(chunks)
  },
  concat: (chunks: readonly Uint8Array[]): Uint8Array<ArrayBuffer> => {
    const out = new Uint8Array(chunks.reduce((n, c) => n + c.length, 0))
    let at = 0
    for (const c of chunks) {
      out.set(c, at)
      at += c.length
    }
    return out
  },
}

/** In-memory adapter (static demo & tests). */
export function inMemoryBlobStorage(): BlobStorage {
  const entries = new Map<BlobKey, { info: BlobInfo; bytes: Uint8Array }>()
  const transfer = (from: BlobKey, to: BlobKey, keep: boolean, type?: MediaType): Result<BlobInfo, BlobError> => {
    const e = entries.get(from)
    if (!e) return err({ _tag: 'NotFound', key: from })
    const info: BlobInfo = { key: to, contentType: type ?? e.info.contentType, size: e.info.size }
    if (!keep) entries.delete(from)
    entries.set(to, { info, bytes: e.bytes })
    return ok(info)
  }
  return {
    put: (key, contentType, body) =>
      blobResult(async () => {
        const bytes = await Bytes.collect(body)
        const info: BlobInfo = { key, contentType, size: ByteSize.bytes(bytes.length) }
        entries.set(key, { info, bytes })
        return info
      }),
    stat: async key => ok(entries.get(key)?.info),
    open: async key => {
      const e = entries.get(key)
      return ok(e && { info: e.info, body: { [Symbol.asyncIterator]: () => Bytes.streamOf(e.bytes) } })
    },
    copy: async (from, to) => transfer(from, to, true),
    move: async (from, to, type) => transfer(from, to, false, type),
    delete: async key => {
      entries.delete(key)
      return ok()
    },
  }
}
