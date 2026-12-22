import { ByteSize } from '@mpb/shared'
import type { BrowserPickedFile, PixelSize } from '@mpb/ui-files'
import { run } from '@mpb/ui-kit'
import { FileDropRegistry } from '../components/artwork-files.ts'
import { PickedFileRegistry } from './picked-file-registry.ts'

const ACCEPTED = '.pdf,.png,.jpg,.jpeg,.svg,.tif,.tiff,.ai,.eps'

const mimeByExtension: Record<string, string> = {
  pdf: 'application/pdf',
  png: 'image/png',
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  svg: 'image/svg+xml',
  tif: 'image/tiff',
  tiff: 'image/tiff',
}
const inferMime = (file: File): string =>
  file.type.trim() || mimeByExtension[file.name.toLowerCase().split('.').at(-1) ?? ''] || 'application/octet-stream'

/** Pixel dimensions of the image at `url`; `undefined` when the browser cannot decode it. */
const probePixels = (url: string): Promise<PixelSize | undefined> =>
  new Promise(resolve => {
    const image = new Image()
    image.onload = () => {
      const { naturalWidth: width, naturalHeight: height } = image
      resolve(width > 0 && height > 0 ? { width, height } : undefined)
    }
    image.onerror = () => resolve(undefined)
    image.src = url
  })

/** Registers the picked file (its bytes are read part by part only while uploading, see `PickedFileRegistry.slicer`),
 * gives it a `blob:` preview URL, probes images for their pixel size and hands the description to the zone's handler.
 */
async function processFile(zoneId: string, file: File): Promise<void> {
  const mediaTypeHint = inferMime(file)
  const { handle, previewUrl } = PickedFileRegistry.register(zoneId, file)
  const pixels = mediaTypeHint.startsWith('image/') ? await probePixels(previewUrl) : undefined
  const picked: BrowserPickedFile = {
    fileName: file.name,
    size: ByteSize.bytes(file.size),
    mediaTypeHint,
    pixels,
    localPreviewUrl: previewUrl,
    source: { _tag: 'Picked', handle },
  }
  await FileDropRegistry.dispatch(zoneId, picked)
}

const pickFirst = (zoneId: string, files: FileList | null | undefined) => {
  const file = files?.[0]
  if (file) run(() => processFile(zoneId, file))
}

const closest = (target: EventTarget | null, selector: string): Element | null =>
  target instanceof Element ? target.closest(selector) : null

/** The enabled drop zone under `target`. */
function activeDropZone(target: EventTarget | null): { zone: Element; zoneId: string } | undefined {
  const zone = closest(target, '[data-mp-dropzone]')
  const zoneId = zone?.getAttribute('data-mp-dropzone')
  return zone && zoneId && zone.getAttribute('data-mp-dropzone-disabled') !== 'true' ? { zone, zoneId } : undefined
}

/** Clicks a temporary link, which makes the browser save `url` as `fileName`. */
export function clickDownloadLink(url: string, fileName: string): void {
  const link = document.createElement('a')
  link.href = url
  link.setAttribute('download', fileName)
  link.style.display = 'none'
  document.body.appendChild(link)
  link.click()
  link.remove()
}

function copyUrl(url: string): void {
  if (navigator.clipboard) {
    navigator.clipboard.writeText(url).catch(() => {})
    return
  }
  // Insecure origins have no clipboard API.
  const area = document.createElement('textarea')
  area.value = url
  document.body.appendChild(area)
  area.select()
  document.execCommand('copy')
  area.remove()
}

/** Delegated document listeners of the artwork widgets: drag & drop and click-to-browse on `[data-mp-dropzone]`,
 * `[data-mp-download-url]` download buttons and `[data-mp-copy-url]` copy-link buttons.
 */
export function installArtworkFileBridge(): void {
  const onDragOver = (ev: DragEvent) => {
    const target = activeDropZone(ev.target)
    if (!target) return
    ev.preventDefault()
    target.zone.classList.add('mp-dropzone-active')
  }
  document.addEventListener('dragenter', onDragOver)
  document.addEventListener('dragover', onDragOver)
  document.addEventListener('dragleave', ev => activeDropZone(ev.target)?.zone.classList.remove('mp-dropzone-active'))
  document.addEventListener('drop', ev => {
    const target = activeDropZone(ev.target)
    if (!target) return
    ev.preventDefault()
    target.zone.classList.remove('mp-dropzone-active')
    pickFirst(target.zoneId, ev.dataTransfer?.files)
  })
  document.addEventListener('click', ev => {
    const download = closest(ev.target, '[data-mp-download-url]')
    const downloadUrl = download?.getAttribute('data-mp-download-url')
    if (downloadUrl) clickDownloadLink(downloadUrl, download?.getAttribute('data-mp-download-name') || 'artwork.pdf')

    const linkUrl = closest(ev.target, '[data-mp-copy-url]')?.getAttribute('data-mp-copy-url')
    if (linkUrl) copyUrl(linkUrl)

    const target = activeDropZone(ev.target)
    if (target) {
      const input = document.createElement('input')
      input.type = 'file'
      input.accept = ACCEPTED
      input.onchange = () => pickFirst(target.zoneId, input.files)
      input.click()
    }
  })
}
