import type { ArtworkSubmissionView, UploadId } from '@mpb/artwork-core'
import type { PresetId, ProductCatalog, ShowcaseListing } from '@mpb/catalog-core'
import type { CustomerView } from '@mpb/customers-core'
import type { OtpChallengeId, OtpCode, SessionToken } from '@mpb/identity-core'
import type { CartView, OrderAccessKey, OrderLineId, OrderView, PaymentInstructions } from '@mpb/ordering-core'
import {
  type Address,
  type AsyncResult,
  type CategoryId,
  type ComponentKey,
  type Currency,
  deepEqual,
  type Language,
  type ManufacturingSpeed,
  type OrderId,
  ok,
  Quantity,
  Result,
} from '@mpb/shared'
import {
  CheckoutSource,
  OrderAccess,
  QuickOrderItem,
  ShopperSession,
  type SignedIn,
  StorefrontError,
  type StorefrontFacade,
} from '@mpb/storefront-api'
import {
  type CartLineMode,
  type CartLineReturn,
  ConfiguratorController,
  DesignArtwork,
  type DraftArtworkSlot,
  type DraftConfig,
} from '@mpb/ui-configurator'
import { type BlobLinks, UploadIssue, type UploadTransport } from '@mpb/ui-files'
import { type AppI18n, type LoadContext, Loaders, type Ref, ref, ThemeController, ToastState } from '@mpb/ui-kit'
import {
  FileUploads,
  PreviewModalHandle,
  ProductionNoteHandle,
  toUploadPayload,
  type UploadJob,
  type UploadZone,
} from '@mpb/ui-shared'
import { batch } from 'solid-js'
import { AppRoute } from './app-route.ts'
import { AssistantController } from './assistant/controller.ts'
import type { AssistantProposal, AssistantSetup } from './assistant/models.ts'
import { CheckoutSession } from './checkout/checkout-session.ts'
import type { LinkedOrder, OrderArtworkSlot } from './order-artwork.ts'
import { PresetLoadConcurrency, PresetPricing } from './preset-pricing.ts'
import { Semaphore } from './semaphore.ts'

export type StorefrontOptions = {
  /** Sends picked files to the storefront (in-process for the static demo, HTTP against the API server). */
  uploads: UploadTransport
  /** Download links of stored artwork files. */
  blobLinks: BlobLinks
  initialCurrency?: Currency | undefined
  initialRoute?: AppRoute | undefined
  onRouteChange?: ((route: AppRoute) => void) | undefined
  onLanguagePersist?: ((language: Language) => void) | undefined
  theme?: ThemeController | undefined
  /** Token saved by a previous visit; resumed when still valid, otherwise a new guest session starts. */
  savedSession?: SessionToken | undefined
  /** Persists the session token (browser glue: `localStorage`) so a reload resumes the same session. */
  onSessionPersist?: ((token: SessionToken) => void) | undefined
  /** Demo only: the generated OTP code, so the static showcase can display it (`undefined` against a real server). */
  demoOtpCode?: ((id: OtpChallengeId) => Promise<OtpCode | undefined>) | undefined
  /** The assistant behind the chat; absent shows no chat. */
  assistant?: AssistantSetup | undefined
}

/** What the page needs before its first paint. */
type Boot = {
  catalog: ProductCatalog
  listings: ShowcaseListing[]
  session: ShopperSession
  cart: CartView | undefined
}

const sorted = (listings: readonly ShowcaseListing[]): ShowcaseListing[] =>
  listings.toSorted((a, b) => a.sortOrder - b.sortOrder)

const artworkIdsOf = (d: DraftConfig) =>
  Object.fromEntries(Object.entries(d.artworks).map(([key, artwork]) => [key, artwork.id]))

/** Reactive storefront coordinator holding navigation, currency, auth, cart, configurator & account state. */
export class StorefrontState {
  readonly client: StorefrontFacade
  readonly i18n: AppI18n<Language>
  readonly theme: ThemeController
  readonly blobLinks: BlobLinks
  readonly demoOtpCode: (id: OtpChallengeId) => Promise<OtpCode | undefined>

