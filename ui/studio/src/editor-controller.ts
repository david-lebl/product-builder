import {
  type AlignMode,
  type AssetId,
  type AutoContour as AutoContourShape,
  type BorderFill,
  type CalendarSpec,
  type ClipartKind,
  ElementContent as Content,
  ContourSource,
  type CutKind,
  CutShape,
  type CutSpec,
  DesignDocument,
  DesignElement,
  DesignFormat,
  DesignGeometry,
  DesignIds,
  type DesignIssue,
  DesignOps,
  DesignPage,
  DesignPreflight,
  DesignPresets,
  type DesignProductKind,
  DesignProject,
  DesignStatus,
  DesignSvg,
  DesignTemplates,
  type ElementContent,
  type ElementId,
  type Fill,
  ImageAsset,
  type LayerMove,
  type PageId,
  type PageLayout,
  PageLayouts,
  Placement,
  type Point,
  type ShapeKind,
  type SnapGuide,
  type TemplateContext,
} from '@mpb/design-core'
import { type DesignId, deepEqual, Instant, type Language, LocalizedString, type Shopper } from '@mpb/shared'
import { type AppI18n, type Ref, ref, run, ToastState } from '@mpb/ui-kit'
import { batch } from 'solid-js'
import { AssetUploads } from './controller/asset-uploads.ts'
import { AutoContour, contourOf, TracedPathKey } from './controller/auto-contour.ts'
import { attempt, findDesign, listDesigns, newDesignId, storeDesign } from './controller/design-library.ts'
import {
  calendarElement,
  clipartElement,
  type NewElement,
  photoSlot,
  shapeElement,
  textElement,
} from './controller/element-presets.ts'
import { type ActiveGesture, handleGesture, hasMoved, moveGesture, previewOf } from './controller/gestures.ts'
import { History } from './controller/history.ts'
import { createSerial } from './controller/serial.ts'
import {
  AssetResolver,
  type AssetUploadStatus,
  type AssetUrls,
  type AutoContourStatus,
  type CanvasTarget,
  type EditorCommand,
  EditorHost,
  type EditorLaunch,
  type EditorScreen,
  type GesturePreview,
  type LeftPanel,
  type LocalDesign,
  type SaveStatus,
  type TextPreset,
  type ZoomMode,
} from './editor-models.ts'

/** Session metadata of the design being edited (the document itself lives in `doc`). */
export type EditingSession = {
  id: DesignId
  name: string
  owner: Shopper
  createdAt: Instant
  revision: number
  syncedRevision?: number | undefined
}

const MinZoom = 0.4
const MaxZoom = 16
const AutosaveDelay = 900
/** Screen pixels kept free around the page by "fit". */
const FitMargin = 56

const clamp = (v: number, min: number, max: number): number => Math.max(min, Math.min(max, v))
const copyName = (name: string, lang: Language): string => `${name} (${lang === 'Cs' ? 'kopie' : 'copy'})`

/** Placeholder document shown before a design is opened. */
const placeholderDocument = DesignTemplates.blank({ language: 'En', year: 2027 }, 'Custom')

/** Puts the photos of `from` into the empty slots of `to`, in order; its other assets stay in the photo tray. */
function carryPhotos(from: DesignDocument, to: DesignDocument): DesignDocument {
  let doc = from.assets.reduce(DesignOps.addAsset, to)
  for (const asset of DesignDocument.usedAssetIds(from)) {
    const page = doc.pages.find(p => DesignOps.firstEmptySlot(p) !== undefined)
    const slot = page && DesignOps.firstEmptySlot(page)
    if (!page || !slot) break
    doc = DesignOps.placeImage(doc, page.id, slot, asset)
  }
  return doc
}

/** All Visual Editor state and behaviour, without touching the DOM: views render from its refs, and the browser glue
 * feeds pointer / keyboard input through [[pointerDown]] / [[pointerMove]] / [[pointerUp]] / [[run]].
 */
export class EditorController {
  readonly i18n: AppI18n<Language>
  readonly host: EditorHost
  readonly launch: EditorLaunch

