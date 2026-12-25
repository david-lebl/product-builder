import { UploadId } from '@mpb/artwork-core'
import { SessionToken } from '@mpb/identity-core'
import { ByteSize, err, ok, type Result } from '@mpb/shared'
import { BrowserPickedFile, type TransferProgress, type UploadIssue, type UploadTransport } from '@mpb/ui-files'
import { Loaders } from '@mpb/ui-kit'
import { describe, expect, it, onTestFinished, vi } from 'vitest'
import { FileUploads } from '../src/index.ts'

type Transfer = {
  name: string
  signal: AbortSignal | undefined
  report: (sent: number) => void
  finish: (result: Result<UploadId, UploadIssue>) => void
}

const file = (name: string) => BrowserPickedFile.inMemory(name, new Uint8Array(100), 'application/pdf')
const token = ok(SessionToken.unsafe('token'))
/** Lets the queued loads start and finished steps continue. */
const turn = () => new Promise(resolve => setTimeout(resolve, 0))

function page() {
  const transfers: Transfer[] = []
  const transport: UploadTransport = {
    upload: (_token, _purpose, picked, onProgress: (p: TransferProgress) => void, signal) =>
      new Promise(finish =>
        transfers.push({
          name: picked.fileName,
          signal,
          report: sent => onProgress({ sent: ByteSize.bytes(sent), total: picked.size }),
          finish,
        }),
      ),
  }
  const loaders = new Loaders()
  onTestFinished(() => loaders.close())
  const uploads = new FileUploads<string, { zone: string; note?: string }>(t => t.zone)
  const claim = vi.fn(async (): Promise<Result<void, UploadIssue>> => ok())
  return { transfers, transport, loaders, uploads, claim }
}

describe('FileUploads', () => {
  it('goes from progress over verification to done, claiming the finished upload', async () => {
    const { transfers, transport, loaders, uploads, claim } = page()
    uploads.run(loaders, transport, () => token, claim)
    const zone = uploads.zone({ zone: 'front', note: 'x' })
    expect(zone.state()).toEqual({ _tag: 'Idle' })
    zone.pick(file('a.pdf'))
    await turn()
    transfers[0]!.report(40)
    expect(zone.state()).toMatchObject({ _tag: 'Uploading', progress: { sent: 40, total: 100 } })
    expect(zone.file()?.fileName).toBe('a.pdf')
    transfers[0]!.report(100)
    expect(zone.state()._tag).toBe('Verifying')
    const id = UploadId.random()
    transfers[0]!.finish(ok(id))
    await loaders.settled()
    expect(claim).toHaveBeenCalledExactlyOnceWith(
      expect.objectContaining({ target: { zone: 'front', note: 'x' } }),
      id,
      expect.any(AbortSignal),
    )
    expect(uploads.stateOf({ zone: 'front' })._tag).toBe('Done')
  })

  it('uploads zones in parallel, while a new file replaces only its own zone’s upload', async () => {
    const { transfers, transport, loaders, uploads, claim } = page()
    uploads.run(loaders, transport, () => token, claim)
    uploads.pick({ zone: 'front' }, file('a.pdf'))
    uploads.pick({ zone: 'back' }, file('b.pdf'))
    await turn()
    uploads.pick({ zone: 'front' }, file('c.pdf'))
    await turn()
    expect(transfers.map(t => [t.name, t.signal?.aborted])).toEqual([
      ['a.pdf', true],
      ['b.pdf', false],
      ['c.pdf', false],
    ])
    // A late answer of the replaced upload changes nothing.
    transfers[0]!.report(99)
    transfers[0]!.finish(ok(UploadId.random()))
    await turn()
    expect(claim).not.toHaveBeenCalled()
    expect(uploads.file('front')?.fileName).toBe('c.pdf')
    expect(uploads.state('front')).toMatchObject({ _tag: 'Uploading', progress: { sent: 0 } })
    transfers[1]!.finish(ok(UploadId.random()))
    transfers[2]!.finish(ok(UploadId.random()))
    await loaders.settled()
    expect(claim).toHaveBeenCalledTimes(2)
  })

  it('returns a cancelled zone to idle without claiming', async () => {
    const { transfers, transport, loaders, uploads, claim } = page()
    uploads.run(loaders, transport, () => token, claim)
    uploads.pick({ zone: 'front' }, file('a.pdf'))
    uploads.pick({ zone: 'back' }, file('b.pdf'))
    await turn()
    uploads.cancel('front')
    expect(uploads.state('front')._tag).toBe('Idle')
    await turn()
    expect(transfers[0]!.signal?.aborted).toBe(true)
    expect(uploads.state('back')._tag).toBe('Uploading')
    uploads.cancelAll()
    expect(uploads.state('back')._tag).toBe('Idle')
    for (const t of transfers) t.finish(ok(UploadId.random()))
    await loaders.settled()
    expect(claim).not.toHaveBeenCalled()
  })

  it('reports why a session, a transfer or a claim failed, and retries the same file', async () => {
    const { transfers, transport, loaders, uploads, claim } = page()
    const signedOut = err<UploadIssue>({ _tag: 'SignInRequired' })
    let session: Result<SessionToken, UploadIssue> = signedOut
    uploads.run(loaders, transport, () => session, claim)
    const picked = file('a.pdf')
    const again = async () => {
      uploads.pick({ zone: 'front' }, picked)
      await turn()
    }
    await again()
    expect(uploads.state('front')).toEqual({ _tag: 'Failed', issue: { _tag: 'SignInRequired' } })
    expect(transfers).toHaveLength(0)

    session = token
    await again()
    transfers[0]!.finish(err({ _tag: 'Interrupted' }))
    await loaders.settled()
    expect(uploads.state('front')).toEqual({ _tag: 'Failed', issue: { _tag: 'Interrupted' } })

    claim.mockResolvedValueOnce(err({ _tag: 'Locked' }))
    await again()
    transfers[1]!.finish(ok(UploadId.random()))
    await loaders.settled()
    expect(uploads.state('front')).toEqual({ _tag: 'Failed', issue: { _tag: 'Locked' } })
  })
})
