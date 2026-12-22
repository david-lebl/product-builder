import { type AssetId, decodeProject, type ImageAsset } from '@mpb/design-core'
import type { DesignId } from '@mpb/shared'
import {
  type AssetResolver,
  createInMemoryDesignStore,
  type DesignStore,
  type LocalDesign,
  newestFirst,
} from '../editor-models.ts'

const DbName = 'mpbuilder-design-studio'
const DbVersion = 1
type StoreName = 'designs' | 'assets'

/** Stored rows; the design itself is JSON, so its format evolves with [[decodeProject]], not with the database. */
type DesignRow = { id: string; json: string; syncedRevision: number | null; pendingPush: boolean; updatedAt: number }
type AssetRow = {
  id: string
  /** Original photo bytes, never downscaled: print needs the full resolution. */
  blob: Blob
  mime: string
  name: string
  width: number
  height: number
  size: number
  sha256: string | null
}

const result = <A>(request: IDBRequest<A>): Promise<A> =>
  new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })

function available(): boolean {
  try {
    // Reading the property throws in some locked-down contexts.
    return Boolean(globalThis.indexedDB)
  } catch {
    return false
  }
}

let database: Promise<IDBDatabase> | undefined

function open(): Promise<IDBDatabase> {
  if (!database) {
    const request = indexedDB.open(DbName, DbVersion)
    request.onupgradeneeded = () => {
      const db = request.result
      const stores: readonly StoreName[] = ['designs', 'assets']
      for (const name of stores) if (!db.objectStoreNames.contains(name)) db.createObjectStore(name, { keyPath: 'id' })
    }
    database = result(request)
  }
  return database
}

/** Runs one read request. */
async function read<A>(store: StoreName, op: (s: IDBObjectStore) => IDBRequest<A>): Promise<A> {
  return result(op((await open()).transaction(store, 'readonly').objectStore(store)))
}

/** Runs one write request; done once the transaction is committed (a full disk only shows then). */
async function write(store: StoreName, op: (s: IDBObjectStore) => IDBRequest): Promise<void> {
  const tx = (await open()).transaction(store, 'readwrite')
  await new Promise<void>((resolve, reject) => {
    tx.oncomplete = () => resolve()
    tx.onabort = () => reject(tx.error)
    op(tx.objectStore(store))
  })
}

// ── Designs ──────────────────────────────────────────────────────────────────

function decodeRow(row: DesignRow | undefined): LocalDesign | undefined {
  if (!row) return undefined
  const project = decodeProject(row.json)
  if (!project.ok) {
    console.warn(`Skipping unreadable design ${row.id}: ${project.error}`)
    return undefined
  }
  return { project: project.value, syncedRevision: row.syncedRevision ?? undefined, pendingPush: row.pendingPush }
}

const designStore: DesignStore = {
  list: async () => {
    const rows: DesignRow[] = await read('designs', s => s.getAll())
    return newestFirst(rows.flatMap(row => decodeRow(row) ?? []))
  },
  load: async (id: DesignId) => decodeRow(await read('designs', s => s.get(id))),
  save: ({ project, syncedRevision, pendingPush }) => {
    const row: DesignRow = {
      id: project.id,
      json: JSON.stringify(project),
      syncedRevision: syncedRevision ?? null,
      pendingPush,
      updatedAt: Date.parse(project.updatedAt),
    }
    return write('designs', s => s.put(row))
  },
  delete: id => write('designs', s => s.delete(id)),
}

// ── Photo blobs ──────────────────────────────────────────────────────────────

const urls = new Map<AssetId, string>()

/** A displayable URL of the photo, created once per asset and page visit. */
function objectUrl(id: AssetId, blob: Blob): string {
  const url = urls.get(id) ?? URL.createObjectURL(blob)
  urls.set(id, url)
  return url
}

async function putAsset(asset: ImageAsset, blob: Blob): Promise<void> {
  if (!available()) return
  const row: AssetRow = {
    id: asset.id,
    blob,
    mime: asset.mimeType,
    name: asset.fileName,
    width: asset.pixelWidth,
    height: asset.pixelHeight,
    size: asset.sizeBytes,
    sha256: asset.sha256 ?? null,
  }
  await write('assets', s => s.put(row))
}

async function getAssetBlob(id: AssetId): Promise<Blob | undefined> {
  if (!available()) return undefined
  const row: AssetRow | undefined = await read('assets', s => s.get(id))
  return row?.blob
}

/** Resolves assets from this device first; photos uploaded from another one are fetched with `fetchRemote` and kept. */
const assetResolverWithRemote = (fetchRemote: (asset: ImageAsset) => Promise<Blob | undefined>): AssetResolver => ({
  resolve: async asset => {
    if (asset.storage._tag === 'Builtin') return asset.storage.url
    const known = urls.get(asset.id)
    if (known !== undefined) return known
    const local = await getAssetBlob(asset.id)
    if (local) return objectUrl(asset.id, local)
    if (asset.storage._tag !== 'Uploaded') return undefined
    const remote = await fetchRemote(asset)
    if (!remote) return undefined
    // Only a cache here: a full disk must not hide the photo.
    await putAsset(asset, remote).catch(e => console.warn('Photo could not be cached:', e))
    return objectUrl(asset.id, remote)
  },
})

/** Browser persistence of the Visual Editor in IndexedDB (database `mpbuilder-design-studio`): designs and original
 * photo bytes. Not `localStorage`, because photos are many megabytes; survives reloads and works offline.
 * Content-addressed asset ids make adding the same photo again free.
 */
export const IndexedDbStores = {
  available,
  /** Falls back to memory where IndexedDB is missing (some private modes): designs then last for the visit. */
  designStore: (): DesignStore => (available() ? designStore : createInMemoryDesignStore()),
  objectUrl,
  putAsset,
  getAssetBlob,
  assetResolver: assetResolverWithRemote(async () => undefined),
  assetResolverWithRemote,
}
