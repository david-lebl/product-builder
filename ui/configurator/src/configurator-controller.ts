import type { UploadId } from '@mpb/artwork-core'
import {
  ConfigurationId,
  type ConfigureProductCmd,
  type Finish,
  type FinishParams,
  type FinishSelection,
  type FinishSide,
  FinishSidePolicy,
  type FinishType,
  InkConfiguration,
  type PresetId,
  type PrintingMethod,
  type ProductCatalog,
  type ProductCategory,
  ProductDimensions,
  type ProductSpecs,
  SideInk,
} from '@mpb/catalog-core'
import type { SessionToken } from '@mpb/identity-core'
import type { OrderLineId } from '@mpb/ordering-core'
import {
  type AsyncResult,
  type CategoryId,
  ComponentKey,
  type Currency,
  type Decimal,
  deepEqual,
  err,
  type FinishId,
  type Language,
  type ManufacturingSpeed,
  type MaterialId,
  ok,
  type PrintingMethodId,
  Quantity,
} from '@mpb/shared'
import {
  ArtworkUploadPayload,
  type CartLineConfiguration,
  PriceMatrixTiers,
  type StorefrontFacade,
} from '@mpb/storefront-api'
import { type BrowserPickedFile, UploadIssue } from '@mpb/ui-files'
import { type AppI18n, ComboBoxHandle, type LoadContext, Loaders, type Ref, ref } from '@mpb/ui-kit'
import { type PriceMatrixStatus, toUploadPayload } from '@mpb/ui-shared'
import { batch } from 'solid-js'
import type { DraftArtworkSlot } from './design-artwork.ts'
import {
  adaptToCatalog,
  type DraftComponent,
  type DraftConfig,
  defaultParamsFor,
  draftFromCmd,
  draftFromPreset,
  enabledEntry,
  firstEnabledCategory,
  initialDraftForCategory,
  isPresetAvailable,
  samePricing,
} from './draft.ts'
import { type CartFeedback, CartLineMode, matrixStatusOf, type QuoteStatus, quoteStatusOf } from './statuses.ts'

/** What a component's finishes may be, given its material and printing method. */
export type FinishLimits = Partial<Record<FinishType, Decimal>>
type PerComponent<A> = Readonly<Record<string, A>>

export type ConfiguratorOptions = {
  client: StorefrontFacade
  catalog: ProductCatalog
  i18n: AppI18n<Language>
  currency: () => Currency
  /** The shopper's session; the embeddable calculator has none. */
  sessionToken: () => SessionToken | undefined
  initialCategoryId?: CategoryId | undefined
  initialPresetId?: PresetId | undefined
  /** Shared with the host's own loads, so one `settled` covers both; its own registry when absent. */
  loaders?: Loaders | undefined
}

type PricingInputs = Pick<DraftConfig, 'categoryId' | 'components' | 'specs' | 'speed'>
type PricingContext = { currency: Currency; sessionToken: SessionToken | undefined; catalogRevision: number }
/** Everything the live quote depends on. */
type QuoteKey = PricingInputs & PricingContext & { language: Language }
/** Everything the price matrix depends on: not the quantity (normalized to one) and speed it lets the shopper pick. */
type MatrixKey = Omit<PricingInputs, 'speed'> & PricingContext

/** How long the add-to-cart button shows "Added ✓". */
const ADDED_FEEDBACK_MS = 1800

/** Reactive controller of the product configurator (storefront and calculator widget). */
export class ConfiguratorController {
  static readonly firstEnabledCategory = firstEnabledCategory
  static readonly isPresetAvailable = isPresetAvailable
  static readonly samePricing = samePricing
  static readonly draftFromCmd = draftFromCmd
  static readonly draftFromPreset = draftFromPreset
  static readonly initialDraftForCategory = initialDraftForCategory
  static readonly defaultParamsFor = defaultParamsFor
  static readonly quoteStatusOf = quoteStatusOf
  static readonly matrixStatusOf = matrixStatusOf

