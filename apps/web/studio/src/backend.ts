import type { AssetId, DesignError, ImageAsset } from '@mpb/design-core'
import { AuthSession, type SessionToken } from '@mpb/identity-core'
import { type AsyncResult, Bytes, err, FileFormat, GuestId, ok, Result, Shopper } from '@mpb/shared'
import { ShopperSession, StorefrontError, type StorefrontFacade } from '@mpb/storefront-api'
import { BrowserPickedFile, type UploadTransport } from '@mpb/ui-files'
import type { AssetUploader, DesignSync, PushOutcome } from '@mpb/ui-studio'

/** The storefront's session, kept by the page (the storefront page shares it). */
export type SavedSession = { get(): SessionToken | undefined; set(token: SessionToken): void }

export type BackendPorts = {
  client: StorefrontFacade
  uploads: UploadTransport
  session: SavedSession
  /** Guest identity of this browser, should the session have no shopper. */
  deviceId: string
  /** Original bytes of a photo stored on this device. */
  localPhoto: (id: AssetId) => Promise<Blob | undefined>
}

/** What the editor needs from the server, bound to one shopper session. */
export type Backend = {
  shopper: Shopper
  sync: DesignSync
  uploader: AssetUploader
  /** Downloads a photo uploaded from another device; `undefined` when it cannot be read. */
  fetchPhoto: (asset: ImageAsset) => Promise<Blob | undefined>
}

const designErrorOf = (e: StorefrontError): DesignError =>
  e._tag === 'DesignFailure' ? e.error : { _tag: 'StorageUnavailable', detail: StorefrontError.message(e) }

function designSync(client: StorefrontFacade, token: SessionToken): DesignSync {
  return {
    async push({ project, syncedRevision }): AsyncResult<PushOutcome, DesignError> {
      const { id, name, document } = project
      const conflict = async (): AsyncResult<PushOutcome, DesignError> => {
        const remote = await client.getDesign(token, id)
        return remote.ok ? ok({ _tag: 'Conflict', remote: remote.value }) : err(designErrorOf(remote.error))
      }
      if (syncedRevision !== undefined) {
        const saved = await client.saveDesign(token, id, syncedRevision, name, document)
        if (saved.ok) return ok({ _tag: 'Synced', project: saved.value })
        const error = designErrorOf(saved.error)
        if (error._tag === 'RevisionConflict') return conflict()
        // Deleted on the server but still edited here: store it again.
        if (error._tag !== 'NotFound') return err(error)
      }
      const created = await client.createDesign(token, id, name, document)
      if (created.ok) return ok({ _tag: 'Synced', project: created.value })
      const error = designErrorOf(created.error)
      return error._tag === 'AlreadyExists' ? conflict() : err(error)
    },
    list: async () => Result.mapError(await client.listMyDesigns(token), designErrorOf),
    pull: async id => Result.mapError(await client.getDesign(token, id), designErrorOf),
    delete: async id => Result.mapError(await client.deleteDesign(token, id), designErrorOf),
  }
}

const assetUploader = ({ client, uploads, localPhoto }: BackendPorts, token: SessionToken): AssetUploader => ({
  check: async sha256s => Result.mapError(await client.checkDesignAssets(token, sha256s), StorefrontError.message),
  async upload(asset) {
    const blob = await localPhoto(asset.id)
    if (!blob) return err(`Local bytes for '${asset.fileName}' not found`)
    const bytes = new Uint8Array(await blob.arrayBuffer())
    const file = BrowserPickedFile.inMemory(asset.fileName, bytes, asset.mimeType)
    const uploaded = await uploads.upload(token, 'DesignAsset', file, () => {})
    if (!uploaded.ok) return err(`Upload of '${asset.fileName}' failed: ${uploaded.error._tag}`)
    const record = await client.registerDesignAsset(token, uploaded.value, asset.pixelWidth, asset.pixelHeight)
    return Result.mapError(record, StorefrontError.message)
  },
})

/** Resumes the shopper's session (or starts a guest one) and binds the design endpoints to it. `undefined` when the
 * server cannot be reached: the studio then works on this device only.
 */
export async function connectBackend(ports: BackendPorts): Promise<Backend | undefined> {
  const { client, session, deviceId } = ports
  const resolveSession = async (): Promise<ShopperSession> => {
    const saved = session.get()
    const current = saved && (await client.currentSession(saved))
    if (current?.ok) return current.value
    const fresh = await client.startSession()
    session.set(ShopperSession.token(fresh))
    return fresh
  }
  try {
    const resumed = await resolveSession()
    const token = ShopperSession.token(resumed)
    return {
      shopper: AuthSession.shopper(resumed.session) ?? Shopper.Guest(GuestId.unsafe(deviceId)),
      sync: designSync(client, token),
      uploader: assetUploader(ports, token),
      async fetchPhoto(asset) {
        try {
          const opened = await client.openDesignAsset(token, asset.id)
          if (!opened.ok) return undefined
          const [record, content] = opened.value
          return new Blob([await Bytes.collect(content.body)], { type: FileFormat.mimeType(record.format) })
        } catch {
          return undefined
        }
      },
    }
  } catch (e) {
    console.warn('Design Studio works offline:', e)
    return undefined
  }
}

/** The API base URL to use: the one the host page passed as `?api=`, else the page's own configuration; absent means
 * offline. The session token is sent there, so a link must not be able to name a foreign server: `requested` counts only
 * when it is on this page's origin or was passed by a same-origin host page (`trustedHost`).
 */
export function apiBaseUrl(
  requested: string | undefined,
  configured: string | undefined,
  pageUrl: string,
  trustedHost: boolean,
): string | undefined {
  if (requested === undefined || requested === configured || trustedHost) return requested ?? configured
  const sameOrigin = URL.canParse(requested, pageUrl) && new URL(requested, pageUrl).origin === new URL(pageUrl).origin
  return sameOrigin ? requested : configured
}
