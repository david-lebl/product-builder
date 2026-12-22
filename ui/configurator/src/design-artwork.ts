import type { CategoryId, ComponentKey, DesignId, Dimension2D, FinishId } from '@mpb/shared'
import { FileFormat } from '@mpb/shared'
import { BrowserPickedFile } from '@mpb/ui-files'

/** Request to open the (lazily loaded) Visual Editor for one printable component. */
export type DesignOnlineRequest = {
  categoryId: CategoryId
  categoryName: string
  componentKey: ComponentKey
  componentLabel: string
  trimSize: Dimension2D
  pageCount?: number | undefined
  designId?: DesignId | undefined
  finishIds: FinishId[]
}

/** A design confirmed in the Visual Editor, attached to the line as its artwork (a preview proof until the PDF pipeline
 * exists).
 */
export type DesignArtwork = {
  designId: DesignId
  name: string
  /** The proof's bytes, decoded once from the editor's message ([[DesignArtwork.decodeProof]]). */
  proofSvg: Uint8Array<ArrayBuffer>
  minimumDpi?: number | undefined
  bleedMm: number
  pageCount: number
  trimSize: Dimension2D
  /** Whether the server knows the design, so the artwork can link to it. */
  syncedToServer: boolean
}

const PNG_SIGNATURE = [0x89, 0x50, 0x4e, 0x47]

export const DesignArtwork = {
  /** The proof as a file to upload: a low-res PNG preview from the browser editor, or an SVG. */
  proofFile: (design: DesignArtwork): BrowserPickedFile => {
    const base =
      design.name
        .trim()
        .replace(/[^\p{L}\p{Nd} _.-]/gu, '')
        .slice(0, 60) || 'design'
    const bytes = design.proofSvg
    return PNG_SIGNATURE.every((byte, i) => bytes[i] === byte)
      ? BrowserPickedFile.inMemory(`${base}.preview.png`, bytes, FileFormat.mimeType('png'))
      : BrowserPickedFile.inMemory(`${base}.design.svg`, bytes, FileFormat.mimeType('svg'))
  },
  /** The bytes of a base64 `data:` URL (the editor sends its proof as one); `undefined` when it is not one. */
  decodeProof: (dataUrl: string): Uint8Array<ArrayBuffer> | undefined => {
    const marker = ';base64,'
    const at = dataUrl.indexOf(marker)
    if (at < 0 || !dataUrl.startsWith('data:')) return undefined
    try {
      return Uint8Array.from(atob(dataUrl.slice(at + marker.length)), c => c.charCodeAt(0))
    } catch {
      return undefined
    }
  },
}

/** The configurator drop zone an upload belongs to: a component's artwork, picked as a file or designed online. */
export type DraftArtworkSlot = { key: ComponentKey; design?: DesignArtwork | undefined }