  readonly client: StorefrontFacade
  readonly i18n: AppI18n<Language>
  readonly sessionToken: () => SessionToken | undefined
  readonly catalogRef: Ref<ProductCatalog>
  readonly displayCurrency: Ref<Currency>
  readonly draft: Ref<DraftConfig>
  readonly quoteStatus = ref<QuoteStatus>({ _tag: 'Loading' })
  readonly priceMatrix = ref<PriceMatrixStatus>({ _tag: 'Loading' })
  /** Whether the quantity & speed price matrix popup is open. */
  readonly priceMatrixOpen = ref(false)
  readonly compatibleFinishesMap = ref<PerComponent<Finish[]>>({})
  readonly finishLimitsMap = ref<PerComponent<FinishLimits>>({})
  readonly materialPicker = new ComboBoxHandle()
  /** Mobile / tablet price dock: expanded into the full price-detail sheet. */
  readonly dockExpanded = ref(false)
  /** Add-to-cart button feedback shared by the desktop sidebar and the mobile dock. */
  readonly cartFeedback = ref<CartFeedback>('Idle')
  /** The customer's optional production instructions for the line being configured (sent with add-to-cart). */
  readonly productionNote = ref('')
  /** The cart line being edited or copied (`undefined` while configuring a new product). */
  readonly lineMode = ref<CartLineMode | undefined>(undefined)
  /** Background loads observing the draft (event handlers never await them). */
  readonly loaders: Loaders

  /** The draft as last loaded (category, preset, cart line, assistant proposal); the shopper's changes since make it
   * edited (see [[hasUserEdits]]).
   */
  readonly #baseline: Ref<DraftConfig>
  /** Bumped on every catalog update, so the live quote re-prices against the new catalog. */
  readonly #catalogRevision = ref(0)
  #shownMatrix: MatrixKey | undefined
  #configurations = 0

  constructor(options: ConfiguratorOptions) {
    const { catalog, initialCategoryId, initialPresetId } = options
    const category =
      (initialCategoryId && enabledEntry(catalog.categories, initialCategoryId)) ??
      firstEnabledCategory(catalog) ??
      Object.values(catalog.categories)[0]
    if (!category) throw new Error('The catalog has no product categories')
    const preset = category.presets.find(p => p.id === initialPresetId && isPresetAvailable(p, catalog))
    const draft = preset ? draftFromPreset(category, preset) : initialDraftForCategory(category, catalog)

    this.client = options.client
    this.i18n = options.i18n
    this.sessionToken = options.sessionToken
    this.catalogRef = ref(catalog)
    this.displayCurrency = ref<Currency>(options.currency() === 'EUR' ? 'EUR' : 'CZK')
    this.draft = ref(draft)
    this.#baseline = ref(draft)
    this.loaders = options.loaders ?? new Loaders()
    this.#startLoaders()
  }

  /** Waits until the live quote and price-matrix loads have caught up with the current state (tests). */
  settled(): Promise<void> {
    return this.loaders.settled()
  }

  // ── Loading a configuration ────────────────────────────────────────────────

  /** Loads a cart line's configuration (artworks and production note included) into the draft. */
  loadCartLine(cfg: CartLineConfiguration, mode: CartLineMode): void {
    this.#load({ ...draftFromCmd(cfg.cmd, cfg.speed), artworks: cfg.artworks }, cfg.productionNote ?? '', mode)
  }

  /** Loads a configuration the storefront assistant proposed (validated and priced by the engine) as a new product: no
   * preset, no artworks, no production note, no cart line. The live quote re-prices it as usual.
   */
  applyProposal(cmd: ConfigureProductCmd, speed: ManufacturingSpeed): void {
    this.#load(draftFromCmd(cmd, speed), '', undefined)
  }

