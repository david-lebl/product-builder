import type {
  AlphaMask,
  AssetId,
  ContourSource,
  DesignAssetRecord,
  DesignDocument,
  DesignError,
  DesignFormat,
  DesignIssue,
  DesignPage,
  DesignProject,
  DesignSummary,
  ElementId,
  Handle,
  ImageAsset,
  Placement,
  ProductBinding,
} from '@mpb/design-core'
import { type AsyncResult, type CustomerId, type DesignId, GuestId, type Sha256Digest, Shopper } from '@mpb/shared'

/** What the host asks the editor to open.
 *
 *   - Opened from the storefront configurator: `product`, `format` and `pageCount` describe the configured item.
 *   - `designId` re-opens an existing design ("Edit design" on a cart line).
 *   - Standalone (`/editor/`): everything empty → the "My designs" home screen.
 */
export type EditorLaunch = {
  product?: ProductBinding | undefined
  format?: DesignFormat | undefined
  pageCount?: number | undefined
  designId?: DesignId | undefined
  title?: string | undefined
  /** Calendar year of new designs (default: this year, next year from September on). */
  year?: number | undefined
}

/** Everything the host gets back when the customer confirms the design for ordering. */
export type EditorResult = {
  project: DesignProject
  proofSvg: string
  proofDataUrl: string
  issues: DesignIssue[]
  minimumDpi?: number | undefined
}

/** A design as stored on this device, with its server sync bookkeeping. */
export type LocalDesign = {
  project: DesignProject
  /** Server revision this local copy was last synced with (absent = never uploaded). */
  syncedRevision?: number | undefined
  /** Local edits not yet pushed to the server. */
  pendingPush: boolean
}

/** A copy just received from the server. */
export const syncedDesign = (project: DesignProject): LocalDesign => ({
  project,
  syncedRevision: project.revision,
  pendingPush: false,
})

export type AssetUrls = Readonly<Record<AssetId, string>>

// ── Outbound ports (implemented per platform) ───────────────────────────────

/** Local design persistence (IndexedDB in the browser, in-memory in tests). */
export type DesignStore = {
  /** Most recently updated first. */
  list(): Promise<LocalDesign[]>
  load(id: DesignId): Promise<LocalDesign | undefined>
  save(design: LocalDesign): Promise<void>
  delete(id: DesignId): Promise<void>
}

export const newestFirst = (designs: Iterable<LocalDesign>): LocalDesign[] =>
  [...designs].sort((a, b) => (a.project.updatedAt < b.project.updatedAt ? 1 : -1))

export function createInMemoryDesignStore(): DesignStore {
  const designs = new Map<DesignId, LocalDesign>()
  return {
    list: async () => newestFirst(designs.values()),
    load: async id => designs.get(id),
    save: async design => void designs.set(design.project.id, design),
    delete: async id => void designs.delete(id),
  }
}

/** Resolves an image asset to a displayable URL (object URL of the local blob, built-in or server URL). */
export type AssetResolver = { resolve(asset: ImageAsset): Promise<string | undefined> }
export const AssetResolver = {
  /** Built-in assets resolve to their URL; device/uploaded assets need a platform resolver. */
  builtinOnly: {
    resolve: async asset => (asset.storage._tag === 'Builtin' ? asset.storage.url : undefined),
  } as AssetResolver,
}

/** Rasterizes a page or a single element into an [[AlphaMask]] for automatic die-cut contour tracing (Canvas2D in the
 * browser).
 */
export type ContourExtractor = {
  extractMask(
    doc: DesignDocument,
    page: DesignPage,
    source: ContourSource,
    assetUrls: AssetUrls,
    removeSolidBg: boolean,
  ): Promise<AlphaMask | undefined>
}

/** What a push did: stored, or refused because the server copy (`remote`) moved on. */
export type PushOutcome = { _tag: 'Synced'; project: DesignProject } | { _tag: 'Conflict'; remote: DesignProject }

/** Optional server sync for session-owned designs (guest & signed-in customer cross-device sync). */
export type DesignSync = {
  push(design: LocalDesign): AsyncResult<PushOutcome, DesignError>
  list(): AsyncResult<DesignSummary[], DesignError>
  pull(id: DesignId): AsyncResult<DesignProject, DesignError>
  delete(id: DesignId): AsyncResult<void, DesignError>
}

/** Uploads local (`DeviceOnly`) photo originals to the backend's private content-addressed design asset store. */
export type AssetUploader = {
  /** Which SHA-256 digests are already uploaded for this shopper (instant dedup). */
  check(sha256s: readonly Sha256Digest[]): AsyncResult<Record<Sha256Digest, DesignAssetRecord>, string>
  /** Uploads and registers one local asset. */
  upload(asset: ImageAsset): AsyncResult<DesignAssetRecord, string>
}

/** Renders a low-resolution, trim-only PNG (`data:image/png;base64,…`) for customer sample downloads and order proofs.
 * Never emits print/cut vectors.
 */
export type PreviewRasterizer = {
  rasterizePreview(
    doc: DesignDocument,
    page: DesignPage,
    assetUrls: AssetUrls,
    maxDimensionPx?: number,
  ): Promise<string | undefined>
}

