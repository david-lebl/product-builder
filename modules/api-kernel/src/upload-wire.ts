import { PartNumber, UploadId, type UploadProgress, UploadPurpose, type UploadTicket } from '@mpb/artwork-core'
import { ByteSize, FileFormat, Instant, MediaType, NonEmptyString, Sha256Digest, TransferMethod } from '@mpb/shared'
import { z } from 'zod'

/** `/healthz` & `/readyz` payload. */
export const HealthStatus = z.object({ status: z.string(), storage: z.string(), version: z.string() })
export type HealthStatus = z.infer<typeof HealthStatus>

/** `POST <bff>/uploads`: announces a file before any byte is sent (`sizeBytes` is exact and checked against the caller's
 * limit up front).
 */
export const BeginUploadRequest = z.object({ purpose: UploadPurpose, fileName: NonEmptyString, sizeBytes: ByteSize })
export type BeginUploadRequest = z.infer<typeof BeginUploadRequest>

const headers = z.record(z.string(), z.string())
const uploadInstruction = z.discriminatedUnion('kind', [
  /** Through the API, in consecutive parts: `PUT {url}{n}` for `n = 0 until ceil(size / partSize)` with `headers`, each
   * body exactly `partSize` bytes of the file starting at `n * partSize` (the last one: the non-empty rest). Each
   * answer is an [[UploadReceipt]]; a failed part may be sent again.
   */
  z.object({
    kind: z.literal('parts'),
    uploadId: UploadId,
    url: z.string(),
    partSize: ByteSize,
    headers,
    expiresAt: Instant,
  }),
  /** One request with the whole file as its body: `method url` with `headers` (e.g. a presigned store URL). */
  z.object({
    kind: z.literal('single'),
    uploadId: UploadId,
    method: TransferMethod,
    url: z.string(),
    headers,
    expiresAt: Instant,
  }),
])
/** `POST <bff>/uploads` answer: where and how the client sends the file's bytes. Tagged by `kind` (the transfer to run),
 * so a client handles direct-to-store uploads without knowing which store is behind them.
 */
export type UploadInstruction = z.infer<typeof uploadInstruction>
export const UploadInstruction = Object.assign(uploadInstruction, {
  /** Parts sent through the API are raw, untyped octets (the format is detected from the content). */
  PartHeaders: { 'Content-Type': MediaType.OctetStream } as Record<string, string>,
  /** The instruction for `ticket`; `partsUrl` is the BFF's part URL prefix for an upload id (part number appended). */
  from: ({ id: uploadId, target, expiresAt }: UploadTicket, partsUrl: (id: UploadId) => string): UploadInstruction =>
    target._tag === 'ThroughApi'
      ? {
          kind: 'parts',
          uploadId,
          url: partsUrl(uploadId),
          partSize: target.partSize,
          headers: UploadInstruction.PartHeaders,
          expiresAt,
        }
      : { kind: 'single', uploadId, ...target.request },
})

const uploadReceipt = z.discriminatedUnion('kind', [
  /** The part was stored; send `nextPart` next. */
  z.object({ kind: z.literal('partStored'), uploadId: UploadId, nextPart: PartNumber }),
  /** That was the last part: the announced file name and what the server verified about the whole file. */
  z.object({
    kind: z.literal('complete'),
    uploadId: UploadId,
    fileName: NonEmptyString,
    sizeBytes: ByteSize,
    sha256: Sha256Digest,
    format: FileFormat,
  }),
])
/** `PUT <bff>/uploads/{uploadId}/parts/{part}` answer. */
export type UploadReceipt = z.infer<typeof uploadReceipt>
export const UploadReceipt = Object.assign(uploadReceipt, {
  from: (progress: UploadProgress): UploadReceipt => {
    if (progress._tag === 'PartStored') return { kind: 'partStored', uploadId: progress.id, nextPart: progress.next }
    const { id: uploadId, fileName, content } = progress.upload
    return {
      kind: 'complete',
      uploadId,
      fileName,
      sizeBytes: content.size,
      sha256: content.sha256,
      format: content.format,
    }
  },
  /** The facade-level progress a receipt reports (what an HTTP client hands back to its callers). */
  progress: (r: UploadReceipt): UploadProgress =>
    r.kind === 'partStored'
      ? { _tag: 'PartStored', id: r.uploadId, next: r.nextPart }
      : {
          _tag: 'Complete',
          upload: {
            id: r.uploadId,
            fileName: r.fileName,
            content: { format: r.format, size: r.sizeBytes, sha256: r.sha256 },
          },
        },
})