  #load(draft: DraftConfig, note: string, mode: CartLineMode | undefined): void {
    batch(() => {
      this.draft.set(draft)
      this.#baseline.set(draft)
      this.productionNote.set(note)
      this.cartFeedback.set('Idle')
      this.lineMode.set(mode)
    })
  }

  /** Whether the shopper changed anything since the draft was last loaded (options, quantity or speed), attached an
   * artwork or a production note, or is editing a cart line: work that replacing the draft would lose.
   */
  hasUserEdits(): boolean {
    const draft = this.draft.peek()
    return (
      this.lineMode.peek() !== undefined ||
      Object.keys(draft.artworks).length > 0 ||
      Object.keys(draft.designs).length > 0 ||
      this.productionNote.peek().trim() !== '' ||
      !samePricing(draft, this.#baseline.peek())
    )
  }

  /** Stops editing / copying a cart line. The draft keeps its configuration but lets go of the line's artworks and
   * note, which stay with the line.
   */
  leaveLineMode(): void {
    if (this.lineMode.peek()) this.clearDraftArtworks()
  }

  /** The cart line is gone: an edit of it continues as a new product (its artworks are plain drafts now). */
  onCartLineRemoved(lineId: OrderLineId): void {
    const mode = this.lineMode.peek()
    if (mode && CartLineMode.lineId(mode) === lineId) this.lineMode.set(undefined)
  }

  selectCategory(categoryId: CategoryId): void {
    const catalog = this.catalogRef.peek()
    const category = enabledEntry(catalog.categories, categoryId)
    if (category) this.#startOver(initialDraftForCategory(category, catalog))
  }

  applyPreset(categoryId: CategoryId, presetId: PresetId): void {
    const catalog = this.catalogRef.peek()
    const category = enabledEntry(catalog.categories, categoryId)
    const preset = category?.presets.find(p => p.id === presetId && isPresetAvailable(p, catalog))
    if (category && preset) this.#startOver(draftFromPreset(category, preset))
    else this.selectCategory(categoryId)
  }

  /** Replaces the configuration, keeping the uploaded artworks of components `next` still has (they are the customer's
   * files, and an edited cart line must not lose its artwork to a preset switch).
   */
  #startOver(next: DraftConfig): void {
    const keys = new Set<string>(next.components.map(c => c.key))
    const kept = <A>(all: PerComponent<A>): PerComponent<A> =>
      Object.fromEntries(Object.entries(all).filter(([key]) => keys.has(key)))
    batch(() => {
      this.draft.update(cur => ({ ...next, artworks: kept(cur.artworks), designs: kept(cur.designs) }))
      this.#baseline.set(next)
    })
  }

  currentCategory(draft: DraftConfig, catalog: ProductCatalog): ProductCategory | undefined {
    return enabledEntry(catalog.categories, draft.categoryId)
  }

  updateCatalog(next: ProductCatalog): void {
    batch(() => {
      this.catalogRef.set(next)
      const before = this.draft.peek()
      const adapted = adaptToCatalog(before, next)
      if (!deepEqual(adapted, before)) {
        this.draft.set(adapted)
        this.#rebase(before, adapted)
      }
      this.#catalogRevision.update(r => r + 1)
    })
  }

  /** A change the shopper did not make (catalog update, pruned finishes) keeps an unedited draft unedited. */
  #rebase(before: DraftConfig, after: DraftConfig): void {
    if (samePricing(before, this.#baseline.peek())) this.#baseline.set(after)
  }

  // ── Editing ────────────────────────────────────────────────────────────────

  setDisplayCurrency(currency: Currency): void {
    this.displayCurrency.set(currency)
  }

  selectComponentTab(key: ComponentKey): void {
    this.draft.update(d => ({ ...d, activeComponentKey: key }))
  }

  updateComponent(key: ComponentKey, f: (component: DraftComponent) => DraftComponent): void {
    this.draft.update(d => ({
      ...d,
      activePresetId: undefined,
      components: d.components.map(c => (c.key === key ? f(c) : c)),
    }))
  }

  updateMaterial(key: ComponentKey, materialId: MaterialId): void {
    this.updateComponent(key, c => ({ ...c, materialId }))
  }

  /** Switches the printing method, adjusting the inks to what it can print. */
  updatePrintingMethod(key: ComponentKey, methodId: PrintingMethodId): void {
    const method: PrintingMethod | undefined = this.catalogRef.peek().printingMethods[methodId]
    const supportedInk = (ink: InkConfiguration | undefined): InkConfiguration | undefined => {
      if (!method) return ink
      if (!ink) return InkConfiguration.cmyk4_0
      return !method.supportsDoubleSided && InkConfiguration.isDoubleSided(ink) ? { ...ink, back: SideInk.blank } : ink
    }
    this.updateComponent(key, c => ({
      ...c,
      printingMethodId: methodId,
      inkConfiguration: supportedInk(c.inkConfiguration),
    }))
  }

  updateInk(key: ComponentKey, ink: InkConfiguration): void {
    this.updateComponent(key, c => ({ ...c, inkConfiguration: ink }))
  }

  /** Adds a finish with its default side and parameters, or removes it. */
  toggleFinish(key: ComponentKey, finish: Finish): void {
    this.updateComponent(key, c => ({
      ...c,
      finishes: c.finishes.some(f => f.finishId === finish.id)
        ? c.finishes.filter(f => f.finishId !== finish.id)
        : [
            ...c.finishes,
            {
              finishId: finish.id,
              requestedSide: FinishSidePolicy.defaultSide(finish.sidePolicy),
              params: defaultParamsFor(finish.paramSchema),
            },
          ],
    }))
  }

  updateFinishSide(key: ComponentKey, finishId: FinishId, side: FinishSide): void {
    this.#updateFinish(key, finishId, { requestedSide: side })
  }

  updateFinishParams(key: ComponentKey, finishId: FinishId, params: FinishParams): void {
    this.#updateFinish(key, finishId, { params })
  }

  #updateFinish(key: ComponentKey, finishId: FinishId, change: Partial<FinishSelection>): void {
    this.updateComponent(key, c => ({
      ...c,
      finishes: c.finishes.map(f => (f.finishId === finishId ? { ...f, ...change } : f)),
    }))
  }

  updateSpecs(f: (specs: ProductSpecs) => ProductSpecs): void {
    this.draft.update(d => ({ ...d, activePresetId: undefined, specs: f(d.specs) }))
  }

  updateSpeed(speed: ManufacturingSpeed): void {
    this.draft.update(d => ({ ...d, speed }))
  }

  openPriceMatrix(): void {
    this.priceMatrixOpen.set(true)
  }

  closePriceMatrix(): void {
    this.priceMatrixOpen.set(false)
  }

  /** Applies a price-matrix cell and closes the popup. */
  selectQuantityAndSpeed(quantity: Quantity, speed: ManufacturingSpeed): void {
    batch(() => {
      this.priceMatrixOpen.set(false)
      this.draft.update(d => ({ ...d, activePresetId: undefined, specs: { ...d.specs, quantity }, speed }))
    })
  }

  // ── Price dock & add to cart ───────────────────────────────────────────────

  toggleDock(): void {
    this.dockExpanded.update(open => !open)
  }

  collapseDock(): void {
    this.dockExpanded.set(false)
  }

  /** Runs the host's add-to-cart action (which returns whether it succeeded) with button feedback; a success collapses
   * the dock and briefly shows "Added ✓".
   */
  async runAddToCart(action: () => boolean | Promise<boolean>): Promise<void> {
    if (this.cartFeedback.peek() === 'Adding') return
    this.cartFeedback.set('Adding')
    let added = false
    try {
      added = await action()
    } finally {
      this.cartFeedback.set(added ? 'Added' : 'Idle')
    }
    if (!added) return
    this.collapseDock()
    setTimeout(() => {
      if (this.cartFeedback.peek() === 'Added') this.cartFeedback.set('Idle')
    }, ADDED_FEEDBACK_MS)
  }

  // ── Artwork & production note ──────────────────────────────────────────────

  /** Claims finished upload `upload` (of `file`) as the slot's draft artwork, replacing the component's previous draft.
   * Needs a session: the embeddable calculator has none and never offers uploads. Once `signal` aborts, the draft is
   * left alone.
   */
  async claimDraftArtwork(
    slot: DraftArtworkSlot,
    file: BrowserPickedFile,
    upload: UploadId,
    signal?: AbortSignal,
  ): AsyncResult<void, UploadIssue> {
    const token = this.sessionToken()
    if (!token) return err({ _tag: 'SignInRequired' })
    const { key, design } = slot
    const { specs, artworks } = this.draft.peek()
    const trim = ProductDimensions.finishedBoundingBox(specs.dimensions)
    const pages = specs.binding?.totalPages
    const payload = design
      ? ArtworkUploadPayload.make({
          file: { original: upload },
          resolutionDpi: Math.min(1200, Math.max(72, design.minimumDpi ?? 300)),
          bleedMm: Math.round(design.bleedMm),
          // Browser designs are sRGB; the server PDF pipeline converts to the press CMYK profile.
          colorSpace: 'RGB',
          pageCount: pages === undefined ? undefined : design.pageCount,
          trimSizeOverride: design.trimSize,
          designId: design.syncedToServer ? design.designId : undefined,
        })
      : toUploadPayload(file, upload, trim, pages)

    const claimed = await this.client.uploadDraftArtwork(token, key, trim, pages, payload)
    if (!claimed.ok) return err(UploadIssue.fromStorefront(claimed.error))
    signal?.throwIfAborted()
    this.draft.update(d => ({
      ...d,
      artworks: { ...d.artworks, [key]: claimed.value },
      designs: design ? { ...d.designs, [key]: design.designId } : without(d.designs, key),
    }))
    // Only now: had the claim failed, the draft would keep showing an artwork that no longer exists.
    const previous = artworks[key]
    if (previous) await this.client.deleteDraftArtwork(token, previous.id)
    return ok()
  }

  async removeDraftArtwork(key: ComponentKey): Promise<void> {
    const token = this.sessionToken()
    const existing = this.draft.peek().artworks[key]
    if (existing && token) await this.client.deleteDraftArtwork(token, existing.id)
    this.draft.update(d => ({ ...d, artworks: without(d.artworks, key), designs: without(d.designs, key) }))
  }

  /** Hands the draft's artworks and note off (to a cart line or a quick order) and ends any cart-line mode. */
  clearDraftArtworks(): void {
    batch(() => {
      this.draft.update(d => ({ ...d, artworks: {}, designs: {} }))
      this.productionNote.set('')
      this.lineMode.set(undefined)
    })
  }

  /** The production note to attach to the line (`undefined` when blank). */
  currentProductionNote(): string | undefined {
    return this.productionNote.peek().trim() || undefined
  }

  // ── Pricing ────────────────────────────────────────────────────────────────

  /** The command configuring `draft`, under a fresh configuration id. */
  buildConfigureCmd(draft: Pick<DraftConfig, 'categoryId' | 'components' | 'specs'>): ConfigureProductCmd {
    const { categoryId, components, specs } = draft
    return {
      configurationId: ConfigurationId.unsafe(`cfg-ui-${++this.#configurations}`),
      categoryId,
      components: components.length > 0 ? components : [this.#anyComponent()],
      specs,
    }
  }

  #anyComponent(): DraftComponent {
    const materials = Object.values(this.catalogRef.peek().materials)
    const material = materials.find(m => m.enabled) ?? materials[0]
    if (!material) throw new Error('The catalog has no materials')
    return { key: ComponentKey.Main, materialId: material.id, finishes: [] }
  }

  /** The loads that follow the draft:
   *   - the live quote (with compatible finishes & parameter limits) re-prices on every change of the draft's pricing
   *     inputs, currency, session, language or catalog; a change aborts the quote still in flight;
   *   - the price matrix loads while its popup is open, keyed by everything but the quantity & speed it picks.
   */
  #startLoaders(): void {
    const context = (): PricingContext => ({
      currency: this.displayCurrency(),
      sessionToken: this.sessionToken(),
      catalogRevision: this.#catalogRevision(),
    })
    this.loaders.latest(
      (): QuoteKey => {
        const { categoryId, components, specs, speed } = this.draft()
        return { categoryId, components, specs, speed, ...context(), language: this.i18n.language() }
      },
      (key, ctx) => this.#loadQuote(key, ctx),
    )
    this.loaders.observe(
      (): MatrixKey | undefined => {
        if (!this.priceMatrixOpen()) return undefined
        const { categoryId, components, specs } = this.draft()
        return { categoryId, components, specs: { ...specs, quantity: Quantity.one }, ...context() }
      },
      key => {
        if (key) this.#showPriceMatrix(key)
      },
    )
  }

  /** Refreshes compatible finishes and parameter limits, prunes finishes that became incompatible, then prices it. */
  async #loadQuote(key: QuoteKey, { wait, publish }: LoadContext): Promise<void> {
    const capabilities = await wait(Promise.all(key.components.map(c => this.#capabilitiesOf(key.categoryId, c))))
    const components = key.components.map((component, i) => {
      const finishes = capabilities[i]?.finishes
      // Unknown (the call failed) is no reason to throw away what the shopper picked.
      if (!finishes) return component
      const allowed = new Set(finishes.map(f => f.id))
      return { ...component, finishes: component.finishes.filter(f => allowed.has(f.finishId)) }
    })
    const pruned = !deepEqual(components, key.components)
    publish(() => {
      this.compatibleFinishesMap.set(Object.fromEntries(capabilities.map(c => [c.key, c.finishes ?? []])))
      this.finishLimitsMap.set(Object.fromEntries(capabilities.map(c => [c.key, c.limits])))
      if (!pruned) return
      const before = this.draft.peek()
      const after = { ...before, components }
      this.draft.set(after)
      this.#rebase(before, after)
    })
    // Pruning changed the draft, which superseded this load: the next one prices it.
    if (pruned) return
    const { currency, sessionToken, language, speed } = key
    const call = this.client.configureAndQuote(
      this.buildConfigureCmd(key),
      currency,
      speed,
      sessionToken,
      undefined,
      language,
    )
    const status = await wait(quoteStatusOf(call, 'ui-runtime'))
    publish(() => this.quoteStatus.set(status))
  }

  async #capabilitiesOf(
    categoryId: CategoryId,
    c: DraftComponent,
  ): Promise<{ key: ComponentKey; finishes: Finish[] | undefined; limits: FinishLimits }> {
    const [finishes, limits] = await Promise.all([
      answerOf(
        this.client.compatibleFinishes(
          categoryId,
          c.key,
          c.materialId,
          c.printingMethodId,
          c.finishes.map(f => f.finishId),
        ),
      ),
      answerOf(this.client.finishParameterLimits(categoryId, c.key, c.materialId, c.printingMethodId)),
    ])
    return { key: c.key, finishes, limits: limits ?? {} }
  }

  /** Shows the matrix for `key`: kept when it is already loaded, otherwise (re)loaded while the popup stays open. */
  #showPriceMatrix(key: MatrixKey): void {
    if (this.priceMatrix.peek()._tag === 'Ready' && deepEqual(this.#shownMatrix, key)) return
    this.#shownMatrix = key
    this.priceMatrix.set({ _tag: 'Loading' })
    this.loaders.fork(async ({ wait, publish }) => {
      const catalog = this.catalogRef.peek()
      const typicalRun =
        catalog.categories[key.categoryId]?.presets.find(p => isPresetAvailable(p, catalog))?.defaultSpecs.quantity ??
        100
      const call = this.client.quotePriceMatrix(
        this.buildConfigureCmd(key),
        PriceMatrixTiers.forAnchor(typicalRun),
        key.currency,
        key.sessionToken,
      )
      const status = await wait(matrixStatusOf(call, 'price-matrix'))
      publish(() => this.priceMatrix.set(status))
    })
  }
}

/** The value of a call; `undefined` when it failed (the quote call that follows reports why). */
const answerOf = <A>(call: AsyncResult<A, unknown>): Promise<A | undefined> =>
  call.then(
    r => (r.ok ? r.value : undefined),
    () => undefined,
  )

const without = <A>(all: PerComponent<A>, key: string): PerComponent<A> =>
  Object.fromEntries(Object.entries(all).filter(([k]) => k !== key))
