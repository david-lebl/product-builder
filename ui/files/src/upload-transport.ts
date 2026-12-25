import {
  PartNumber,
  type UploadId,
  UploadParts,
  type UploadProgress,
  type UploadPurpose,
  type UploadTicket,
} from '@mpb/artwork-core'
import type { BackofficeFacade } from '@mpb/backoffice-api'
import type { SessionToken } from '@mpb/identity-core'
import { type AsyncResult, ByteSize, type ByteStream, Bytes, err, type NonEmptyString, ok, Result } from '@mpb/shared'
import type { StorefrontFacade } from '@mpb/storefront-api'
import { BrowserPickedFile, type FileSlicer, type UploadSource } from './picked-files.ts'
import { UploadIssue } from './upload-issue.ts'

/** How many of an upload's `total` bytes have been sent. */
export type TransferProgress = { sent: ByteSize; total: ByteSize }
export const TransferProgress = {
  /** Whole percent sent, `0..100`. */
  percent: (p: TransferProgress): number =>
    p.total <= 0 ? 0 : Math.min(100, Math.max(0, Math.trunc((p.sent / p.total) * 100))),
  /** Every byte is out (the server is now verifying). */
  isComplete: (p: TransferProgress): boolean => p.total > 0 && p.sent >= p.total,
}

/** Sends one picked file to a BFF as a staged upload and returns its [[UploadId]] once the server has received and
 * verified the whole file (to be claimed with an artwork command).
 *
 * The transport decides how bytes travel, following the server's [[UploadTicket]]: through the API in [[UploadParts]],
 * or (a transport able to) straight to the store with a presigned request.
 *
 * Implementations: [[UploadTransport.inProcess]] (static demo, tests: calls the facade in the same process); the HTTP
 * transport (`@mpb/ui-http-client`) with byte-level progress.
 */
export type UploadTransport = {
  /** Aborting `signal` stops sending; the promise then rejects with the signal's reason. */
  upload(
    token: SessionToken,
    purpose: UploadPurpose,
    file: BrowserPickedFile,
    onProgress: (progress: TransferProgress) => void,
    signal?: AbortSignal,
  ): AsyncResult<UploadId, UploadIssue>
}

/** Begins an upload of `size` bytes named `fileName` (a BFF's `beginUpload`, errors translated). */
export type BeginUpload = (
  token: SessionToken,
  purpose: UploadPurpose,
  fileName: NonEmptyString,
  size: ByteSize,
) => AsyncResult<UploadTicket, UploadIssue>

/** Sends one part of an upload (a BFF's `receiveUpload`, errors translated). */
export type ReceiveUpload = (
  token: SessionToken,
  id: UploadId,
  part: PartNumber,
  body: ByteStream,
) => AsyncResult<UploadProgress, UploadIssue>

/** Calls a facade in the same process: `ThroughApi` parts are sliced from the file with `slicer` and handed over one at
 * a time (progress is reported per part); a `Direct` ticket fails with `TransferUnsupported`, because only a networked
 * transport can send to a presigned URL.
 */
function inProcess(begin: BeginUpload, receive: ReceiveUpload, slicer: FileSlicer): UploadTransport {
  const sendParts = async (
    token: SessionToken,
    id: UploadId,
    parts: UploadParts,
    source: UploadSource,
    onProgress: (progress: TransferProgress) => void,
    signal: AbortSignal | undefined,
  ): AsyncResult<UploadId, UploadIssue> => {
    onProgress({ sent: ByteSize.zero, total: parts.total })
    let part = PartNumber.First
    for (;;) {
      signal?.throwIfAborted()
      const size = UploadParts.sizeOf(parts, part)
      if (size === undefined) return err({ _tag: 'Empty' })
      const offset = UploadParts.offsetOf(parts, part)
      const bytes = await slicer.slice(source, offset, size)
      if (!bytes.ok) return bytes
      signal?.throwIfAborted()
      const progress = await receive(token, id, part, Bytes.streamOf(bytes.value))
      if (!progress.ok) return progress
      signal?.throwIfAborted()
      onProgress({ sent: ByteSize.bytes(offset + size), total: parts.total })
      if (progress.value._tag === 'Complete') return ok(progress.value.upload.id)
      part = progress.value.next
    }
  }
  return {
    upload: async (token, purpose, file, onProgress, signal) => {
      signal?.throwIfAborted()
      const begun = await begin(token, purpose, BrowserPickedFile.uploadName(file), file.size)
      if (!begun.ok) return begun
      const { id, target, size } = begun.value
      if (target._tag === 'Direct') return err({ _tag: 'TransferUnsupported' })
      return sendParts(token, id, UploadParts.make(size, target.partSize), file.source, onProgress, signal)
    },
  }
}

export const UploadTransport = {
  inProcess,

  /** The in-process transport of the storefront facade (shopper-owned uploads). */
  ofStorefront: (facade: StorefrontFacade, slicer: FileSlicer): UploadTransport =>
    inProcess(
      async (token, purpose, name, size) =>
        Result.mapError(await facade.beginUpload(token, purpose, name, size), UploadIssue.fromStorefront),
      async (token, id, part, body) =>
        Result.mapError(await facade.receiveUpload(token, id, part, body), UploadIssue.fromStorefront),
      slicer,
    ),

  /** The in-process transport of the backoffice facade (staff-owned uploads with staff file limits). */
  ofBackoffice: (facade: BackofficeFacade, slicer: FileSlicer): UploadTransport =>
    inProcess(
      async (token, purpose, name, size) =>
        Result.mapError(await facade.beginUpload(token, purpose, name, size), UploadIssue.fromBackoffice),
      async (token, id, part, body) =>
        Result.mapError(await facade.receiveUpload(token, id, part, body), UploadIssue.fromBackoffice),
      slicer,
    ),
}
