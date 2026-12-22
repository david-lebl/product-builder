import { type AssetId, AssetStorage, type DesignAssetRecord, DesignDocument, DesignOps } from '@mpb/design-core'
import { Result, Sha256Digest } from '@mpb/shared'
import { type Ref, ref, run } from '@mpb/ui-kit'
import type { AssetUploader, AssetUploadStatus } from '../editor-models.ts'
import { attempt } from './design-library.ts'
import { createSerial } from './serial.ts'

const Concurrency = 2

/** Background upload of the photos the design uses (`DeviceOnly` originals), skipping content the server already has.
 * One run at a time, so a background trigger and `complete` never upload the same photo twice.
 */
export class AssetUploads {
  readonly status: Ref<AssetUploadStatus> = ref<AssetUploadStatus>({ _tag: 'Idle' })
  readonly #uploader: AssetUploader | undefined
  readonly #doc: Ref<DesignDocument>
  readonly #onUploaded: () => void
  readonly #failed = new Set<AssetId>()
  readonly #serial = createSerial()

  constructor(uploader: AssetUploader | undefined, doc: Ref<DesignDocument>, onUploaded: () => void) {
    this.#uploader = uploader
    this.#doc = doc
    this.#onUploaded = onUploaded
  }

  /** Whether the design uses photos the server does not have yet (never without an uploader). */
  get pending(): boolean {
    return this.#uploader !== undefined && DesignDocument.pendingUploads(this.#doc.peek()).length > 0
  }

  /** Uploads what is pending in the background. */
  start(): void {
    if (this.pending) run(() => this.upload())
  }

  /** Starts over for a newly opened document. */
  reset(): void {
    const doc = this.#doc.peek()
    this.#failed.clear()
    const synced = this.#uploader && !this.pending && DesignDocument.usedAssetIds(doc).length > 0
    this.status.set({ _tag: synced ? 'Synced' : 'Idle' })
  }

  async upload(retryFailed = false): Promise<void> {
    const uploader = this.#uploader
    if (uploader) await this.#serial(() => this.#uploadAll(uploader, retryFailed))
  }

  async #uploadAll(uploader: AssetUploader, retryFailed: boolean): Promise<void> {
    if (retryFailed) this.#failed.clear()
    const todo = DesignDocument.pendingUploads(this.#doc.peek()).filter(a => !this.#failed.has(a.id))
    if (todo.length === 0) {
      this.#settle()
      return
    }
    let done = 0
    const progress = () => this.status.set({ _tag: 'Uploading', done, total: todo.length })
    const uploaded = (id: AssetId, record: DesignAssetRecord) => {
      done += 1
      this.#doc.update(d => DesignOps.updateAssetStorage(d, id, AssetStorage.Uploaded(record.storageKey)))
    }
    progress()

    const digests = new Map(
      todo.flatMap(a => {
        const digest = a.sha256 === undefined ? undefined : Result.toOption(Sha256Digest.of(a.sha256))
        return digest ? [[a.id, digest] as const] : []
      }),
    )
    const known = digests.size > 0 ? await attempt(() => uploader.check([...digests.values()])) : undefined
    const remaining = todo.filter(asset => {
      const digest = digests.get(asset.id)
      const record = known?.ok && digest ? known.value[digest] : undefined
      if (record) uploaded(asset.id, record)
      return !record
    })
    progress()

    for (let i = 0; i < remaining.length; i += Concurrency)
      await Promise.all(
        remaining.slice(i, i + Concurrency).map(async asset => {
          const result = await attempt(() => uploader.upload(asset))
          if (!result.ok) {
            this.#failed.add(asset.id)
            return
          }
          uploaded(asset.id, result.value)
          progress()
        }),
      )
    if (!this.#settle()) this.status.set({ _tag: 'Idle' })
    if (done > 0) this.#onUploaded()
  }

  /** Shows the outcome when there is one; `false` while photos are still waiting or none is used. */
  #settle(): boolean {
    const doc = this.#doc.peek()
    const used = DesignDocument.usedAssetIds(doc)
    const failedCount = used.filter(id => this.#failed.has(id)).length
    if (failedCount > 0) this.status.set({ _tag: 'Failed', failedCount })
    else if (used.length > 0 && !this.pending) this.status.set({ _tag: 'Synced' })
    else return false
    return true
  }
}
