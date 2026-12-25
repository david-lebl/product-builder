import { AssetId, AssetStorage, type ImageAsset, type Point } from '@mpb/design-core'
import { run } from '@mpb/ui-kit'
import type { EditorController } from '../editor-controller.ts'
import { loadImage } from './canvas-raster.ts'
import { IndexedDbStores } from './indexed-db-stores.ts'

const AcceptedTypes = ['image/jpeg', 'image/png', 'image/webp', 'image/svg+xml']
/** Size assumed for SVGs without `width` / `height`: any will do, they scale. */
const UnknownSize = 1000

const isSvg = (file: File): boolean => file.name.toLowerCase().endsWith('.svg')
const isAccepted = (file: File): boolean => AcceptedTypes.includes(file.type) || isSvg(file)
const mimeOf = (file: File): string => file.type || (isSvg(file) ? 'image/svg+xml' : 'application/octet-stream')

/** Hex SHA-256 of the file; `undefined` on insecure (plain HTTP) origins, which have no Web Crypto. */
async function sha256(file: File): Promise<string | undefined> {
  const subtle: SubtleCrypto | undefined = globalThis.crypto?.subtle
  if (!subtle) return undefined
  const digest = new Uint8Array(await subtle.digest('SHA-256', await file.arrayBuffer()))
  return Array.from(digest, b => b.toString(16).padStart(2, '0')).join('')
}

const randomText = (): string => Math.random().toString(36).slice(2, 12)

/** Hashes, measures and stores one photo. */
async function importPhoto(file: File): Promise<{ asset: ImageAsset; url: string }> {
  const digest = await sha256(file)
  const id = AssetId.unsafe(`img-${digest?.slice(0, 24) ?? `${file.size}-${randomText()}`}`)
  const url = IndexedDbStores.objectUrl(id, file)
  const image = await loadImage(url)
  const asset: ImageAsset = {
    id,
    fileName: file.name,
    mimeType: mimeOf(file),
    pixelWidth: image.naturalWidth || UnknownSize,
    pixelHeight: image.naturalHeight || UnknownSize,
    sizeBytes: file.size,
    sha256: digest,
    storage: AssetStorage.DeviceOnly,
  }
  await IndexedDbStores.putAsset(asset, file)
  return { asset, url }
}

/** Adds the accepted files to the design, the first one at `drop`. */
export function importFiles(ctrl: EditorController, files: Iterable<File>, drop?: Point): void {
  ;[...files].filter(isAccepted).forEach((file, i) => {
    run(async () => {
      try {
        const { asset, url } = await importPhoto(file)
        ctrl.addPhoto(asset, url, i === 0 ? drop : undefined)
      } catch (e) {
        console.error('Photo import failed:', e)
        ctrl.toastMessage('ve-toast-upload-failed')
        return
      }
      await ctrl.retraceAutoContour(true)
    })
  })
}

/** Opens the system file picker. */
export function pickFiles(ctrl: EditorController): void {
  const input = document.createElement('input')
  input.type = 'file'
  input.accept = [...AcceptedTypes, '.svg'].join()
  input.multiple = true
  input.onchange = () => importFiles(ctrl, input.files ?? [])
  input.click()
}
