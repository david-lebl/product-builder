import { z } from 'zod'
import {
  type BlobError,
  BlobFailure,
  type ByteStream,
  Bytes,
  blobResult,
  type ContentRejection,
} from './blob-storage.ts'
import { ByteSize } from './byte-size.ts'
import { FileFormat } from './file-format.ts'
import { type AsyncResult, err, ok } from './result.ts'
import { Sha256, Sha256Digest } from './sha256.ts'

/** What an uploaded byte stream must satisfy to be accepted. */
export type ContentRules = {
  allowedFormats: readonly FileFormat[]
  maxSize: ByteSize
  /** Exact size the client announced before sending; the stream must match it byte for byte. */
  declaredSize?: ByteSize | undefined
  /** SVG is checked for script as a whole document, so SVG uploads are buffered — up to this size (default 5 MiB). */
  maxSvgSize?: ByteSize | undefined
}

/** What [[ContentIngest]] established about accepted bytes. */
export const VerifiedContent = z.object({ format: FileFormat, size: ByteSize, sha256: Sha256Digest })
export type VerifiedContent = z.infer<typeof VerifiedContent>

const reject = (reason: ContentRejection): never => {
  throw new BlobFailure({ _tag: 'Rejected', reason })
}

/** Upload verification wrapped around a byte stream on its way into a sink: counts bytes, hashes them, sniffs the format
 * against the allowlist and script-checks SVG. Every rejection fails the stream itself, so an atomic sink never commits
 * refused bytes. Constant memory except for SVG (bounded by `maxSvgSize`).
 */
export const ContentIngest = {
  /** Runs `sink` over the verified view of `body`; `sink` must drain the stream it is given exactly once. */
  async verify<A>(
    body: ByteStream,
    rules: ContentRules,
    sink: (checked: ByteStream) => AsyncResult<A, BlobError>,
  ): AsyncResult<{ result: A; content: VerifiedContent }, BlobError> {
    if (rules.declaredSize !== undefined && rules.declaredSize > rules.maxSize)
      return err({ _tag: 'Rejected', reason: { _tag: 'TooLarge', max: rules.maxSize } })
    let verdict: VerifiedContent | undefined
    const checked = scan(body, rules, v => {
      verdict = v
    })
    const stored = await sink(checked)
    if (!stored.ok) return stored
    if (!verdict) return err({ _tag: 'StorageFailure', detail: 'the storage sink did not consume the whole upload' })
    return ok({ result: stored.value, content: verdict })
  },

  /** Verifies `body` without storing it. */
  async inspect(body: ByteStream, rules: ContentRules): AsyncResult<VerifiedContent, BlobError> {
    const r = await ContentIngest.verify(body, rules, checked =>
      blobResult(async () => {
        for await (const _ of checked);
      }),
    )
    return r.ok ? ok(r.value.content) : r
  },

  /** `body` held to exactly `size` bytes without looking at its content (a part of a multi-part upload). */
  async *exactly(body: ByteStream, size: ByteSize): AsyncGenerator<Uint8Array> {
    let received = 0
    const mismatch = () => reject({ _tag: 'SizeMismatch', declared: size, received: ByteSize.bytes(received) })
    for await (const chunk of body) {
      received += chunk.length
      if (received > size) mismatch()
      yield chunk
    }
    if (received !== size) mismatch()
  },
}

async function* scan(
  body: ByteStream,
  rules: ContentRules,
  done: (v: VerifiedContent) => void,
): AsyncGenerator<Uint8Array> {
  const maxSvg = rules.maxSvgSize ?? ByteSize.mib(5)
  const hasher = Sha256.hasher()
  /** The head until the format is known, then (SVG only) the whole document. */
  let buffer: Uint8Array[] = []
  let buffered = 0
  let size = 0
  let format: FileFormat | undefined

  const detect = (): FileFormat => {
    const f = FileFormat.sniff(Bytes.concat(buffer))
    return f && rules.allowedFormats.includes(f)
      ? f
      : reject({ _tag: 'UnsupportedFormat', detected: f, allowed: [...rules.allowedFormats] })
  }
  const checkSvgSize = () => {
    if (buffered > maxSvg) reject({ _tag: 'TooLarge', max: maxSvg })
  }

  for await (const chunk of body) {
    if (chunk.length === 0) continue
    size += chunk.length
    // The declared size first: a stream running past what the client announced is a mismatch, even at the limit.
    if (rules.declaredSize !== undefined && size > rules.declaredSize)
      reject({ _tag: 'SizeMismatch', declared: rules.declaredSize, received: ByteSize.bytes(size) })
    if (size > rules.maxSize) reject({ _tag: 'TooLarge', max: rules.maxSize })
    hasher.update(chunk)
    if (format === undefined || format === 'svg') {
      buffer.push(chunk)
      buffered += chunk.length
    }
    if (format === undefined && buffered >= FileFormat.SniffBytes) {
      format = detect()
      if (format !== 'svg') buffer = []
    }
    if (format === 'svg') checkSvgSize()
    yield chunk
  }

  if (size === 0) reject({ _tag: 'Empty' })
  format ??= detect()
  if (rules.declaredSize !== undefined && size !== rules.declaredSize)
    reject({ _tag: 'SizeMismatch', declared: rules.declaredSize, received: ByteSize.bytes(size) })
  if (format === 'svg') {
    checkSvgSize()
    const safe = FileFormat.checkSvgSafety(Bytes.concat(buffer))
    if (!safe.ok) reject({ _tag: 'UnsafeContent', reason: safe.error })
  }
  done({ format, size: ByteSize.bytes(size), sha256: hasher.digest() })
}
