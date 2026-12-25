import { CategoryId, ComponentKey, list, tagged, variant } from '@mpb/shared'
import { z } from 'zod'
import { DesignElement } from './elements.ts'
import { DesignFormat, PagePolicy } from './format.ts'
import { AssetId, type ElementId, PageId } from './ids.ts'
import { DesignColor, Fill } from './paint.ts'

/** The Visual Editor design document: a serializable, print-oriented scene graph.
 *
 * Conventions (shared by the browser editor, previews and the server-side PDF renderer):
 *   - Geometry is in **millimetres** (`number`), origin = top-left corner of the **trim box**. The bleed area
 *     therefore spans `-bleed .. trim + bleed` on each axis.
 *   - Font sizes are in typographic **points** (1 pt = 1/72 in).
 *   - Rotation is in **degrees clockwise** around the element centre.
 *   - Z-order is the element order inside its page (first = bottom).
 *   - The document never carries image bytes — only [[ImageAsset]] metadata referenced by [[AssetId]].
 */

const pageRole = tagged(
  variant('Single'),
  variant('Front'),
  variant('Back'),
  variant('Cover'),
  variant('BackCover'),
  variant('Month', { month: z.int() }),
  variant('Inner'),
)
export type PageRole = z.infer<typeof pageRole>
export const PageRole = Object.assign(pageRole, {
  Single: { _tag: 'Single' } as PageRole,
  Front: { _tag: 'Front' } as PageRole,
  Back: { _tag: 'Back' } as PageRole,
  Cover: { _tag: 'Cover' } as PageRole,
  BackCover: { _tag: 'BackCover' } as PageRole,
  Month: (month: number): PageRole => ({ _tag: 'Month', month }),
  Inner: { _tag: 'Inner' } as PageRole,
})

const whiteFill = Fill.Solid(DesignColor.White)
const designPage = z.object({
  id: PageId,
  role: pageRole,
  background: Fill.default(whiteFill),
  elements: list(DesignElement),
})
export type DesignPage = z.infer<typeof designPage>
export const DesignPage = Object.assign(designPage, {
  make: (id: PageId, role: PageRole, background: Fill = whiteFill, elements: DesignElement[] = []): DesignPage => ({
    id,
    role,
    background,
    elements,
  }),
  element: (p: DesignPage, id: ElementId): DesignElement | undefined => p.elements.find(e => e.id === id),
})

export const DesignProductKind = z.enum([
  'BusinessCard',
  'Flyer',
  'Poster',
  'Postcard',
  'WallCalendar',
  'DeskCalendar',
  'PhotoBook',
  'Sticker',
  'Custom',
])
export type DesignProductKind = z.infer<typeof DesignProductKind>

/** What the design is for — links the document back to the storefront configuration it was opened from. */
export const ProductBinding = z.object({
  kind: DesignProductKind,
  categoryId: CategoryId.optional(),
  componentKey: ComponentKey.optional(),
  label: z.string().optional(),
})
export type ProductBinding = z.infer<typeof ProductBinding>

const assetStorage = tagged(
  /** Bytes exist only in this browser (IndexedDB). Must be uploaded before ordering / cross-device sync. */
  variant('DeviceOnly'),
  /** Uploaded to the server blob store (`BlobStorage` key). */
  variant('Uploaded', { storageKey: z.string() }),
  /** Shipped with the application (stock photo / sample); never uploaded. */
  variant('Builtin', { url: z.string() }),
)
export type AssetStorage = z.infer<typeof assetStorage>
export const AssetStorage = Object.assign(assetStorage, {
  DeviceOnly: { _tag: 'DeviceOnly' } as AssetStorage,
  Uploaded: (storageKey: string): AssetStorage => ({ _tag: 'Uploaded', storageKey }),
  Builtin: (url: string): AssetStorage => ({ _tag: 'Builtin', url }),
})

const imageAsset = z.object({
  id: AssetId,
  fileName: z.string(),
  mimeType: z.string(),
  pixelWidth: z.int(),
  pixelHeight: z.int(),
  sizeBytes: z.int(),
  sha256: z.string().optional(),
  storage: assetStorage.default(AssetStorage.DeviceOnly),
})
export type ImageAsset = z.infer<typeof imageAsset>
export const ImageAsset = Object.assign(imageAsset, {
  aspect: (a: ImageAsset): number => (a.pixelHeight <= 0 ? 1 : a.pixelWidth / a.pixelHeight),
})

const designDocument = z.object({
  formatVersion: z.int(),
  product: ProductBinding,
  format: DesignFormat,
  pagePolicy: PagePolicy,
  pages: list(designPage),
  assets: list(imageAsset),
})
export type DesignDocument = z.infer<typeof designDocument>

const allElements = (doc: DesignDocument): DesignElement[] => doc.pages.flatMap(p => p.elements)
/** Ids of the images placed on some page, each once. */
const usedAssetIds = (doc: DesignDocument): AssetId[] => [
  ...new Set(allElements(doc).flatMap(e => (e.content._tag === 'Image' && e.content.asset ? [e.content.asset] : []))),
]
export const DesignDocument = Object.assign(designDocument, {
  /** Bump on breaking model changes and add a JSON-level migration in [[decodeDocument]]. */
  CurrentFormatVersion: 1,
  page: (doc: DesignDocument, id: PageId): DesignPage | undefined => doc.pages.find(p => p.id === id),
  /** -1 when the page does not exist. */
  pageIndex: (doc: DesignDocument, id: PageId): number => doc.pages.findIndex(p => p.id === id),
  asset: (doc: DesignDocument, id: AssetId): ImageAsset | undefined => doc.assets.find(a => a.id === id),
  allElements,
  usedAssetIds,
  /** Images on some page whose bytes exist only in the customer's browser. */
  pendingUploads: (doc: DesignDocument): ImageAsset[] => {
    const used = new Set(usedAssetIds(doc))
    return doc.assets.filter(a => a.storage._tag === 'DeviceOnly' && used.has(a.id))
  },
})