  readonly screen: Ref<EditorScreen> = ref<EditorScreen>('Home')
  readonly doc: Ref<DesignDocument> = ref(placeholderDocument)
  readonly session: Ref<EditingSession | undefined> = ref<EditingSession | undefined>(undefined)
  readonly pageId: Ref<PageId> = ref(placeholderDocument.pages[0]!.id)
  readonly selection: Ref<readonly ElementId[]> = ref<readonly ElementId[]>([])
  readonly panel: Ref<LeftPanel | undefined> = ref<LeftPanel | undefined>('Text')
  readonly zoom: Ref<number> = ref(2)
  readonly zoomMode: Ref<ZoomMode> = ref<ZoomMode>('Fit')
  readonly preview: Ref<readonly GesturePreview[]> = ref<readonly GesturePreview[]>([])
  readonly guides: Ref<readonly SnapGuide[]> = ref<readonly SnapGuide[]>([])
  readonly saveStatus: Ref<SaveStatus> = ref<SaveStatus>({ _tag: 'Idle' })
  readonly uploadStatus: Ref<AssetUploadStatus>
  readonly assetUrls: Ref<AssetUrls> = ref<AssetUrls>({})
  readonly designs: Ref<readonly LocalDesign[]> = ref<readonly LocalDesign[]>([])
  readonly history: Ref<History> = ref(History.empty, Object.is)
  readonly showGuides: Ref<boolean> = ref(true)
  readonly toast = new ToastState()
  readonly reviewOpen: Ref<boolean> = ref(false)
  readonly homeKind: Ref<DesignProductKind | undefined>
  readonly confirmTemplate: Ref<string | undefined> = ref<string | undefined>(undefined)
  readonly removeSolidBg: Ref<boolean>
  readonly autoContourStatus: Ref<AutoContourStatus>
  readonly previewCut: Ref<boolean> = ref(false)

  readonly #uploads: AssetUploads
  readonly #contour: AutoContour
  readonly #saving = createSerial()
  #autosave: ReturnType<typeof setTimeout> | undefined
  #gesture: ActiveGesture | undefined
  #clipboard: readonly DesignElement[] = []
  #viewport = { width: 960, height: 680 }

