import { absurd, err, ok, type Result } from '@mpb/shared'
import { round2 } from './design-geometry.ts'
import { type AssetStorage, DesignDocument, DesignPage, type ImageAsset, PageRole } from './document.ts'
import { type CalendarSpec, type DesignElement, ElementContent } from './elements.ts'
import {
  type BorderFill,
  type CutKind,
  type CutShape,
  CutSpec,
  DesignFormat,
  PagePolicy,
  type VectorPath,
} from './format.ts'
import { Placement, Rect } from './geometry.ts'
import { type AssetId, ElementId, PageId } from './ids.ts'
import type { Fill } from './paint.ts'

/** Pure document transformations. Every editor action is one of these, so the whole editing behaviour is unit-testable
 * without a browser and replayable on the server.
 */

export type AlignMode = 'Left' | 'CenterH' | 'Right' | 'Top' | 'Middle' | 'Bottom'
export type LayerMove = 'Forward' | 'Backward' | 'ToFront' | 'ToBack'

/** `count` ids `prefix-N` not in `taken`, counting up from `from`. */
const freshIds = (taken: readonly string[], from: number, count: number, prefix: string): string[] => {
  const used = new Set(taken)
  const out: string[] = []
  for (let n = from; out.length < count; n++) if (!used.has(`${prefix}-${n}`)) out.push(`${prefix}-${n}`)
  return out
}

/** Deterministic, collision-free id allocation inside a document (`prefix-N`). */
export const DesignIds = {
  freshElementId: (doc: DesignDocument, prefix = 'el'): ElementId => DesignIds.freshElementIds(doc, 1, prefix)[0]!,
  freshElementIds: (doc: DesignDocument, count: number, prefix = 'el'): ElementId[] => {
    const taken = DesignDocument.allElements(doc).map(e => e.id)
    return freshIds(taken, taken.length + 1, count, prefix).map(ElementId.unsafe)
  },
  freshPageId: (doc: DesignDocument): PageId => freshPageIds(doc, 1)[0]!,
}
const freshPageIds = (doc: DesignDocument, count: number): PageId[] =>
  freshIds(
    doc.pages.map(p => p.id),
    doc.pages.length + 1,
    count,
    'page',
  ).map(PageId.unsafe)

// ── Pages ───────────────────────────────────────────────────────────────────

/** Why a page operation was refused; the editor translates it. */
export type PageOpError = 'page-limit' | 'page-not-found'

export const updatePage = (doc: DesignDocument, pageId: PageId, f: (p: DesignPage) => DesignPage): DesignDocument => ({
  ...doc,
  pages: doc.pages.map(p => (p.id === pageId ? f(p) : p)),
})

export const setBackground = (doc: DesignDocument, pageId: PageId, fill: Fill): DesignDocument =>
  updatePage(doc, pageId, p => ({ ...p, background: fill }))

export const setBackgroundAll = (doc: DesignDocument, fill: Fill): DesignDocument => ({
  ...doc,
  pages: doc.pages.map(p => ({ ...p, background: fill })),
})

/** Inserts blank pages (as many as the policy step requires) after `afterPageId`; returns the first new page too. */
export function addPages(doc: DesignDocument, afterPageId: PageId): Result<[DesignDocument, PageId], PageOpError> {
  if (!PagePolicy.canAdd(doc.pagePolicy, doc.pages.length)) return err('page-limit')
  const ids = freshPageIds(doc, Math.max(1, doc.pagePolicy.step))
  const idx = DesignDocument.pageIndex(doc, afterPageId)
  const at = idx < 0 ? doc.pages.length : idx + 1
  const fresh = ids.map(id => DesignPage.make(id, PageRole.Inner))
  return ok([{ ...doc, pages: doc.pages.toSpliced(at, 0, ...fresh) }, ids[0]!])
}

export function duplicatePage(doc: DesignDocument, pageId: PageId): Result<[DesignDocument, PageId], PageOpError> {
  if (doc.pagePolicy.step !== 1 || !PagePolicy.canAdd(doc.pagePolicy, doc.pages.length)) return err('page-limit')
  const page = DesignDocument.page(doc, pageId)
  if (!page) return err('page-not-found')
  const id = DesignIds.freshPageId(doc)
  const elementIds = DesignIds.freshElementIds(doc, page.elements.length)
  const copy: DesignPage = {
    ...page,
    id,
    role: PageRole.Inner,
    elements: page.elements.map((e, i) => ({ ...e, id: elementIds[i]! })),
  }
  return ok([{ ...doc, pages: doc.pages.toSpliced(DesignDocument.pageIndex(doc, pageId) + 1, 0, copy) }, id])
}

