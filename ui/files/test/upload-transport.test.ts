import { PartNumber, UploadId, type UploadTicket } from '@mpb/artwork-core'
import { SessionToken } from '@mpb/identity-core'
import { ByteSize, Bytes, err, Instant, NonEmptyString, ok, Sha256Digest } from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import {
  type BeginUpload,
  BrowserPickedFile,
  FileSlicer,
  PickedFileHandle,
  type ReceiveUpload,
  TransferProgress,
  UploadIssue,
  UploadTransport,
} from '../src/index.ts'

const token = SessionToken.unsafe('token')
const id = UploadId.random()
const file = BrowserPickedFile.inMemory('art.pdf', new Uint8Array([1, 2, 3, 4, 5]), 'application/pdf')
const ticket = (size: ByteSize, target: UploadTicket['target']): UploadTicket => ({
  id,
  target,
  size,
  expiresAt: Instant.unsafe('2026-01-01T00:00:00Z'),
})
const throughApi: BeginUpload = async (_t, _p, _n, size) =>
  ok(ticket(size, { _tag: 'ThroughApi', partSize: ByteSize.bytes(2) }))

/** A server that stores parts and completes after the third one. */
function server() {
  const received: number[][] = []
  const receive: ReceiveUpload = async (_t, uploadId, part, body) => {
    received.push([...(await Bytes.collect(body))])
    if (part < 2) return ok({ _tag: 'PartStored', id: uploadId, next: PartNumber.next(part) })
    const content = { format: 'pdf' as const, size: file.size, sha256: Sha256Digest.unsafe('0'.repeat(64)) }
    return ok({ _tag: 'Complete', upload: { id: uploadId, fileName: NonEmptyString.unsafe('art.pdf'), content } })
  }
  return { received, receive }
}

describe('UploadTransport.inProcess', () => {
  it('sends the file part by part and reports progress after each', async () => {
    const { received, receive } = server()
    const progress: number[] = []
    const transport = UploadTransport.inProcess(throughApi, receive, FileSlicer.inMemory)
    const result = await transport.upload(token, 'Original', file, p => progress.push(TransferProgress.percent(p)))
    expect(result).toEqual(ok(id))
    expect(received).toEqual([[1, 2], [3, 4], [5]])
    expect(progress).toEqual([0, 40, 80, 100])
  })

  it('refuses a direct-to-store ticket and unreadable picked files', async () => {
    const { receive } = server()
    const direct: BeginUpload = async (_t, _p, _n, size) =>
      ok(
        ticket(size, {
          _tag: 'Direct',
          request: { method: 'PUT', url: 'https://s3', headers: {}, expiresAt: Instant.now() },
        }),
      )
    const viaStore = UploadTransport.inProcess(direct, receive, FileSlicer.inMemory)
    expect(await viaStore.upload(token, 'Original', file, () => {})).toEqual(err({ _tag: 'TransferUnsupported' }))
    const picked: BrowserPickedFile = { ...file, source: { _tag: 'Picked', handle: PickedFileHandle.of(1) } }
    const viaApi = UploadTransport.inProcess(throughApi, receive, FileSlicer.inMemory)
    expect(await viaApi.upload(token, 'Original', picked, () => {})).toEqual(err({ _tag: 'Unreadable' }))
  })

  it('an empty file has no part to send', async () => {
    const transport = UploadTransport.inProcess(throughApi, server().receive, FileSlicer.inMemory)
    const empty = BrowserPickedFile.inMemory('empty.pdf', new Uint8Array())
    expect(await transport.upload(token, 'Original', empty, () => {})).toEqual(err({ _tag: 'Empty' }))
  })

  it('aborting stops sending further parts', async () => {
    const { received, receive } = server()
    const abort = new AbortController()
    const transport = UploadTransport.inProcess(throughApi, receive, FileSlicer.inMemory)
    const upload = transport.upload(token, 'Original', file, p => p.sent > 0 && abort.abort(), abort.signal)
    await expect(upload).rejects.toMatchObject({ name: 'AbortError' })
    expect(received).toHaveLength(1)
  })
})

describe('picked files', () => {
  it('knows images and names nameless files', () => {
    expect(BrowserPickedFile.isImage(file)).toBe(false)
    expect(BrowserPickedFile.isImage({ ...file, mediaTypeHint: 'image/png' })).toBe(true)
    expect(BrowserPickedFile.uploadName({ ...file, fileName: '  ' })).toBe('upload')
  })

  it('reads only ranges inside an in-memory file', async () => {
    const read = (offset: number, length: number) => FileSlicer.inMemory.slice(file.source, offset, length)
    expect(await read(3, 2)).toEqual(ok(new Uint8Array([4, 5])))
    expect(await read(4, 2)).toEqual(err({ _tag: 'Unreadable' }))
    expect(await read(-1, 2)).toEqual(err({ _tag: 'Unreadable' }))
  })
})

describe('UploadIssue', () => {
  it('explains facade errors without leaking server text', () => {
    const tooLarge = { _tag: 'FileTooLarge', size: ByteSize.mib(9), max: ByteSize.mib(5) } as const
    expect(UploadIssue.fromStorefront({ _tag: 'ArtworkFailure', error: tooLarge })).toEqual({
      _tag: 'TooLarge',
      max: ByteSize.mib(5),
    })
    expect(
      UploadIssue.fromArtwork({
        _tag: 'FileRejected',
        reason: { _tag: 'SizeMismatch', declared: ByteSize.kib(2), received: ByteSize.kib(1) },
      }),
    ).toEqual({ _tag: 'Interrupted' })
    expect(UploadIssue.fromStorefront({ _tag: 'NotAShopperSession' })).toEqual({ _tag: 'SignInRequired' })
    expect(UploadIssue.fromBackoffice({ _tag: 'Forbidden', requiredRoles: [], actualRoles: [] })).toEqual({
      _tag: 'NotAllowed',
    })
  })
})