  private constructor(i18n: AppI18n<Language>, host: EditorHost, launch: EditorLaunch) {
    this.i18n = i18n
    this.host = host
    this.launch = launch
    this.homeKind = ref(launch.product?.kind)
    this.#uploads = new AssetUploads(host.assetUploader, this.doc, () => this.#markDirty())
    this.uploadStatus = this.#uploads.status
    this.#contour = new AutoContour({
      doc: this.doc,
      pageId: this.pageId,
      assetUrls: this.assetUrls,
      extractor: host.contourExtractor,
      commitPath: path => this.commit(d => DesignOps.updateAutoContourPath(d, path), TracedPathKey),
    })
    this.removeSolidBg = this.#contour.removeSolidBg
    this.autoContourStatus = this.#contour.status
  }

  static async init(i18n: AppI18n<Language>, host: EditorHost, launch: EditorLaunch): Promise<EditorController> {
    const ctrl = new EditorController(i18n, host, launch)
    await ctrl.refreshDesigns()
    if (launch.designId !== undefined) await ctrl.openDesign(launch.designId)
    return ctrl
  }

  // ── Derived values ─────────────────────────────────────────────────────────

  readonly currentPage = (): DesignPage => DesignDocument.page(this.doc(), this.pageId()) ?? this.doc().pages[0]!

  readonly selectedElements = (): DesignElement[] => {
    const page = this.currentPage()
    return this.selection().flatMap(id => DesignPage.element(page, id) ?? [])
  }

  readonly issues = (): DesignIssue[] => DesignPreflight.check(this.doc())
  readonly language = (): Language => this.i18n.language()
  readonly canUndo = (): boolean => this.history().past.length > 0
  readonly canRedo = (): boolean => this.history().future.length > 0

  /** Year and month of the first calendar in the design. */
  readonly calendarStart = (): { year: number; month: number } | undefined => {
    for (const { content } of DesignDocument.allElements(this.doc()))
      if (content._tag === 'Calendar') return { year: content.spec.year, month: content.spec.month }
    return undefined
  }

  // ── Document commits & history ─────────────────────────────────────────────

  /** Applies a change as one undo step. `coalesce` merges rapid edits of the same field (typing, sliders). */
  commit(f: (doc: DesignDocument) => DesignDocument, coalesce?: string): void {
    const current = this.doc.peek()
    const next = f(current)
    if (deepEqual(next, current)) return
    batch(() => {
      this.history.update(h => History.push(h, current, coalesce, Date.now()))
      this.doc.set(next)
      this.#markDirty()
    })
    this.#uploads.start()
    if (coalesce !== TracedPathKey && contourOf(next) && !deepEqual(next.pages, current.pages)) this.#contour.schedule()
  }

  undo(): void {
    this.#travel(History.undo(this.history.peek(), this.doc.peek()))
  }

  redo(): void {
    this.#travel(History.redo(this.history.peek(), this.doc.peek()))
  }

  #travel(step: [History, DesignDocument] | undefined): void {
    if (!step) return
    batch(() => {
      this.history.set(step[0])
      this.doc.set(step[1])
      this.#fixSelection()
      this.#markDirty()
    })
    // A restored document may use photos that were uploaded only in the state just left.
    this.#uploads.start()
  }

  #fixSelection(): void {
    const doc = this.doc.peek()
    const page = DesignDocument.page(doc, this.pageId.peek()) ?? doc.pages[0]!
    this.pageId.set(page.id)
    this.selection.update(sel => sel.filter(id => DesignPage.element(page, id)))
  }

  // ── Autosave ───────────────────────────────────────────────────────────────

  #markDirty(): void {
    if (!this.session.peek()) return
    clearTimeout(this.#autosave)
    this.saveStatus.set({ _tag: 'Dirty' })
    this.#autosave = setTimeout(() => run(() => this.saveNow()), AutosaveDelay)
  }

  /** Persists the current design locally (and pushes it to the server when sync is available). Saves never overlap: a
   * push started before the previous one was answered would carry a stale revision and look like a conflict.
   */
  saveNow(): Promise<void> {
    return this.#saving(() => this.#save())
  }

  async #save(): Promise<void> {
    clearTimeout(this.#autosave)
    this.#autosave = undefined
    const session = this.session.peek()
    if (!session) return
    const project = this.#project({ ...session, revision: session.revision + 1 })
    const updateSession = (change: Partial<EditingSession>) =>
      // Another design may have been opened while this one was being pushed.
      this.session.update(s => (s?.id === session.id ? { ...s, ...change } : s))
    const settled = (): SaveStatus => (this.#autosave === undefined ? { _tag: 'Saved' } : { _tag: 'Dirty' })
    this.saveStatus.set({ _tag: 'Saving' })
    updateSession({ revision: project.revision })
    const suffix = this.i18n.language.peek() === 'Cs' ? 'konflikt' : 'conflict'
    const conflictCopy = { ...project, id: newDesignId(), name: `${project.name} (${suffix})`, revision: 1 }
    try {
      const outcome = await storeDesign(
        { project, syncedRevision: session.syncedRevision, pendingPush: true },
        conflictCopy,
        this.host.store,
        this.host.sync,
      )
      switch (outcome._tag) {
        case 'LocalOnly':
          this.saveStatus.set(settled())
          break
        case 'Synced': {
          const { revision } = outcome.project
          updateSession({ revision, syncedRevision: revision })
          this.saveStatus.set(settled())
          break
        }
        case 'Conflict': {
          const { id, name, revision } = conflictCopy
          updateSession({ id, name, revision, syncedRevision: undefined })
          this.saveStatus.set(settled())
          this.toastMessage('ve-toast-sync-conflict')
          break
        }
        case 'Failed':
          this.saveStatus.set({ _tag: 'Failed', message: outcome.message })
      }
    } catch (e) {
      console.error('The design could not be stored on this device:', e)
      this.saveStatus.set({ _tag: 'Failed', message: String(e) })
      if (e instanceof DOMException && e.name === 'QuotaExceededError') this.toastMessage('ve-toast-storage-full')
      return
    }
    await this.refreshDesigns()
  }

  #project({ id, name, owner, revision, createdAt }: EditingSession): DesignProject {
    const document = this.doc.peek()
    return { id, name, owner, document, revision, status: DesignStatus.Draft, createdAt, updatedAt: Instant.now() }
  }

  uploadPendingUsedAssets(retryFailed = false): Promise<void> {
    return this.#uploads.upload(retryFailed)
  }

  retryFailedAssetUploads(): Promise<void> {
    return this.#uploads.upload(true)
  }

  async refreshDesigns(): Promise<void> {
    this.designs.set(await listDesigns(this.host.store, this.host.sync))
  }

  // ── Opening / creating designs ─────────────────────────────────────────────

  templateContext(): TemplateContext {
    const today = new Date()
    // From September on, customers design next year's calendar.
    const season = today.getUTCFullYear() + (today.getUTCMonth() >= 8 ? 1 : 0)
    const { year = season, format, pageCount, product } = this.launch
    return { language: this.i18n.language.peek(), year, format, pageCount, product }
  }

  /** Starts a new design from a template (or blank) and opens the editor. */
  async createFromTemplate(templateKey: string | undefined, kind: DesignProductKind): Promise<void> {
    const ctx = this.templateContext()
    const template = templateKey === undefined ? undefined : DesignTemplates.find(templateKey)
    const document = template ? DesignTemplates.instantiate(template, ctx) : DesignTemplates.blank(ctx, kind)
    const name = this.launch.title ?? LocalizedString.text(DesignPresets.kindLabel(document.product.kind), ctx.language)
    await this.#openDocument(this.#newSession(name), document)
    await this.saveNow()
  }

  #newSession(name: string): EditingSession {
    return { id: newDesignId(), name, owner: EditorHost.owner(this.host), createdAt: Instant.now(), revision: 0 }
  }

  /** Opens a stored design for editing (pulling it from the server if it was edited on another device). Submitted
   * designs are frozen: a copy of them is opened.
   */
  async openDesign(id: DesignId): Promise<void> {
    const found = await findDesign(id, this.host.store, this.host.sync)
    if (!found) {
      this.toastMessage('ve-toast-not-found')
      return
    }
    const { project, syncedRevision } = found
    if (DesignProject.isEditable(project)) {
      const { id, name, owner, createdAt, revision, document } = project
      await this.#openDocument({ id, name, owner, createdAt, revision, syncedRevision }, document)
    } else {
      const name = copyName(project.name, this.i18n.language.peek())
      await this.#openDocument(this.#newSession(name), project.document)
      await this.saveNow()
    }
  }

  async #openDocument(session: EditingSession, doc: DesignDocument): Promise<void> {
    clearTimeout(this.#autosave)
    this.#autosave = undefined
    this.#gesture = undefined
    const hasPhotos = DesignDocument.allElements(doc).some(DesignElement.isImage)
    batch(() => {
      this.session.set(session)
      this.doc.set(doc)
      this.pageId.set(doc.pages[0]!.id)
      this.selection.set([])
      this.preview.set([])
      this.guides.set([])
      this.history.set(History.empty)
      this.previewCut.set(false)
      this.#contour.reset()
      this.panel.set(doc.product.kind === 'Sticker' || doc.format.cut ? 'Cut' : hasPhotos ? 'Photos' : 'Text')
      this.saveStatus.set({ _tag: 'Saved' })
      this.applyFit()
    })
    await this.#resolveAssets(doc)
    this.#uploads.reset()
    this.screen.set('Editing')
    this.#uploads.start()
  }

  async #resolveAssets(doc: DesignDocument): Promise<void> {
    const known = this.assetUrls.peek()
    const resolver = this.host.assets ?? AssetResolver.builtinOnly
    const resolved = await Promise.all(
      doc.assets.filter(a => known[a.id] === undefined).map(async a => [a.id, await resolver.resolve(a)] as const),
    )
    const urls = Object.fromEntries(resolved.filter(([, url]) => url !== undefined))
    this.assetUrls.update(current => ({ ...current, ...urls }))
  }

  async #saveIfDirty(): Promise<void> {
    if (this.saveStatus.peek()._tag === 'Dirty') await this.saveNow()
  }

  async goHome(): Promise<void> {
    await this.#saveIfDirty()
    this.reviewOpen.set(false)
    this.screen.set('Home')
    await this.refreshDesigns()
  }

  async deleteDesign(id: DesignId): Promise<void> {
    // Otherwise a late autosave of the design left open in the background would bring it back.
    if (this.session.peek()?.id === id) this.session.set(undefined)
    await this.host.store.delete(id)
    const { sync } = this.host
    if (sync) await attempt(() => sync.delete(id))
    await this.refreshDesigns()
  }

  async duplicateDesign(id: DesignId): Promise<void> {
    const found = await this.host.store.load(id)
    if (!found) return
    const now = Instant.now()
    const project: DesignProject = {
      ...found.project,
      id: newDesignId(),
      name: copyName(found.project.name, this.i18n.language.peek()),
      owner: EditorHost.owner(this.host),
      revision: 1,
      status: DesignStatus.Draft,
      createdAt: now,
      updatedAt: now,
    }
    await this.host.store.save({ project, pendingPush: true })
    await this.refreshDesigns()
  }

  rename(name: string): void {
    const trimmed = name.trim().slice(0, 120)
    if (!trimmed) return
    this.session.update(s => s && { ...s, name: trimmed })
    this.#markDirty()
  }

  /** Replaces the current document with another template, carrying the customer's photos over into its slots. */
  applyTemplate(key: string): void {
    const template = DesignTemplates.find(key)
    if (!template) return
    const { format, product } = this.doc.peek()
    const fresh = DesignTemplates.instantiate(template, { ...this.templateContext(), format, product })
    batch(() => {
      this.commit(current => carryPhotos(current, fresh))
      this.selectPage(this.doc.peek().pages[0]!.id)
      this.confirmTemplate.set(undefined)
    })
  }

  // ── Pages ──────────────────────────────────────────────────────────────────

  selectPage(id: PageId): void {
    batch(() => {
      this.pageId.set(id)
      this.selection.set([])
    })
  }

  stepPage(delta: number): void {
    const { pages } = this.doc.peek()
    this.selectPage(pages[clamp(this.#pageIndex() + delta, 0, pages.length - 1)]!.id)
  }

  #pageIndex(): number {
    return DesignDocument.pageIndex(this.doc.peek(), this.pageId.peek())
  }

  addPage(): void {
    this.#showNewPage(DesignOps.addPages(this.doc.peek(), this.pageId.peek()))
  }

  duplicatePage(): void {
    this.#showNewPage(DesignOps.duplicatePage(this.doc.peek(), this.pageId.peek()))
  }

  #showNewPage(result: ReturnType<typeof DesignOps.addPages>): void {
    if (!result.ok) {
      this.toastMessage('ve-toast-page-limit')
      return
    }
    const [doc, pageId] = result.value
    batch(() => {
      this.commit(() => doc)
      this.selectPage(pageId)
    })
  }

  removePage(): void {
    const index = this.#pageIndex()
    const result = DesignOps.removePage(this.doc.peek(), this.pageId.peek())
    if (!result.ok) {
      this.toastMessage('ve-toast-page-limit')
      return
    }
    const { pages } = result.value
    batch(() => {
      this.commit(() => result.value)
      this.selectPage(pages[clamp(index, 0, pages.length - 1)]!.id)
    })
  }

  movePage(delta: number): void {
    this.commit(d => DesignOps.movePage(d, this.pageId.peek(), delta))
  }

  // ── Selection & element editing ────────────────────────────────────────────

  select(ids: readonly ElementId[]): void {
    this.selection.set(ids)
  }

  clearSelection(): void {
    this.selection.set([])
  }

  /** Changes the selected elements. A locked element only lets its lock be toggled. */
  updateSelected(f: (e: DesignElement) => DesignElement, coalesce?: string): void {
    this.commit(
      d =>
        DesignOps.updateElements(d, this.pageId.peek(), this.selection.peek(), e => {
          const next = f(e)
          return e.locked && !deepEqual({ ...next, locked: e.locked }, e) ? e : next
        }),
      coalesce,
    )
  }

  updateSelectedContent(f: (c: ElementContent) => ElementContent, coalesce?: string): void {
    this.updateSelected(e => ({ ...e, content: f(e.content) }), coalesce)
  }

  setSelectedPlacement(change: Partial<Placement>): void {
    this.updateSelected(e => ({ ...e, frame: { ...e.frame, ...change } }), 'placement')
  }

  addElement({ content, width, height }: NewElement, name?: string): void {
    const doc = this.doc.peek()
    const { trimWidthMm, trimHeightMm } = doc.format
    const pageId = this.pageId.peek()
    const id = DesignIds.freshElementId(doc)
    const w = Math.min(width, trimWidthMm * 0.9)
    const h = Math.min(height, trimHeightMm * 0.9)
    // Cascade new elements slightly so repeated clicks don't stack exactly.
    const shift = ((DesignDocument.page(doc, pageId)?.elements.length ?? 0) % 5) * 3
    const frame = Placement.make((trimWidthMm - w) / 2 + shift, (trimHeightMm - h) / 2 + shift, w, h)
    batch(() => {
      this.commit(d => DesignOps.addElement(d, pageId, DesignElement.make(id, frame, content, { name })))
      this.selection.set([id])
    })
  }

  addText(preset: TextPreset): void {
    this.addElement(textElement(preset, this.i18n.language.peek(), this.doc.peek().format))
  }

  addShape(kind: ShapeKind): void {
    this.addElement(shapeElement(kind, this.doc.peek().format))
  }

  addClipart(kind: ClipartKind): void {
    this.addElement(clipartElement(kind, this.doc.peek().format))
  }

  addPhotoSlot(): void {
    this.addElement(photoSlot(this.doc.peek().format))
  }

  addCalendar(): void {
    const { year, language } = this.templateContext()
    this.addElement(calendarElement(year, language, this.doc.peek().format))
  }

  deleteSelected(): void {
    batch(() => {
      this.commit(d => DesignOps.removeElements(d, this.pageId.peek(), this.selection.peek()))
      this.#fixSelection()
    })
  }

  duplicateSelected(): void {
    const [next, ids] = DesignOps.duplicateElements(this.doc.peek(), this.pageId.peek(), this.selection.peek())
    batch(() => {
      this.commit(() => next)
      this.selection.set(ids)
    })
  }

  reorderSelected(move: LayerMove): void {
    this.commit(d => this.selection.peek().reduce((doc, id) => DesignOps.reorder(doc, this.pageId.peek(), id, move), d))
  }

  alignSelected(mode: AlignMode): void {
    this.commit(d => DesignOps.align(d, this.pageId.peek(), this.selection.peek(), mode))
  }

  nudge(dx: number, dy: number): void {
    const ids = this.selection.peek()
    this.commit(d => DesignOps.moveElements(d, this.pageId.peek(), ids, dx, dy), `nudge-${ids.join()}`)
  }

  setBackground(fill: Fill, allPages: boolean): void {
    this.commit(
      d => (allPages ? DesignOps.setBackgroundAll(d, fill) : DesignOps.setBackground(d, this.pageId.peek(), fill)),
      'background',
    )
  }

  applyLayout(layout: PageLayout): void {
    batch(() => {
      this.commit(d => PageLayouts.apply(d, this.pageId.peek(), layout, this.i18n.language.peek()))
      this.selection.set([])
    })
  }

  // ── Photos ─────────────────────────────────────────────────────────────────

  /** Registers a picked/dropped photo (bytes already stored by the platform) and places it. */
  addPhoto(asset: ImageAsset, displayUrl: string, dropPoint?: Point): void {
    batch(() => {
      this.registerAssetUrl(asset.id, displayUrl)
      this.commit(d => DesignOps.addAsset(d, asset))
      this.placePhoto(asset.id, dropPoint)
    })
  }

  /** Puts a photo into the slot under the drop point, the selected photo slot, the first empty slot, or a new frame. */
  placePhoto(assetId: AssetId, dropPoint?: Point): void {
    const doc = this.doc.peek()
    const pageId = this.pageId.peek()
    const page = DesignDocument.page(doc, pageId)
    const isSlot = (e: DesignElement | undefined) => e !== undefined && DesignElement.isImage(e) && !e.locked
    const target =
      page &&
      ((dropPoint && page.elements.findLast(e => isSlot(e) && Placement.contains(e.frame, dropPoint))?.id) ??
        this.selection.peek().find(id => isSlot(DesignPage.element(page, id))) ??
        DesignOps.firstEmptySlot(page))
    if (target !== undefined) {
      batch(() => {
        this.commit(d => DesignOps.placeImage(d, pageId, target, assetId))
        this.selection.set([target])
      })
      return
    }
    const asset = DesignDocument.asset(doc, assetId)
    const width = doc.format.trimWidthMm * 0.6
    this.addElement({
      content: Content.Image(assetId),
      width,
      height: width / (asset ? ImageAsset.aspect(asset) : 1.5),
    })
  }

  registerAssetUrl(id: AssetId, url: string): void {
    this.assetUrls.update(urls => ({ ...urls, [id]: url }))
  }

  // ── Calendar (document-wide) ───────────────────────────────────────────────

  setCalendarStart(year: number, month: number): void {
    this.commit(d => DesignOps.setCalendarStart(d, year, month))
  }

  updateCalendars(f: (spec: CalendarSpec) => CalendarSpec): void {
    this.commit(d => DesignOps.updateAllCalendars(d, f), 'calendar-all')
  }

  // ── Die-cut / kiss-cut & auto-contour ──────────────────────────────────────

  setCutSpec(cut: CutSpec | undefined): void {
    batch(() => {
      this.commit(d => DesignOps.setCutSpec(d, cut))
      if (!cut) this.previewCut.set(false)
    })
  }

  togglePreviewCut(): void {
    this.previewCut.update(on => !on)
  }

  setCutKind(kind: CutKind): void {
    this.commit(d => DesignOps.setCutKind(d, kind))
  }

  setCutShape(shape: CutShape): void {
    this.commit(d => DesignOps.setCutShape(d, shape))
  }

  setCutBorderFill(fill: BorderFill): void {
    this.commit(d => DesignOps.setCutBorderFill(d, fill), 'cut-border-fill')
  }

  setCutBackingPadding(padMm: number): void {
    const backingPaddingMm = clamp(DesignGeometry.round2(padMm), 0, 25)
    this.commit(d => DesignOps.updateCutSpec(d, spec => ({ ...spec, backingPaddingMm })), 'cut-backing-pad')
  }

  async enableAutoContour(source: ContourSource = ContourSource.WholePage): Promise<void> {
    const current = contourOf(this.doc.peek())
    this.setCutShape(current ? { ...current, source } : CutShape.AutoContour({ source }))
    await this.retraceAutoContour(true)
  }

  async updateAutoContour(
    f: (shape: AutoContourShape) => AutoContourShape,
    options: { coalesce?: string; forceMask?: boolean } = {},
  ): Promise<void> {
    this.commit(
      d =>
        DesignOps.updateCutSpec(d, spec =>
          spec.shape._tag === 'AutoContour' ? { ...spec, shape: f(spec.shape) } : spec,
        ),
      options.coalesce,
    )
    await this.retraceAutoContour(options.forceMask)
  }

  /** Quick fix for disconnected cut islands: merges larger gaps and traces again. */
  mergeAutoContourIslands(): Promise<void> {
    return this.updateAutoContour(
      shape => ({ ...shape, bridgeGapsMm: Math.min(10, DesignGeometry.round2(shape.bridgeGapsMm + 2)) }),
      { coalesce: 'ac-bridge' },
    )
  }

  setRemoveSolidBg(enabled: boolean): Promise<void> {
    return this.#contour.setRemoveSolidBg(enabled)
  }

  retraceAutoContour(forceMask = false): Promise<void> {
    return this.#contour.retrace(forceMask)
  }

  // ── Zoom & viewport ────────────────────────────────────────────────────────

  setViewport(width: number, height: number): void {
    this.#viewport = { width, height }
    if (this.zoomMode.peek() === 'Fit') this.applyFit()
  }

  applyFit(): void {
    const box = DesignFormat.bleedBox(this.doc.peek().format)
    const { width, height } = this.#viewport
    const zoom = Math.min((width - FitMargin) / box.width, (height - FitMargin) / box.height)
    batch(() => {
      this.zoom.set(clamp(zoom, MinZoom, MaxZoom))
      this.zoomMode.set('Fit')
    })
  }

  zoomBy(factor: number): void {
    batch(() => {
      this.zoom.update(z => clamp(z * factor, MinZoom, MaxZoom))
      this.zoomMode.set('Manual')
    })
  }

  // ── Pointer gestures (called synchronously by the browser glue) ────────────

  pointerDown(target: CanvasTarget, point: Point, shift: boolean): void {
    const doc = this.doc.peek()
    const page = DesignDocument.page(doc, this.pageId.peek())
    const selected = this.selection.peek()
    if (target._tag === 'Background') {
      this.#gesture = undefined
      if (!shift) this.selection.set([])
    } else if (target._tag === 'Element') {
      const { id } = target
      if (!page || !DesignPage.element(page, id)) return
      if (shift) {
        this.#gesture = undefined
        this.selection.set(selected.includes(id) ? selected.filter(x => x !== id) : [...selected, id])
      } else {
        const next = selected.includes(id) ? selected : [id]
        this.selection.set(next)
        this.#gesture = moveGesture(point, doc.format, page, next)
      }
    } else {
      const elements = page ? selected.flatMap(id => DesignPage.element(page, id) ?? []) : []
      this.#gesture = handleGesture(target, point, elements)
    }
  }

  /** Updates the live preview; returns the previews so the glue can transform the drawn elements directly. */
  pointerMove(point: Point, shift: boolean, alt: boolean): GesturePreview[] {
    if (!this.#gesture) return []
    const { previews, guides } = previewOf(this.#gesture, point, { shift, alt })
    batch(() => {
      this.preview.set(previews)
      this.guides.set(guides)
    })
    return previews
  }

  pointerUp(point: Point, shift: boolean, alt: boolean): void {
    const gesture = this.#gesture
    batch(() => {
      this.pointerCancel()
      if (!gesture) return
      const { previews } = previewOf(gesture, point, { shift, alt })
      const pageId = this.pageId.peek()
      if (hasMoved(previews))
        this.commit(d => previews.reduce((doc, p) => DesignOps.setFrame(doc, pageId, p.id, p.current), d))
    })
  }

  pointerCancel(): void {
    this.#gesture = undefined
    batch(() => {
      this.preview.set([])
      this.guides.set([])
    })
  }

  get gestureActive(): boolean {
    return this.#gesture !== undefined
  }

  // ── Commands (keyboard & toolbar) ──────────────────────────────────────────

  run(cmd: EditorCommand): unknown {
    switch (cmd._tag) {
      case 'Undo':
        return this.undo()
      case 'Redo':
        return this.redo()
      case 'Delete':
        return this.deleteSelected()
      case 'Duplicate':
        return this.duplicateSelected()
      case 'Copy':
        this.#clipboard = this.#selectedNow()
        return
      case 'Paste':
        return this.#paste()
      case 'Deselect':
        return this.clearSelection()
      case 'SelectAll':
        return this.selection.set((this.#pageNow()?.elements ?? []).filter(e => !e.locked).map(e => e.id))
      case 'NextPage':
        return this.stepPage(1)
      case 'PrevPage':
        return this.stepPage(-1)
      case 'ZoomIn':
        return this.zoomBy(1.2)
      case 'ZoomOut':
        return this.zoomBy(1 / 1.2)
      case 'ZoomFit':
        return this.applyFit()
      case 'Save':
        return this.saveNow()
      case 'Nudge':
        return this.nudge(cmd.dx, cmd.dy)
    }
  }

  #paste(): void {
    if (this.#clipboard.length === 0) return
    const pageId = this.pageId.peek()
    const ids = DesignIds.freshElementIds(this.doc.peek(), this.#clipboard.length)
    const copies = this.#clipboard.map((e, i) => ({
      ...e,
      id: ids[i]!,
      locked: false,
      frame: Placement.moveBy(e.frame, 4, 4),
    }))
    batch(() => {
      this.commit(d => copies.reduce((doc, e) => DesignOps.addElement(doc, pageId, e), d))
      this.selection.set(ids)
    })
    // The next paste lands next to this one.
    this.#clipboard = copies
  }

  #pageNow(): DesignPage | undefined {
    return DesignDocument.page(this.doc.peek(), this.pageId.peek())
  }

  #selectedNow(): DesignElement[] {
    const page = this.#pageNow()
    return page ? this.selection.peek().flatMap(id => DesignPage.element(page, id) ?? []) : []
  }

  // ── Review & completion ────────────────────────────────────────────────────

  async openReview(): Promise<void> {
    await this.saveNow()
    this.reviewOpen.set(true)
  }

  /** Final hand-off to the host ("Use this design"): makes sure the used photos are uploaded, saves the design, and
   * hands over a low-res preview proof (never a print/cut vector) with the preflight summary.
   */
  async complete(): Promise<void> {
    const { onComplete, previewRasterizer } = this.host
    if (!onComplete) {
      this.reviewOpen.set(false)
      return
    }
    if (this.#uploads.pending) await this.uploadPendingUsedAssets(true)
    if (this.#uploads.pending) {
      this.toastMessage('ve-toast-asset-upload-required')
      return
    }
    await this.saveNow()
    const session = this.session.peek()
    if (!session) return
    const doc = this.doc.peek()
    const urls = this.assetUrls.peek()
    const project = this.#project(session)
    const front = doc.pages[0]!
    const proofSvg = DesignSvg.renderPage(doc, front, {
      assetUrl: id => urls[id],
      idPrefix: 'proof',
      clipToTrim: true,
    })
    const raster = await previewRasterizer?.rasterizePreview(doc, front, urls)
    this.reviewOpen.set(false)
    await onComplete({
      project,
      proofSvg,
      proofDataUrl: raster ?? DesignSvg.svgDataUrl(proofSvg),
      issues: DesignPreflight.check(doc),
      minimumDpi: DesignPreflight.minimumDpi(doc),
    })
  }

  async close(): Promise<void> {
    await this.#saveIfDirty()
    if (this.host.onClose) await this.host.onClose()
    else await this.goHome()
  }

  /** Shows a transient message (an i18n key, translated by the view). */
  toastMessage(key: string): void {
    this.toast.show(key)
  }

  dismissToast(): void {
    this.toast.dismiss()
  }
}
