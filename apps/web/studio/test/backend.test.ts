import { UploadId } from '@mpb/artwork-core'
import {
  AssetId,
  AssetStorage,
  type DesignAssetRecord,
  type DesignError,
  type DesignProject,
  DesignStatus,
  DesignTemplates,
  type ImageAsset,
} from '@mpb/design-core'
import { SessionToken } from '@mpb/identity-core'
import { type BlobContent, Bytes, DesignId, err, GuestId, Instant, ok, Shopper } from '@mpb/shared'
import type { ShopperSession, StorefrontError, StorefrontFacade } from '@mpb/storefront-api'
import type { UploadTransport } from '@mpb/ui-files'
import { describe, expect, it, vi } from 'vitest'
import { apiBaseUrl, type Backend, type BackendPorts, connectBackend } from '../src/backend.ts'

const guestId = GuestId.unsafe('g-1')
const guest = Shopper.Guest(guestId)
const token = (raw: string) => SessionToken.unsafe(raw.padEnd(43, 'x'))
const sessionOf = (t: SessionToken): ShopperSession => ({
  session: {
    token: t,
    subject: { _tag: 'Guest', guestId },
    issuedAt: Instant.unsafe('2026-12-08T10:00:00Z'),
    expiresAt: Instant.unsafe('2026-12-09T10:00:00Z'),
  },
})
const project: DesignProject = {
  id: DesignId.unsafe('d-1'),
  name: 'Cards',
  owner: guest,
  document: DesignTemplates.instantiate(DesignTemplates.find('bc-classic')!, { language: 'En', year: 2027 }),
  revision: 3,
  status: DesignStatus.Draft,
  createdAt: Instant.unsafe('2026-12-08T10:00:00Z'),
  updatedAt: Instant.unsafe('2026-12-08T10:00:00Z'),
}
const designFailure = (error: DesignError) => err<StorefrontError>({ _tag: 'DesignFailure', error })

/** A facade with only the endpoints a test needs. */
const facade = (endpoints: Partial<StorefrontFacade>) =>
  ({ startSession: async () => sessionOf(token('fresh')), ...endpoints }) as StorefrontFacade

function connect(endpoints: Partial<StorefrontFacade>, ports: Partial<BackendPorts> = {}) {
  const uploads: UploadTransport = { upload: async () => ok(UploadId.unsafe('up-1')) }
  const session = { get: () => undefined, set: vi.fn() }
  const localPhoto = async () => undefined
  return connectBackend({ client: facade(endpoints), uploads, session, deviceId: 'dev', localPhoto, ...ports })
}
const connected = async (...args: Parameters<typeof connect>): Promise<Backend> => (await connect(...args))!

describe('session', () => {
  it('resumes the saved session, or starts and saves a new one', async () => {
    const set = vi.fn()
    const saved = { get: () => token('saved'), set }
    const resumed = await connected({ currentSession: async t => ok(sessionOf(t)) }, { session: saved })
    expect(resumed.shopper).toEqual(guest)
    expect(set).not.toHaveBeenCalled()

    const expired = async () => err<StorefrontError>({ _tag: 'NotAShopperSession' })
    await connected({ currentSession: expired }, { session: saved })
    expect(set).toHaveBeenCalledExactlyOnceWith(token('fresh'))
  })

  it('works offline when the server cannot be reached', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const down = async () => {
      throw new Error('down')
    }
    expect(await connect({ startSession: down })).toBeUndefined()
    warn.mockRestore()
  })
})