  readonly catalogRef: Ref<ProductCatalog>
  readonly listingsRef: Ref<readonly ShowcaseListing[]>
  readonly route: Ref<AppRoute>
  readonly currency: Ref<Currency>
  /** The storefront session (guest until sign-in). Every shopper call sends its token. */
  readonly session: Ref<ShopperSession>
  readonly cart: Ref<CartView | undefined>
  readonly cartDrawerOpen = ref(false)
  readonly authModalOpen = ref(false)
  readonly mobileMenuOpen = ref(false)
  readonly toast = new ToastState()
  readonly cartError = ref<string | undefined>(undefined)
  readonly checkoutSession = ref<CheckoutSession | undefined>(undefined)

  readonly configurator: ConfiguratorController
  /** Prices of the presets on the product detail page (`presetQuotes`, … are its refs). */
  readonly presets: PresetPricing
  readonly presetQuotes: PresetPricing['quotes']
  readonly presetQuantities: PresetPricing['quantities']
  readonly presetSpeeds: PresetPricing['speeds']
  readonly presetMatrices: PresetPricing['matrices']

  readonly orders = ref<readonly OrderView[]>([])
  readonly orderArtworks = ref<Readonly<Record<OrderId, readonly ArtworkSubmissionView[]>>>({})
  /** The guest order of the shown order link page. */
  readonly linkedOrder = ref<LinkedOrder>({ _tag: 'Loading' })
  readonly paymentModal = ref<{ order: OrderView; instructions: PaymentInstructions } | undefined>(undefined)
  readonly artworkPreview: PreviewModalHandle
  /** Inline editor for cart / order line production instructions (one line edited at a time). */
  readonly noteEditor = new ProductionNoteHandle()

  /** The configurator's artwork uploads (one component at a time). */
  readonly draftUploads = new FileUploads<ComponentKey, DraftArtworkSlot>(slot => slot.key)
  /** The order history's artwork uploads (one slot at a time). */
  readonly orderUploads = new FileUploads<OrderArtworkSlot>(slot => slot)

  /** The assistant chat (catalog, product & builder pages); absent when the page has none. */
  readonly assistant: AssistantController | undefined
  /** Loads derived from this state (shared with the configurator); handlers never await the network. */
  readonly loaders = new Loaders()

  readonly #options: StorefrontOptions
  /** Bumped to reload the catalog & listings (e.g. after a backoffice edit). */
  readonly #catalogReload = ref(0)
  /** Bumped whenever a reloaded catalog is published, so the route's data re-prices against it. */
  readonly #catalogRevision = ref(0)
  /** Bumped to reload the signed-in customer's orders (`0` = not requested yet) and the linked guest order. */
  readonly #ordersReload: Ref<number>

  private constructor(client: StorefrontFacade, i18n: AppI18n<Language>, options: StorefrontOptions, boot: Boot) {
    const initialRoute = options.initialRoute ?? AppRoute.Catalog
    this.client = client
    this.i18n = i18n
    this.#options = options
    this.theme = options.theme ?? new ThemeController()
    this.blobLinks = options.blobLinks
    this.demoOtpCode = options.demoOtpCode ?? (async () => undefined)
    this.catalogRef = ref(boot.catalog)
    this.listingsRef = ref<readonly ShowcaseListing[]>(sorted(boot.listings))
    this.route = ref(initialRoute)
    this.currency = ref(options.initialCurrency ?? 'CZK')
    this.session = ref(boot.session)
    this.cart = ref(boot.cart)
    this.artworkPreview = new PreviewModalHandle(options.blobLinks)
    this.#ordersReload = ref(initialRoute._tag === 'Account' ? 1 : 0)
    this.configurator = new ConfiguratorController({
      client,
      catalog: boot.catalog,
      i18n,
      currency: this.currency,
      sessionToken: () => ShopperSession.token(this.session()),
      initialCategoryId:
        initialRoute._tag === 'Builder' || initialRoute._tag === 'ProductDetail' ? initialRoute.categoryId : undefined,
      initialPresetId: initialRoute._tag === 'Builder' ? initialRoute.presetId : undefined,
      loaders: this.loaders,
    })
    this.presets = new PresetPricing(client, this.catalogRef, this.configurator, this.loaders)
    this.presetQuotes = this.presets.quotes
    this.presetQuantities = this.presets.quantities
    this.presetSpeeds = this.presets.speeds
    this.presetMatrices = this.presets.matrices
    this.assistant = options.assistant && new AssistantController(options.assistant, this.loaders, this)
  }