export function removePage(doc: DesignDocument, pageId: PageId): Result<DesignDocument, PageOpError> {
  if (!PagePolicy.canRemove(doc.pagePolicy, doc.pages.length)) return err('page-limit')
  const idx = DesignDocument.pageIndex(doc, pageId)
  if (idx < 0) return err('page-not-found')
  // Remove the whole sheet group containing the page (keeps front/back pairing aligned).
  const step = Math.max(1, doc.pagePolicy.step)
  return ok({ ...doc, pages: doc.pages.toSpliced(Math.floor(idx / step) * step, step) })
}

export function movePage(doc: DesignDocument, pageId: PageId, delta: number): DesignDocument {
  const idx = DesignDocument.pageIndex(doc, pageId)
  const to = idx + delta
  if (idx < 0 || to < 0 || to >= doc.pages.length || doc.pagePolicy.step !== 1) return doc
  return { ...doc, pages: doc.pages.toSpliced(idx, 1).toSpliced(to, 0, doc.pages[idx]!) }
}

// ── Elements ────────────────────────────────────────────────────────────────

export const addElement = (doc: DesignDocument, pageId: PageId, element: DesignElement): DesignDocument =>
  updatePage(doc, pageId, p => ({ ...p, elements: [...p.elements, element] }))

export const updateElements = (
  doc: DesignDocument,
  pageId: PageId,
  ids: readonly ElementId[],
  f: (e: DesignElement) => DesignElement,
): DesignDocument =>
  updatePage(doc, pageId, p => ({ ...p, elements: p.elements.map(e => (ids.includes(e.id) ? f(e) : e)) }))

export const updateElement = (
  doc: DesignDocument,
  pageId: PageId,
  id: ElementId,
  f: (e: DesignElement) => DesignElement,
): DesignDocument => updateElements(doc, pageId, [id], f)

export const updateContent = (
  doc: DesignDocument,
  pageId: PageId,
  id: ElementId,
  f: (c: ElementContent) => ElementContent,
): DesignDocument => updateElement(doc, pageId, id, e => ({ ...e, content: f(e.content) }))

/** Removes the elements that are not locked. */
export const removeElements = (doc: DesignDocument, pageId: PageId, ids: readonly ElementId[]): DesignDocument =>
  updatePage(doc, pageId, p => ({ ...p, elements: p.elements.filter(e => e.locked || !ids.includes(e.id)) }))

/** Duplicates the elements with a small offset; returns the new ids (selected by the editor). */
export function duplicateElements(
  doc: DesignDocument,
  pageId: PageId,
  ids: readonly ElementId[],
  offsetMm = 4,
): [DesignDocument, ElementId[]] {
  const sources = DesignDocument.page(doc, pageId)?.elements.filter(e => ids.includes(e.id)) ?? []
  const newIds = DesignIds.freshElementIds(doc, sources.length)
  const copies = sources.map((e, i) => ({
    ...e,
    id: newIds[i]!,
    locked: false,
    frame: Placement.moveBy(e.frame, offsetMm, offsetMm),
  }))
  return [updatePage(doc, pageId, p => ({ ...p, elements: [...p.elements, ...copies] })), newIds]
}

export const moveElements = (
  doc: DesignDocument,
  pageId: PageId,
  ids: readonly ElementId[],
  dx: number,
  dy: number,
): DesignDocument =>
  updateElements(doc, pageId, ids, e =>
    e.locked ? e : { ...e, frame: Placement.moveBy(e.frame, round2(dx), round2(dy)) },
  )

export const setFrame = (doc: DesignDocument, pageId: PageId, id: ElementId, frame: Placement): DesignDocument =>
  updateElement(doc, pageId, id, e => (e.locked ? e : { ...e, frame }))

export const reorder = (doc: DesignDocument, pageId: PageId, id: ElementId, move: LayerMove): DesignDocument =>
  updatePage(doc, pageId, p => {
    const idx = p.elements.findIndex(e => e.id === id)
    if (idx < 0) return p
    const rest = p.elements.toSpliced(idx, 1)
    const to = {
      Forward: Math.min(rest.length, idx + 1),
      Backward: Math.max(0, idx - 1),
      ToFront: rest.length,
      ToBack: 0,
    }[move]
    return { ...p, elements: rest.toSpliced(to, 0, p.elements[idx]!) }
  })

const alignDelta = (target: Rect, b: Rect, mode: AlignMode): [number, number] => {
  switch (mode) {
    case 'Left':
      return [target.x - b.x, 0]
    case 'CenterH':
      return [Rect.centerX(target) - Rect.centerX(b), 0]
    case 'Right':
      return [Rect.right(target) - Rect.right(b), 0]
    case 'Top':
      return [0, target.y - b.y]
    case 'Middle':
      return [0, Rect.centerY(target) - Rect.centerY(b)]
    case 'Bottom':
      return [0, Rect.bottom(target) - Rect.bottom(b)]
    default:
      return absurd(mode)
  }
}