describe('design sync', () => {
  const stored = { ...project, revision: 4 }
  const synced = { _tag: 'Synced', project: stored }
  const conflict = { _tag: 'Conflict', remote: stored }
  const get = { getDesign: async () => ok(stored) }
  const create = { createDesign: async () => ok(stored) }
  const push = async (endpoints: Partial<StorefrontFacade>, syncedRevision?: number) =>
    (await connected(endpoints)).sync.push({ project, syncedRevision, pendingPush: true })

  it('creates a new design and saves a known one', async () => {
    expect(await push(create)).toEqual(ok(synced))
    const saveDesign = vi.fn(async () => ok(stored))
    expect(await push({ saveDesign }, 3)).toEqual(ok(synced))
    expect(saveDesign).toHaveBeenCalledWith(token('fresh'), project.id, 3, 'Cards', project.document)
  })

  it('returns the server copy on a conflict', async () => {
    const exists = async () => designFailure({ _tag: 'AlreadyExists', id: project.id })
    expect(await push({ createDesign: exists, ...get })).toEqual(ok(conflict))
    const moved = async () => designFailure({ _tag: 'RevisionConflict', id: project.id, expected: 3, actual: 4 })
    expect(await push({ saveDesign: moved, ...get }, 3)).toEqual(ok(conflict))
  })

  it('stores a design again that the server no longer has', async () => {
    const gone = async () => designFailure({ _tag: 'NotFound', id: project.id })
    expect(await push({ saveDesign: gone, ...create }, 3)).toEqual(ok(synced))
  })

  it('reports other failures as design errors', async () => {
    const refused = async () => err<StorefrontError>({ _tag: 'NotAShopperSession' })
    expect(await push({ createDesign: refused })).toMatchObject({ error: { _tag: 'StorageUnavailable' } })
    const locked = async () => designFailure({ _tag: 'NotEditable', id: project.id })
    expect(await push({ saveDesign: locked }, 3)).toMatchObject({ error: { _tag: 'NotEditable' } })
  })
})

describe('photos', () => {
  const asset: ImageAsset = {
    id: AssetId.unsafe('img-1'),
    fileName: 'a.png',
    mimeType: 'image/png',
    pixelWidth: 1600,
    pixelHeight: 1200,
    sizeBytes: 3,
    storage: AssetStorage.DeviceOnly,
  }
  const record = { id: asset.id, format: 'png' } as DesignAssetRecord
  const bytes = Uint8Array.of(1, 2, 3)

  it('uploads the stored original and registers it', async () => {
    const upload = vi.fn<UploadTransport['upload']>(async () => ok(UploadId.unsafe('up-1')))
    const registerDesignAsset = vi.fn(async () => ok(record))
    const localPhoto = async () => new Blob([bytes])
    const { uploader } = await connected({ registerDesignAsset }, { uploads: { upload }, localPhoto })
    expect(await uploader.upload(asset)).toEqual(ok(record))
    expect(upload.mock.calls[0]).toMatchObject([
      token('fresh'),
      'DesignAsset',
      { fileName: 'a.png', size: 3, source: { bytes } },
      expect.any(Function),
    ])
    expect(registerDesignAsset).toHaveBeenCalledWith(token('fresh'), 'up-1', 1600, 1200)
  })

  it('explains photos that cannot be uploaded', async () => {
    expect(await (await connected({})).uploader.upload(asset)).toEqual(err("Local bytes for 'a.png' not found"))
    const uploads: UploadTransport = { upload: async () => err({ _tag: 'Interrupted' }) }
    const { uploader } = await connected({}, { uploads, localPhoto: async () => new Blob([bytes]) })
    expect(await uploader.upload(asset)).toMatchObject({ ok: false })
  })

  it('downloads photos of another device', async () => {
    const content = { body: Bytes.streamOf(bytes) } as Partial<BlobContent> as BlobContent
    const { fetchPhoto } = await connected({ openDesignAsset: async () => ok([record, content]) })
    const blob = await fetchPhoto(asset)
    expect(blob?.type).toBe('image/png')
    expect(new Uint8Array(await blob!.arrayBuffer())).toEqual(bytes)
  })
})

describe('apiBaseUrl', () => {
  const page = 'https://shop.example/editor/index.html'
  it('sends the session only to servers the page or its same-origin host names', () => {
    expect(apiBaseUrl(undefined, undefined, page, false)).toBeUndefined()
    expect(apiBaseUrl(undefined, 'https://api.example', page, false)).toBe('https://api.example')
    expect(apiBaseUrl('https://shop.example', undefined, page, false)).toBe('https://shop.example')
    expect(apiBaseUrl('https://api.example', undefined, page, true)).toBe('https://api.example')
    expect(apiBaseUrl('https://evil.example', undefined, page, false)).toBeUndefined()
    expect(apiBaseUrl('https://evil.example', 'https://api.example', page, false)).toBe('https://api.example')
  })
})
