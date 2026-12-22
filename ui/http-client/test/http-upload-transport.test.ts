import { UploadInstruction, type UploadReceipt } from '@mpb/api-kernel'
import { UploadId } from '@mpb/artwork-core'
import { SessionToken } from '@mpb/identity-core'
import { ByteSize, err, Instant, NonEmptyString, ok, type Result, Sha256 } from '@mpb/shared'
import { StorefrontError } from '@mpb/storefront-api'
import { StorefrontApi } from '@mpb/storefront-http-api'
import { BrowserPickedFile, FileSlicer, type TransferProgress } from '@mpb/ui-files'
import { describe, expect, it, vi } from 'vitest'
import {
  type BinaryAnswer,
  type BinaryRequest,
  type BinaryUpload,
  HttpClients,
  type NetworkFailure,
} from '../src/index.ts'

/** The HTTP upload transport against scripted exchanges: how it follows an instruction, where the session token goes,
 * progress, retries and error translation.
 */
const base = 'https://api.test'
const token = SessionToken.unsafe('tok-1')
const id = UploadId.unsafe(`upl_${'a'.repeat(32)}`)
const expiresAt = Instant.unsafe('2030-01-01T00:00:00Z')
const bytes = Uint8Array.from({ length: 10 }, (_, i) => i)
const file = BrowserPickedFile.inMemory('art.pdf', bytes)

/** Answers the `POST /uploads` announcement with `instruction`. */
const announcing = (instruction: UploadInstruction) =>
  vi.fn<typeof fetch>(async () => new Response(JSON.stringify(instruction), { status: 201 }))

/** Records every request and answers the n-th with `answer(n)` (reporting the whole body as sent first). */
function scripted(answer: (n: number) => BinaryAnswer | string) {
  const sent: BinaryRequest[] = []
  const binary: BinaryUpload = {
    send: async (request, onProgress): Promise<Result<BinaryAnswer, NetworkFailure>> => {
      sent.push(request)
      const a = answer(sent.length - 1)
      if (typeof a === 'string') return err({ _tag: 'NetworkFailure', detail: a })
      onProgress(request.body.length)
      return ok(a)
    },
  }
  return { binary, sent }
}

const answer = (receipt: UploadReceipt): BinaryAnswer => ({ status: 200, body: JSON.stringify(receipt) })
const stored = (n: number) => answer({ kind: 'partStored', uploadId: id, nextPart: n as never })
const complete = answer({
  kind: 'complete',
  uploadId: id,
  fileName: NonEmptyString.unsafe('art.pdf'),
  sizeBytes: ByteSize.bytes(10),
  sha256: Sha256.digest(bytes),
  format: 'pdf',
})
const inThreeParts = (n: number) => (n < 2 ? stored(n + 1) : complete)
const parts = (url: string = StorefrontApi.uploadParts(id)): UploadInstruction => ({
  kind: 'parts',
  uploadId: id,
  url,
  partSize: ByteSize.bytes(4),
  headers: UploadInstruction.PartHeaders,
  expiresAt,
})

const upload = (
  instruction: UploadInstruction,
  binary: BinaryUpload,
  onProgress: (p: TransferProgress) => void = () => {},
  signal?: AbortSignal,
) =>
  HttpClients.storefrontUploads(base, FileSlicer.inMemory, { fetch: announcing(instruction), binary }).upload(
    token,
    'Original',
    file,
    onProgress,
    signal,
  )
const partsOf = (sent: BinaryRequest[]) => sent.map(s => s.url.at(-1)).join('')

