import {
  type CachedDistanceField,
  type AutoContour as ContourShape,
  type ContourSource,
  ContourTracer,
  type DesignDocument,
  DesignPage,
  type PageId,
  VectorPath,
} from '@mpb/design-core'
import { deepEqual } from '@mpb/shared'
import { type Ref, ref, run } from '@mpb/ui-kit'
import type { AssetUrls, AutoContourStatus, ContourExtractor } from '../editor-models.ts'

/** Coalescing key of the traced path's own commits (they must not trigger another trace). */
export const TracedPathKey = 'auto-contour-path'
export const AutoRetraceDelay = 220

/** What the mask of a trace was drawn from: while it is unchanged, the distance field is reused. */
type FieldInput = { format: readonly [number, number]; pageId: PageId; stripBg: boolean; elements: unknown }
type CachedField = { input: FieldInput; maxExpandMm: number; field: CachedDistanceField }

type Deps = {
  doc: Ref<DesignDocument>
  pageId: Ref<PageId>
  assetUrls: Ref<AssetUrls>
  extractor: ContourExtractor | undefined
  /** Stores a traced path in the document's `AutoContour` cut shape. */
  commitPath: (path: VectorPath) => void
}

export const contourOf = (doc: DesignDocument): ContourShape | undefined => {
  const shape = doc.format.cut?.shape
  return shape?._tag === 'AutoContour' ? shape : undefined
}

const sourceElements = (page: DesignPage, source: ContourSource): unknown =>
  source._tag === 'WholePage' ? page.elements : DesignPage.element(page, source.elementId)

/** Traces the die-cut contour of the artwork whenever the cut shape is `AutoContour`. */
export class AutoContour {
  readonly status: Ref<AutoContourStatus> = ref<AutoContourStatus>({ _tag: 'Idle' })
  readonly removeSolidBg: Ref<boolean> = ref(false)
  readonly #deps: Deps
  #cache: CachedField | undefined
  #traces = 0
  #timer: ReturnType<typeof setTimeout> | undefined

  constructor(deps: Deps) {
    this.#deps = deps
  }

  /** Forgets everything about the previous document. */
  reset(): void {
    clearTimeout(this.#timer)
    this.#traces += 1
    this.#cache = undefined
    this.status.set({ _tag: 'Idle' })
  }

  /** Traces again once the artwork stopped changing. */
  schedule(): void {
    if (!this.#deps.extractor) return
    clearTimeout(this.#timer)
    this.#timer = setTimeout(() => run(() => this.retrace()), AutoRetraceDelay)
  }

  async setRemoveSolidBg(enabled: boolean): Promise<void> {
    this.removeSolidBg.set(enabled)
    this.#cache = undefined
    await this.retrace(true)
  }

  /** `forceMask` redraws the mask even when the document says nothing changed (an image just loaded). */
  async retrace(forceMask = false): Promise<void> {
    const shape = contourOf(this.#deps.doc.peek())
    if (!shape) return
    // Only the newest trace may write its result: masks can finish out of order.
    this.#traces += 1
    const trace = this.#traces
    this.status.set({ _tag: 'Tracing' })
    const field = await this.#field(shape, forceMask)
    if (trace !== this.#traces) return
    if (!field) {
      this.status.set({ _tag: 'Unavailable' })
      return
    }
    const { offsetMm, smoothingMm, bridgeGapsMm, includeHoles } = shape
    const { path, islandCount, holeCount, hasTransparency } = ContourTracer.traceFromField(field, {
      offsetMm,
      smoothingMm,
      bridgeGapsMm,
      includeHoles,
    })
    const empty = VectorPath.isEmpty(path)
    this.#deps.commitPath(empty ? VectorPath.empty : path)
    this.status.set(empty ? { _tag: 'NoArtwork' } : { _tag: 'Ready', islandCount, holeCount, hasTransparency })
  }

  async #field(shape: ContourShape, forceMask: boolean): Promise<CachedDistanceField | undefined> {
    const doc = this.#deps.doc.peek()
    const pageId = this.#deps.pageId.peek()
    const page = doc.pages.find(p => p.id === pageId) ?? doc.pages[0]!
    const stripBg = this.removeSolidBg.peek()
    const input: FieldInput = {
      format: [doc.format.trimWidthMm, doc.format.trimHeightMm],
      pageId: page.id,
      stripBg,
      elements: sourceElements(page, shape.source),
    }
    const needed = shape.offsetMm + shape.bridgeGapsMm + 4
    const cached = this.#cache
    // A field supports offsets only up to the one it was built for.
    if (!forceMask && cached && cached.maxExpandMm >= needed && deepEqual(cached.input, input)) return cached.field
    const mask = await this.#deps.extractor?.extractMask(doc, page, shape.source, this.#deps.assetUrls.peek(), stripBg)
    if (!mask) return undefined
    const maxExpandMm = Math.max(14, needed)
    const field = ContourTracer.buildDistanceField(mask, maxExpandMm)
    this.#cache = { input, maxExpandMm, field }
    return field
  }
}