  static async init(
    client: StorefrontFacade,
    i18n: AppI18n<Language>,
    options: StorefrontOptions,
  ): Promise<StorefrontState> {
    // Independent round-trips run concurrently (catalog, listings, session → cart), so the first paint waits for the
    // slowest one rather than their sum.
    const [catalog, listings, { session, cart }] = await Promise.all([
      client.getCatalog(),
      client.listShowcaseListings(),
      resumeSessionWithCart(client, options.savedSession),
    ])
    options.onSessionPersist?.(ShopperSession.token(session))
    const state = new StorefrontState(client, i18n, options, { catalog, listings, session, cart })
    if (options.initialRoute?._tag === 'Checkout')
      state.checkoutSession.set(await CheckoutSession.init(state, options.initialRoute.source))
    // Route data, orders & quotes load in the background: the UI mounts (showing loading states) without them.
    state.#startLoaders()
    return state
  }

  /** Waits until every load (route data, catalog, orders, configurator quotes) has caught up with the state. */
  settled(): Promise<void> {
    return this.loaders.settled()
  }

  /** Stops the page's loads. */
  close(): void {
    this.loaders.close()
  }

  /** The signed-in customer's session; `undefined` while browsing as a guest. */
  authSession = (): ShopperSession | undefined => {
    const session = this.session()
    return ShopperSession.isSignedIn(session) ? session : undefined
  }

  currentCustomer = (): CustomerView | undefined => this.session().customer

  /** The token to send with a call made now (not tracked). */
  sessionToken = (): SessionToken => ShopperSession.token(this.session.peek())

  cartItemCount = (): number => this.cart()?.lines.reduce((sum, l) => sum + l.copies, 0) ?? 0