describe('HttpUploadTransport', () => {
  it('announces the file with the bearer token', async () => {
    const fetch = announcing(parts())
    await HttpClients.storefrontUploads(`${base}/`, FileSlicer.inMemory, {
      fetch,
      binary: scripted(inThreeParts).binary,
    }).upload(token, 'Original', file, () => {})
    const [url, init] = fetch.mock.calls[0]!
    expect(url).toBe(`${base}/api/v1/storefront/uploads`)
    expect(init?.headers).toMatchObject({ Authorization: 'Bearer tok-1' })
    expect(JSON.parse(init?.body as string)).toEqual({ purpose: 'Original', fileName: 'art.pdf', sizeBytes: 10 })
  })

  it('sends each part to the resolved API URL with the bearer token and reports progress per part', async () => {
    const { binary, sent } = scripted(inThreeParts)
    const progress: number[] = []
    expect(await upload(parts(), binary, p => progress.push(p.sent))).toEqual(ok(id))
    expect(sent.map(s => s.url)).toEqual([0, 1, 2].map(n => `${base}${StorefrontApi.uploadParts(id)}${n}`))
    expect(sent.map(s => [...s.body])).toEqual([
      [0, 1, 2, 3],
      [4, 5, 6, 7],
      [8, 9],
    ])
    for (const s of sent) {
      expect(s.method).toBe('PUT')
      expect(s.headers).toEqual({ Authorization: 'Bearer tok-1', 'Content-Type': 'application/octet-stream' })
    }
    expect(progress).toEqual([4, 8, 10])
  })

  it('never sends the session token to another host', async () => {
    const url = 'https://storage.example/b/o?sig=1'
    const headers = { 'x-goog-meta': '1' }
    const single = scripted(() => ({ status: 200, body: '' }))
    const direct: UploadInstruction = { kind: 'single', uploadId: id, method: 'PUT', url, headers, expiresAt }
    expect(await upload(direct, single.binary)).toEqual(ok(id))
    expect(single.sent).toEqual([{ method: 'PUT', url, headers, body: bytes }])

    const foreign = scripted(inThreeParts)
    await upload(parts('https://parts.example/u/'), foreign.binary)
    expect(foreign.sent[0]!.url).toBe('https://parts.example/u/0')
    expect(foreign.sent.every(s => !('Authorization' in s.headers))).toBe(true)
  })

  it('re-sends a part once after a network failure; a second failure is Failed', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const flaky = scripted(n => [stored(1), 'connection reset', stored(2), complete][n]!)
    expect(await upload(parts(), flaky.binary)).toEqual(ok(id))
    expect(partsOf(flaky.sent)).toBe('0112')
    const down = scripted(() => 'offline')
    expect(await upload(parts(), down.binary)).toEqual(err({ _tag: 'Failed' }))
    expect(down.sent).toHaveLength(2)
    warn.mockRestore()
  })

  it("a last part whose answer was lost is sent again and completes with the server's repeated receipt", async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const lossy = scripted(n => [stored(1), stored(2), 'connection reset after the body was sent', complete][n]!)
    const progress: number[] = []
    expect(await upload(parts(), lossy.binary, p => progress.push(p.sent))).toEqual(ok(id))
    expect(partsOf(lossy.sent)).toBe('0122')
    expect(lossy.sent.slice(2).map(s => [...s.body])).toEqual([
      [8, 9],
      [8, 9],
    ])
    expect(progress.at(-1)).toBe(10)
    warn.mockRestore()
  })

  it("translates the API's error envelope; other failures are Failed", async () => {
    const error: StorefrontError = {
      _tag: 'ArtworkFailure',
      error: { _tag: 'FileRejected', reason: { _tag: 'UnsupportedFormat', allowed: ['pdf'] } },
    }
    const envelope = { status: 415, body: JSON.stringify({ message: StorefrontError.message(error), error }) }
    expect(await upload(parts(), scripted(() => envelope).binary)).toEqual(
      err({ _tag: 'UnsupportedFormat', allowed: ['pdf'] }),
    )
    expect(await upload(parts(), scripted(() => ({ status: 429, body: 'slow down' })).binary)).toEqual(
      err({ _tag: 'Failed' }),
    )
  })

  it('stops between parts once aborted and rejects with the reason', async () => {
    const aborter = new AbortController()
    const { binary, sent } = scripted(inThreeParts)
    const uploading = upload(parts(), binary, () => aborter.abort(new Error('cancelled')), aborter.signal)
    await expect(uploading).rejects.toThrow('cancelled')
    expect(sent).toHaveLength(1)
  })
})