/** Host integration: identity, callbacks, optional server sync, and background asset uploader. */
export type EditorHost = {
  deviceId: string
  store: DesignStore
  assets?: AssetResolver | undefined
  contourExtractor?: ContourExtractor | undefined
  previewRasterizer?: PreviewRasterizer | undefined
  sync?: DesignSync | undefined
  assetUploader?: AssetUploader | undefined
  onClose?: (() => unknown) | undefined
  onComplete?: ((result: EditorResult) => unknown) | undefined
  /** i18n key of the confirm button ("Use this design", "Add to order" …); default `ve-complete-default`. */
  completeLabelKey?: string | undefined
  /** Signed-in customer (absent for a guest session). */
  customerId?: CustomerId | undefined
  /** Session shopper when connected to the backend API (overrides the guest id derived from `deviceId`). */
  shopper?: Shopper | undefined
}
export const EditorHost = {
  owner: (host: EditorHost): Shopper =>
    host.shopper ??
    (host.customerId === undefined
      ? Shopper.Guest(GuestId.unsafe(host.deviceId.trim() || 'device'))
      : Shopper.Customer(host.customerId)),
  completeLabelKey: (host: EditorHost): string => host.completeLabelKey ?? 've-complete-default',
}

// ── Editor UI state values ──────────────────────────────────────────────────

export type AssetUploadStatus =
  | { _tag: 'Idle' }
  | { _tag: 'Uploading'; done: number; total: number }
  | { _tag: 'Synced' }
  | { _tag: 'Failed'; failedCount: number }

export type EditorScreen = 'Home' | 'Editing'

export type LeftPanel = 'Templates' | 'Cut' | 'Text' | 'Photos' | 'Elements' | 'Background' | 'Layouts'

export type AutoContourStatus =
  | { _tag: 'Idle' }
  | { _tag: 'Tracing' }
  | { _tag: 'Ready'; islandCount: number; holeCount: number; hasTransparency: boolean }
  | { _tag: 'NoArtwork' }
  | { _tag: 'Unavailable' }

export type SaveStatus =
  | { _tag: 'Idle' }
  | { _tag: 'Dirty' }
  | { _tag: 'Saving' }
  | { _tag: 'Saved' }
  | { _tag: 'Failed'; message: string }

export type ZoomMode = 'Fit' | 'Manual'

export type TextPreset = 'Heading' | 'Subheading' | 'Body' | 'Script'

/** Live (un-committed) frame while a pointer gesture is in progress. */
export type GesturePreview = { id: ElementId; start: Placement; current: Placement }

/** What the pointer went down on (decoded by the browser glue from `data-ve-*` attributes). */
export type CanvasTarget =
  | { _tag: 'Element'; id: ElementId }
  | { _tag: 'ResizeHandle'; handle: Handle }
  | { _tag: 'RotateHandle' }
  | { _tag: 'Background' }

/** Keyboard / menu commands. */
export type EditorCommand =
  | {
      _tag:
        | 'Undo'
        | 'Redo'
        | 'Delete'
        | 'Duplicate'
        | 'Copy'
        | 'Paste'
        | 'Deselect'
        | 'SelectAll'
        | 'NextPage'
        | 'PrevPage'
        | 'ZoomIn'
        | 'ZoomOut'
        | 'ZoomFit'
        | 'Save'
    }
  | { _tag: 'Nudge'; dx: number; dy: number }

const withModifier: Record<string, EditorCommand> = {
  z: { _tag: 'Undo' },
  y: { _tag: 'Redo' },
  d: { _tag: 'Duplicate' },
  c: { _tag: 'Copy' },
  v: { _tag: 'Paste' },
  a: { _tag: 'SelectAll' },
  s: { _tag: 'Save' },
  '+': { _tag: 'ZoomIn' },
  '=': { _tag: 'ZoomIn' },
  '-': { _tag: 'ZoomOut' },
  '0': { _tag: 'ZoomFit' },
}
const always: Record<string, EditorCommand> = {
  Delete: { _tag: 'Delete' },
  Backspace: { _tag: 'Delete' },
  Escape: { _tag: 'Deselect' },
  PageDown: { _tag: 'NextPage' },
  PageUp: { _tag: 'PrevPage' },
}
const arrows: Record<string, readonly [number, number]> = {
  ArrowLeft: [-1, 0],
  ArrowRight: [1, 0],
  ArrowUp: [0, -1],
  ArrowDown: [0, 1],
}

export const EditorShortcuts = {
  /** Maps a key press to an editor command (`key` is `KeyboardEvent.key`). */
  resolve(key: string, ctrlOrMeta: boolean, shift: boolean): EditorCommand | undefined {
    const fixed = always[key]
    if (fixed) return fixed
    if (ctrlOrMeta) {
      const letter = key.toLowerCase()
      return letter === 'z' && shift ? { _tag: 'Redo' } : withModifier[letter]
    }
    const arrow = arrows[key]
    const step = shift ? 10 : 1
    return arrow && { _tag: 'Nudge', dx: arrow[0] * step, dy: arrow[1] * step }
  },
}