/** Aligns elements to the page trim box (single element) or to the selection bounds (several). */
export function align(doc: DesignDocument, pageId: PageId, ids: readonly ElementId[], mode: AlignMode): DesignDocument {
  const selected = DesignDocument.page(doc, pageId)?.elements.filter(e => ids.includes(e.id) && !e.locked) ?? []
  if (selected.length === 0) return doc
  const target =
    selected.length === 1
      ? DesignFormat.trimBox(doc.format)
      : selected.map(e => Placement.bounds(e.frame)).reduce(Rect.union)
  return updateElements(
    doc,
    pageId,
    selected.map(e => e.id),
    e => {
      const [dx, dy] = alignDelta(target, Placement.bounds(e.frame), mode)
      return { ...e, frame: Placement.moveBy(e.frame, round2(dx), round2(dy)) }
    },
  )
}

// ── Assets ──────────────────────────────────────────────────────────────────

/** Adds the asset, or replaces the one with the same id. */
export const addAsset = (doc: DesignDocument, asset: ImageAsset): DesignDocument => ({
  ...doc,
  assets: doc.assets.some(a => a.id === asset.id)
    ? doc.assets.map(a => (a.id === asset.id ? asset : a))
    : [...doc.assets, asset],
})

export const updateAssetStorage = (doc: DesignDocument, id: AssetId, storage: AssetStorage): DesignDocument => ({
  ...doc,
  assets: doc.assets.map(a => (a.id === id ? { ...a, storage } : a)),
})

/** Drops asset entries no element references any more (keeps the document small before syncing). */
export function pruneAssets(doc: DesignDocument): DesignDocument {
  const used = new Set(DesignDocument.usedAssetIds(doc))
  return { ...doc, assets: doc.assets.filter(a => used.has(a.id)) }
}

/** Puts the image into an element (photo slot) and resets the crop so the new photo is centred. */
export const placeImage = (doc: DesignDocument, pageId: PageId, id: ElementId, asset: AssetId): DesignDocument =>
  updateContent(doc, pageId, id, c =>
    c._tag === 'Image' ? { ...c, asset, crop: { ...c.crop, zoom: 1, focusX: 0.5, focusY: 0.5 } } : c,
  )

/** First empty, unlocked photo slot on the page (used when the customer clicks a photo in the gallery). */
export const firstEmptySlot = (page: DesignPage): ElementId | undefined =>
  page.elements.find(e => e.content._tag === 'Image' && !e.content.asset && !e.locked)?.id

// ── Calendar ────────────────────────────────────────────────────────────────

const updateCalendars = (page: DesignPage, f: (spec: CalendarSpec) => CalendarSpec): DesignPage => ({
  ...page,
  elements: page.elements.map(e =>
    e.content._tag === 'Calendar' ? { ...e, content: ElementContent.Calendar(f(e.content.spec)) } : e,
  ),
})

/** Re-targets every calendar grid (and month page) to a new starting year/month, keeping the sequence. */
export function setCalendarStart(doc: DesignDocument, year: number, month: number): DesignDocument {
  let total = month - 1
  const pages = doc.pages.map(page => {
    if (!page.elements.some(e => e.content._tag === 'Calendar')) return page
    const target = { year: year + Math.floor(total / 12), month: (total % 12) + 1 }
    total += 1
    return {
      ...updateCalendars(page, spec => ({ ...spec, ...target })),
      role: page.role._tag === 'Month' ? PageRole.Month(target.month) : page.role,
    }
  })
  return { ...doc, pages }
}

/** Applies a property change to every calendar grid in the document (language, week start, holidays, colours). */
export const updateAllCalendars = (doc: DesignDocument, f: (spec: CalendarSpec) => CalendarSpec): DesignDocument => ({
  ...doc,
  pages: doc.pages.map(p => updateCalendars(p, f)),
})

// ── Die-cut / kiss-cut ──────────────────────────────────────────────────────

export const setCutSpec = (doc: DesignDocument, cut: CutSpec | undefined): DesignDocument => ({
  ...doc,
  format: { ...doc.format, cut },
})

export const updateCutSpec = (doc: DesignDocument, f: (spec: CutSpec) => CutSpec): DesignDocument =>
  doc.format.cut ? setCutSpec(doc, f(doc.format.cut)) : doc

export const setCutShape = (doc: DesignDocument, shape: CutShape): DesignDocument =>
  setCutSpec(doc, { ...(doc.format.cut ?? CutSpec.make()), shape })

export const setCutKind = (doc: DesignDocument, kind: CutKind): DesignDocument =>
  updateCutSpec(doc, spec => ({ ...spec, kind }))

export const setCutBorderFill = (doc: DesignDocument, borderFill: BorderFill): DesignDocument =>
  updateCutSpec(doc, spec => ({ ...spec, borderFill }))

/** Updates the cached Bézier contour when `AutoContour` is active on the document. */
export const updateAutoContourPath = (doc: DesignDocument, cachedPath: VectorPath): DesignDocument =>
  updateCutSpec(doc, spec =>
    spec.shape._tag === 'AutoContour' ? { ...spec, shape: { ...spec.shape, cachedPath } } : spec,
  )
