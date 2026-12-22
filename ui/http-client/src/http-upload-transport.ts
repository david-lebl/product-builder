import type { ApiContract, ApiError, BeginUploadRequest } from '@mpb/api-kernel'
import { type UploadInstruction, UploadReceipt } from '@mpb/api-kernel'
import { type UploadId, UploadParts, type UploadPurpose } from '@mpb/artwork-core'
import type { SessionToken } from '@mpb/identity-core'
import { type AsyncResult, ByteSize, err, ok, Result } from '@mpb/shared'
import {
  BrowserPickedFile,
  type FileSlicer,
  type TransferProgress,
  type UploadIssue,
  type UploadTransport,
} from '@mpb/ui-files'
import type { BinaryAnswer, BinaryRequest, BinaryUpload } from './binary-upload.ts'

export type HttpUploadOptions<E> = {
  /** Origin (and path prefix) root-relative instruction URLs are resolved against; empty = the page's origin. */
  readonly baseUrl: string
  /** `POST {uploads}`: announces the file. */
  readonly begin: (token: SessionToken, request: BeginUploadRequest) => AsyncResult<UploadInstruction, E>
  readonly error: ApiContract<SessionToken, E>['error']
  readonly issueOf: (error: E) => UploadIssue
  readonly binary: BinaryUpload
  readonly slicer: FileSlicer
}

const failed: UploadIssue = { _tag: 'Failed' }
const isSuccess = (answer: BinaryAnswer): boolean => answer.status >= 200 && answer.status < 300
const isRootRelative = (url: string): boolean => url.startsWith('/') && !url.startsWith('//')

function json(text: string): unknown {
  try {
    return JSON.parse(text)
  } catch {
    return undefined
  }
}

/** The [[UploadTransport]] of one BFF over HTTP. Announces the file, then runs whichever transfer the server's
 * [[UploadInstruction]] asks for, knowing nothing about the store behind it:
 *   - `parts`: each part sliced from the file and `PUT` to `url + n`, until the server answers `complete`;
 *   - `single`: the whole file in one request (e.g. a presigned store URL).
 *
 * The session token is only sent to API URLs, never to another host. A request that fails in transit is sent once
 * more: the protocol accepts the previous part again, and answers the last part sent again after completion (its answer
 * lost) with the same `complete` receipt. Error envelopes become [[UploadIssue]]s through `issueOf`; anything else that
 * fails is `Failed`. Aborting stops sending; the upload then rejects with the signal's reason.
 */
export function createHttpUploadTransport<E>(options: HttpUploadOptions<E>): UploadTransport {
  const { begin, binary, slicer, issueOf } = options
  const root = options.baseUrl.replace(/\/$/, '')
  const resolve = (url: string): string => (isRootRelative(url) ? root + url : url)
  /** Whether an already resolved `url` points at this API, the only host a session token is ever sent to. */
  const isApiUrl = (url: string): boolean =>
    root === '' ? isRootRelative(url) : url === root || url.startsWith(`${root}/`)

  async function transfer(
    request: BinaryRequest,
    onSent: (bytes: number) => void,
    signal: AbortSignal | undefined,
  ): AsyncResult<BinaryAnswer, UploadIssue> {
    const first = await binary.send(request, onSent, signal)
    if (first.ok) return first
    signal?.throwIfAborted()
    console.warn(`${request.method} ${request.url} failed (${first.error.detail}); retrying once`)
    const second = await binary.send(request, onSent, signal)
    signal?.throwIfAborted()
    return Result.mapError(second, () => failed)
  }

  function receiptOf(answer: BinaryAnswer): Result<UploadReceipt, UploadIssue> {
    const body = json(answer.body)
    if (isSuccess(answer)) {
      const receipt = UploadReceipt.safeParse(body)
      return receipt.success ? ok(receipt.data) : err(failed)
    }
    const envelope = options.error.safeParse((body as Partial<ApiError<unknown>> | undefined)?.error)
    return err(envelope.success ? issueOf(envelope.data) : failed)
  }

  async function sendParts(
    token: SessionToken,
    instruction: Extract<UploadInstruction, { kind: 'parts' }>,
    file: BrowserPickedFile,
    onProgress: (p: TransferProgress) => void,
    signal: AbortSignal | undefined,
  ): AsyncResult<UploadId, UploadIssue> {
    const parts = UploadParts.make(file.size, instruction.partSize)
    const url = resolve(instruction.url)
    const headers = { ...instruction.headers, ...(isApiUrl(url) && { Authorization: `Bearer ${token}` }) }
    for (const part of UploadParts.all(parts)) {
      const offset = UploadParts.offsetOf(parts, part)
      const size = UploadParts.sizeOf(parts, part)!
      const body = await slicer.slice(file.source, offset, size)
      if (!body.ok) return body
      signal?.throwIfAborted()
      const answer = await transfer(
        { method: 'PUT', url: url + part, headers, body: body.value },
        sent => onProgress({ sent: ByteSize.bytes(offset + Math.min(sent, size)), total: parts.total }),
        signal,
      )
      if (!answer.ok) return answer
      const receipt = receiptOf(answer.value)
      if (!receipt.ok) return receipt
      if (receipt.value.kind === 'complete') return ok(receipt.value.uploadId)
    }
    return err(failed) // every part sent, yet the server never completed
  }

  async function sendSingle(
    { uploadId, method, url, headers }: Extract<UploadInstruction, { kind: 'single' }>,
    file: BrowserPickedFile,
    onProgress: (p: TransferProgress) => void,
    signal: AbortSignal | undefined,
  ): AsyncResult<UploadId, UploadIssue> {
    if (file.size > 0x7fffffff) return err({ _tag: 'TransferUnsupported' })
    const body = await slicer.slice(file.source, 0, file.size)
    if (!body.ok) return body
    signal?.throwIfAborted()
    const answer = await transfer(
      { method, url: resolve(url), headers, body: body.value },
      sent => onProgress({ sent: ByteSize.bytes(Math.min(sent, file.size)), total: file.size }),
      signal,
    )
    if (!answer.ok) return answer
    return isSuccess(answer.value) ? ok(uploadId) : err(failed)
  }

  return {
    async upload(token: SessionToken, purpose: UploadPurpose, file, onProgress, signal) {
      signal?.throwIfAborted()
      const begun = await begin(token, {
        purpose,
        fileName: BrowserPickedFile.uploadName(file),
        sizeBytes: file.size,
      })
      if (!begun.ok) return err(issueOf(begun.error))
      const instruction = begun.value
      return instruction.kind === 'parts'
        ? sendParts(token, instruction, file, onProgress, signal)
        : sendSingle(instruction, file, onProgress, signal)
    },
  }
}