  #adoptSession(next: ShopperSession): void {
    this.session.set(next)
    this.#options.onSessionPersist?.(ShopperSession.token(next))
  }

  // ── Navigation ─────────────────────────────────────────────────────────────

  /** Opens a page. Its data follows `route` in the background: navigating never waits for it (only a new checkout is
   * prepared first).
   */
  async navigate(next: AppRoute, syncHash = true): Promise<void> {
    const changed = !deepEqual(this.route.peek(), next)
    batch(() => {
      this.mobileMenuOpen.set(false)
      if (!changed) return
      // Leaving a page interrupts its running upload (nothing is claimed).
      this.draftUploads.cancelAll()
      this.orderUploads.cancelAll()
    })
    if (next._tag === 'Checkout') this.checkoutSession.set(await CheckoutSession.init(this, next.source))
    batch(() => {
      // A product page opens on every preset's default quantity & speed, with no prices of the previous one. Re-entering
      // the route already shown (e.g. the browser's `hashchange` echo) keeps the current prices.
      if (next._tag === 'ProductDetail' && changed) this.presets.reset()
      this.route.set(next)
      // Entering the builder starts a fresh product; re-entering it keeps the draft.
      if (next._tag === 'Builder' && next.categoryId !== undefined && changed) {
        this.configurator.clearDraftArtworks()
        if (next.presetId === undefined) this.configurator.selectCategory(next.categoryId)
        else this.configurator.applyPreset(next.categoryId, next.presetId)
      }
      if (next._tag === 'Account') this.refreshOrders()
    })
    if (syncHash) this.#options.onRouteChange?.(next)
  }

  openCatalog = (): Promise<void> => this.navigate(AppRoute.Catalog)
  openProductDetail = (categoryId: CategoryId): Promise<void> => this.navigate(AppRoute.ProductDetail(categoryId))
  openBuilder = (categoryId?: CategoryId, presetId?: PresetId): Promise<void> =>
    this.navigate(AppRoute.Builder(categoryId, presetId))
  openAccount = (): Promise<void> => this.navigate(AppRoute.Account)

  // ── Language & currency ────────────────────────────────────────────────────

  setLanguage(language: Language): void {
    this.i18n.setLanguage(language)
    this.#options.onLanguagePersist?.(language)
  }

  /** The cart keeps its currency (carts are single-currency); new lines in another one are rejected. */
  setCurrency(currency: Currency): void {
    this.currency.set(currency)
  }

  // ── Live catalog & preset quotes (product detail) ──────────────────────────

  /** Reloads the catalog & listings in the background; the current route's data then re-prices. */
  refreshCatalog(): void {
    this.#catalogReload.update(n => n + 1)
  }

  /** Starts the loads that follow this state until `close`:
   *   - the catalog, whenever a reload is asked for;
   *   - the shown route's data, re-loaded when the route, currency, session, language or catalog changes (a change
   *     interrupts everything the previous value still had in flight);
   *   - the signed-in customer's orders, on each `refreshOrders` and session change;
   *   - the picked artwork files' uploads.
   */
  #startLoaders(): void {
    const token = () => ShopperSession.token(this.session())
    this.loaders.latest(this.#catalogReload, (n, ctx) => (n === 0 ? undefined : this.#loadCatalog(ctx)))
    this.loaders.observe(
      () => ({
        route: this.route(),
        currency: this.currency(),
        token: token(),
        language: this.i18n.language(),
        catalogRevision: this.#catalogRevision(),
      }),
      key => {
        if (key.route._tag === 'ProductDetail') this.presets.show(key.route.categoryId, key)
      },
    )
    this.loaders.latest(
      () => ({ token: this.authSession() && token(), reload: this.#ordersReload() }),
      (key, ctx) => this.#loadOrders(key.token, key.reload, ctx),
    )
    this.loaders.latest(
      () => {
        const route = this.route()
        return { key: route._tag === 'OrderLink' ? route.key : undefined, token: token(), reload: this.#ordersReload() }
      },
      (link, ctx) => this.#loadLinkedOrder(link.key, link.token, ctx),
    )
    const currentToken = () => ok(this.sessionToken())
    const { uploads } = this.#options
    this.draftUploads.run(this.loaders, uploads, currentToken, (job, upload) => this.#claimDraftUpload(job, upload))
    this.orderUploads.run(this.loaders, uploads, currentToken, (job, upload) => this.#claimOrderUpload(job, upload))
  }

  /** The configurator drop zone of component `key`. */
  draftArtworkZone = (key: ComponentKey): UploadZone => this.draftUploads.zone({ key })

  /** Uploads a Visual Editor design's proof as component `key`'s artwork (in the background, like a dropped file). */
  attachDesignArtwork(key: ComponentKey, design: DesignArtwork): void {
    this.draftUploads.pick({ key, design }, DesignArtwork.proofFile(design))
  }

  async #claimDraftUpload(job: UploadJob<DraftArtworkSlot>, upload: UploadId): AsyncResult<void, UploadIssue> {
    const claimed = await this.configurator.claimDraftArtwork(job.target, job.file, upload)
    if (claimed.ok)
      this.showToast(this.i18n.now(job.target.design ? 'cfg-design-attached-toast' : 'cfg-artwork-uploaded-toast'))
    return claimed
  }

  /** Claims an order upload — for a guest order link from any session, for an own order once signed in. */
  async #claimOrderUpload(job: UploadJob<OrderArtworkSlot>, upload: UploadId): AsyncResult<void, UploadIssue> {
    const { target } = job
    const payload = toUploadPayload(job.file, upload, target.expectedTrim, target.expectedPages)
    const token = this.sessionToken()
    const claimed = await (target._tag === 'Revision'
      ? this.client.reuploadOrderArtwork(token, target.order, target.artworkId, payload)
      : this.client.uploadOrderLineArtwork(token, target.order, target.lineIndex, target.componentKey, payload))
    if (!claimed.ok) return { ok: false, error: UploadIssue.fromStorefront(claimed.error) }
    this.refreshOrders()
    this.showToast(
      this.i18n.now(target._tag === 'Revision' ? 'account-artwork-reuploaded' : 'account-artwork-uploaded'),
    )
    return ok()
  }

  async #loadCatalog(ctx: LoadContext): Promise<void> {
    const [catalog, listings] = await ctx.wait(
      Promise.all([this.client.getCatalog(), this.client.listShowcaseListings()]),
    )
    ctx.publish(() => {
      this.catalogRef.set(catalog)
      this.listingsRef.set(sorted(listings))
      this.configurator.updateCatalog(catalog)
      this.#catalogRevision.update(n => n + 1)
    })
  }

  /** Sets the quick-start quantity of one preset and re-prices only that preset. */
  setPresetQuantity(categoryId: CategoryId, presetId: PresetId, quantity: Quantity): void {
    this.presets.select(categoryId, presetId, quantity)
  }

  /** Sets both quantity and production speed for a preset and re-prices only that preset. */
  setPresetQuantityAndSpeed(
    categoryId: CategoryId,
    presetId: PresetId,
    quantity: Quantity,
    speed: ManufacturingSpeed,
  ): void {
    this.presets.select(categoryId, presetId, quantity, speed)
  }

  // ── Auth & account ─────────────────────────────────────────────────────────

  async completeAuth({ session, droppedCartLines }: SignedIn): Promise<void> {
    this.#adoptSession(session)
    await this.refreshCart() // a guest cart merges into the customer's on sign-in
    this.authModalOpen.set(false)
    // The configurator, the route's data and the orders follow the new session by themselves.
    this.#refreshCheckout(open => open.applyAccountPrefill())
    const name = ShopperSession.displayName(session)
    this.showToast(
      droppedCartLines.length === 0
        ? this.i18n.now('auth-welcome-toast', { name })
        : this.i18n.now('auth-welcome-dropped-toast', { name, count: String(droppedCartLines.length) }),
    )
  }

  async signOut(): Promise<void> {
    const guest = await this.client.logout(this.sessionToken())
    batch(() => {
      this.#adoptSession(guest)
      this.cart.set(undefined)
      this.orders.set([])
      this.orderArtworks.set({})
      this.paymentModal.set(undefined)
      this.assistant?.clear() // the conversation is in memory only and ends with the sign-in
    })
    this.#refreshCheckout(open => open.refreshPreview())
    this.showToast(this.i18n.now('auth-signed-out-toast'))
  }

  /** Refreshes the open checkout (after the session changed) without awaiting it. A late result only touches that
   * checkout session, which a new checkout replaces.
   */
  #refreshCheckout(refresh: (open: CheckoutSession) => Promise<void>): void {
    const open = this.route.peek()._tag === 'Checkout' ? this.checkoutSession.peek() : undefined
    if (open) this.loaders.spawn(() => refresh(open))
  }

  /** Reloads the signed-in customer's orders (and their artworks) in the background. */
  refreshOrders(): void {
    this.#ordersReload.update(n => n + 1)
  }

  async #loadOrders(token: SessionToken | undefined, reload: number, ctx: LoadContext): Promise<void> {
    if (token !== undefined && reload === 0) return // not asked for yet
    const orders = token === undefined ? undefined : await ctx.wait(this.client.listMyOrders(token))
    if (token === undefined || !orders?.ok)
      return ctx.publish(() => {
        this.orders.set([])
        this.orderArtworks.set({})
      })
    ctx.publish(() => this.orders.set(orders.value))
    const permits = new Semaphore(PresetLoadConcurrency)
    const artworks = await Promise.all(
      orders.value.map(async ({ id }) => {
        const listed = await permits.withPermit(ctx, () => this.client.listOrderArtworks(token, OrderAccess.Mine(id)))
        return [id, listed.ok ? listed.value : []] as const
      }),
    )
    ctx.publish(() => this.orderArtworks.set(Object.fromEntries(artworks)))
  }

  /** Loads the guest order a link opens (with its artworks). A reload keeps the shown order until it is replaced. */
  async #loadLinkedOrder(key: OrderAccessKey | undefined, token: SessionToken, ctx: LoadContext): Promise<void> {
    const show = (view: LinkedOrder) => ctx.publish(() => this.linkedOrder.set(view))
    if (key === undefined) return show({ _tag: 'Loading' })
    const access = OrderAccess.Link(key)
    const order = await ctx.wait(this.client.getOrder(token, access))
    const artworks = order.ok ? await ctx.wait(this.client.listOrderArtworks(token, access)) : order
    if (order.ok && artworks.ok) return show({ _tag: 'Loaded', key, order: order.value, artworks: artworks.value })
    if (artworks.ok) return
    const { error } = artworks
    const unknown = error._tag === 'OrderFailure' && error.error._tag === 'OrderLinkNotFound'
    show(unknown ? { _tag: 'NotFound' } : { _tag: 'Failed', message: StorefrontError.message(error) })
  }

  /** Replaces `updated` wherever it is shown (order history, the linked guest order). */
  #showUpdatedOrder(updated: OrderView): void {
    batch(() => {
      this.orders.update(orders => orders.map(o => (o.id === updated.id ? updated : o)))
      this.linkedOrder.update(l => (l._tag === 'Loaded' && l.order.id === updated.id ? { ...l, order: updated } : l))
    })
  }

  /** Links the guest order of `key` to the signed-in customer's account, opens their account (with the order now in
   * their history) and announces the link.
   */
  async linkGuestOrderToAccount(key: OrderAccessKey): Promise<void> {
    const linked = await this.client.linkGuestOrderToAccount(this.sessionToken(), key)
    if (!linked.ok) return this.#showError(linked.error)
    this.paymentModal.set(undefined)
    await this.openAccount()
    this.showToast(this.i18n.now('order-link-linked-toast', { number: linked.value.orderNumber }))
  }

  async updateMyAddresses(
    billingAddress: Address,
    shippingAddresses: readonly Address[],
    defaultShippingIndex: number | undefined,
  ): Promise<void> {
    if (!ShopperSession.isSignedIn(this.session.peek())) return
    const token = this.sessionToken()
    const updated = await this.client.updateMyAddresses(token, billingAddress, shippingAddresses, defaultShippingIndex)
    if (!updated.ok) return this.#showError(updated.error)
    this.session.update(session => ({ ...session, customer: updated.value }))
    this.showToast(this.i18n.now('account-addresses-saved'))
  }

  async openPaymentInstructions(order: OrderView, access: OrderAccess): Promise<void> {
    const instructions = await this.client.getOrderPaymentInstructions(this.sessionToken(), access)
    if (instructions.ok) this.paymentModal.set({ order, instructions: instructions.value })
    else this.#showError(instructions.error)
  }

  closePaymentInstructions = (): void => this.paymentModal.set(undefined)

  notifyLinkCopied = (_url: string): void => this.showToast(this.i18n.now('cfg-artwork-link-copied'))

  // ── Assistant ──────────────────────────────────────────────────────────────

  /** "Apply to configurator" on an assistant proposal: loads it into the builder, after a confirmation when that would
   * replace the shopper's own changes. Adding it to the basket stays the configurator's button.
   */
  async applyAssistantProposal(proposal: AssistantProposal): Promise<void> {
    if (!this.assistant) return
    if (!this.configurator.hasUserEdits()) return this.#loadAssistantProposal(proposal)
    this.assistant.confirm.open({
      title: this.i18n.now('assistant-replace-title'),
      message: this.i18n.now('assistant-replace-message'),
      confirmLabel: this.i18n.now('assistant-replace-confirm'),
      cancelLabel: this.i18n.now('assistant-replace-cancel'),
      tone: 'Amber',
      onConfirm: () => this.#loadAssistantProposal(proposal),
    })
  }

  async #loadAssistantProposal(proposal: AssistantProposal): Promise<void> {
    await this.openBuilder(proposal.cmd.categoryId)
    this.configurator.applyProposal(proposal.cmd, proposal.speed)
    this.assistant?.close()
    this.showToast(this.i18n.now('assistant-applied-toast'))
  }

  // ── Shopping cart ──────────────────────────────────────────────────────────

  /** Loads the session's cart (`undefined` until something is added). A failed load keeps the cart shown and reports. */
  async refreshCart(): Promise<void> {
    await this.#cartOp(token => this.client.getCart(token))
  }

  /** Runs a cart operation for the session; stores the resulting cart (`undefined` = no cart) or the error. Returns
   * whether it succeeded.
   */
  async #cartOp(op: (token: SessionToken) => AsyncResult<CartView | undefined, StorefrontError>): Promise<boolean> {
    const updated = await op(this.sessionToken())
    batch(() => {
      if (updated.ok) this.cart.set(updated.value)
      this.cartError.set(updated.ok ? undefined : StorefrontError.message(updated.error))
    })
    return updated.ok
  }

  /** The configurator's main action: saves an edited cart line, otherwise adds the draft as a new line. */
  addDraftToCart(d: DraftConfig): Promise<boolean> {
    const mode = this.configurator.lineMode.peek()
    return mode?._tag === 'Edit'
      ? this.#saveEditedCartLine(d, mode.editedLineId, mode.returnTo)
      : this.#addNewCartLine(d)
  }

  /** Re-opens a cart line in the configurator to change it (`returnTo`: where saving leads). */
  editCartLine(lineId: OrderLineId, returnTo: CartLineReturn = 'CartDrawer'): Promise<void> {
    return this.#openCartLine(lineId, { _tag: 'Edit', editedLineId: lineId, returnTo })
  }

  /** Opens a copy of a cart line in the configurator, to add a slight alternative of it as a new line. */
  copyCartLine(lineId: OrderLineId): Promise<void> {
    return this.#openCartLine(lineId, { _tag: 'Copy', sourceLineId: lineId })
  }

  async #openCartLine(lineId: OrderLineId, mode: CartLineMode): Promise<void> {
    const line = await this.client.getCartLineConfiguration(this.sessionToken(), lineId)
    if (!line.ok) return this.#showError(line.error)
    this.cartDrawerOpen.set(false)
    await this.openBuilder(line.value.cmd.categoryId)
    this.configurator.loadCartLine(line.value, mode)
  }

  async #saveEditedCartLine(d: DraftConfig, lineId: OrderLineId, returnTo: CartLineReturn): Promise<boolean> {
    this.cartError.set(undefined)
    const updated = await this.client.updateCartLineConfiguration(
      this.sessionToken(),
      lineId,
      this.configurator.buildConfigureCmd(d),
      this.currency.peek(),
      d.speed,
      artworkIdsOf(d),
      this.configurator.currentProductionNote(),
    )
    if (!updated.ok) {
      this.#showError(updated.error)
      return false
    }
    batch(() => {
      this.cart.set(updated.value)
      this.configurator.clearDraftArtworks()
      this.showToast(this.i18n.now('cart-line-updated-toast'))
    })
    if (returnTo === 'CartDrawer') this.cartDrawerOpen.set(true)
    else await this.#returnToCartCheckout()
    return true
  }

  /** Back to the cart checkout the shopper left to edit a line, keeping what they already filled in. */
  async #returnToCartCheckout(): Promise<void> {
    const target = AppRoute.Checkout(CheckoutSource.FromCart)
    const open = this.checkoutSession.peek()
    if (open?.source._tag !== 'FromCart') return this.navigate(target)
    this.route.set(target)
    this.#options.onRouteChange?.(target)
    await open.refreshPreview()
  }

  /** Adds `d` as a new cart line (opening the cart drawer); returns whether it succeeded. `fromConfigurator` is false
   * for a preset added straight from a product page, which must leave the configurator's draft alone.
   */
  async #addNewCartLine(d: DraftConfig, fromConfigurator = true): Promise<boolean> {
    this.cartError.set(undefined)
    const updated = await this.client.addConfiguredProductToCart(
      this.sessionToken(),
      this.configurator.buildConfigureCmd(d),
      this.currency.peek(),
      d.speed,
      Quantity.one,
      artworkIdsOf(d),
      fromConfigurator ? this.configurator.currentProductionNote() : undefined,
    )
    if (!updated.ok) {
      this.#showError(updated.error)
      return false
    }
    batch(() => {
      this.cart.set(updated.value)
      if (fromConfigurator) this.configurator.clearDraftArtworks()
      this.cartDrawerOpen.set(true)
      this.showToast(this.i18n.now('cfg-added-toast'))
    })
    return true
  }

  async addPresetToCart(categoryId: CategoryId, presetId: PresetId): Promise<void> {
    const draft = this.presets.draft(categoryId, presetId)
    if (draft) await this.#addNewCartLine(draft, false)
  }

  /** Starts a "buy now" checkout. Sends only the configuration; the backend re-prices it on every checkout call. */
  async startQuickOrder(d: DraftConfig): Promise<void> {
    const item = QuickOrderItem.make({
      cmd: this.configurator.buildConfigureCmd(d),
      currency: this.currency.peek(),
      speed: d.speed,
      artworkIds: artworkIdsOf(d),
      productionNote: this.configurator.currentProductionNote(),
    })
    this.configurator.clearDraftArtworks()
    await this.navigate(AppRoute.Checkout(CheckoutSource.QuickSingleLine(item)))
  }

  async startPresetQuickOrder(categoryId: CategoryId, presetId: PresetId): Promise<void> {
    const draft = this.presets.draft(categoryId, presetId)
    if (draft) await this.startQuickOrder(draft)
  }

  async startCartCheckout(): Promise<void> {
    if (!this.cart.peek()?.lines.length) return
    this.cartDrawerOpen.set(false)
    await this.navigate(AppRoute.Checkout(CheckoutSource.FromCart))
  }

  async updateCartLineCopies(lineId: OrderLineId, copies: number): Promise<void> {
    if (copies < 1) return this.removeCartLine(lineId)
    await this.#cartOp(token => this.client.updateCartLineCopies(token, lineId, Quantity.unsafe(copies)))
  }

  /** Saves an order line's production instructions (allowed until the order is accepted); returns whether it did. */
  async updateOrderLineProductionNote(
    access: OrderAccess,
    lineId: OrderLineId,
    note: string | undefined,
  ): Promise<boolean> {
    const updated = await this.client.updateOrderLineProductionNote(this.sessionToken(), access, lineId, note)
    if (updated.ok) {
      this.#showUpdatedOrder(updated.value)
      this.showToast(this.i18n.now('note-production-saved'))
    } else this.#showError(updated.error)
    return updated.ok
  }

  async removeCartLine(lineId: OrderLineId): Promise<void> {
    if (await this.#cartOp(token => this.client.removeCartLine(token, lineId)))
      this.configurator.onCartLineRemoved(lineId)
  }

  async clearCart(): Promise<void> {
    const lines = this.cart.peek()?.lines ?? []
    const cleared = await this.#cartOp(async token => Result.map(await this.client.clearCart(token), () => undefined))
    if (!cleared) return
    for (const line of lines) this.configurator.onCartLineRemoved(line.lineId)
  }

  async applyCartPromo(code: string): Promise<void> {
    const trimmed = code.trim()
    if (trimmed) await this.#cartOp(token => this.client.applyCartPromo(token, trimmed))
  }

  async removeCartPromo(): Promise<void> {
    await this.#cartOp(token => this.client.removeCartPromo(token))
  }

  onOrderPlaced(source: CheckoutSource): void {
    if (source._tag === 'FromCart') this.cart.set(undefined)
    this.refreshOrders()
  }

  showToast(message: string): void {
    this.toast.show(message)
  }

  dismissToast(): void {
    this.toast.dismiss()
  }

  #showError(error: StorefrontError): void {
    this.showToast(StorefrontError.message(error))
  }
}

/** Resumes (or starts) the shopper session and loads its cart. A freshly started session has an empty cart, so the
 * cart round-trip only happens when a saved session was actually resumed.
 */
async function resumeSessionWithCart(
  client: StorefrontFacade,
  saved: SessionToken | undefined,
): Promise<{ session: ShopperSession; cart: CartView | undefined }> {
  const resumed = saved === undefined ? undefined : await client.currentSession(saved)
  if (!resumed?.ok) return { session: await client.startSession(), cart: undefined }
  const session = resumed.value
  if (ShopperSession.token(session) !== saved) return { session, cart: undefined }
  const cart = await client.getCart(ShopperSession.token(session))
  return { session, cart: cart.ok ? cart.value : undefined }
}
