import type { ArtworkSubmissionView, UploadId } from '@mpb/artwork-core'
import {
  type BackofficeDashboardSummary,
  BackofficeError,
  type BackofficeFacade,
  type CustomerDetailView,
  type MarginSimulationCmd,
  type MarginSimulationResult,
  type StaffArtworkUploadPayload,
  type StaffAuthResult,
  type StoreDeliverySettingsView,
} from '@mpb/backoffice-api'
import type {
  CompatibilityRule,
  CompatibilityRuleset,
  Finish,
  Material,
  PrintingMethod,
  ProductCatalog,
  ProductCategory,
  RuleId,
  ShowcaseListing,
} from '@mpb/catalog-core'
import type {
  CompanyLookupError,
  CustomerStatus,
  CustomerView,
  PaymentTerms,
  RegisterCustomerCmd,
  RegisteredCompany,
  UpdateCustomerProfileCmd,
} from '@mpb/customers-core'
import type {
  DesignSnapshot,
  ProductionFileRole,
  ProductionOutput,
  ProductionOutputId,
  ProductionProfile,
  ProductionProfileId,
} from '@mpb/design-core'
import type { CreateStaffCmd, EmployeeRole, SessionToken, StaffMemberView } from '@mpb/identity-core'
import type {
  BankAccountConfig,
  CourierServiceOption,
  DeliveryOptionId,
  EditOrderLineCmd,
  OrderStatus,
  OrderStatusKind,
  OrderView,
  PaymentStatus,
  ShopPickupLocation,
} from '@mpb/ordering-core'
import {
  AgreementTarget,
  type CustomerPriceAgreement,
  type Pricelist,
  type ProductionCostSheet,
  type PromoCode,
} from '@mpb/pricing-core'
import {
  type ArtworkId,
  type AsyncResult,
  absurd,
  BlobError,
  Bytes,
  blobResult,
  type CategoryId,
  type Currency,
  type CustomerId,
  type CustomerTier,
  type DesignSnapshotId,
  type Dimension2D,
  type DiscountCodeId,
  EmailAddress,
  type EmployeeId,
  err,
  type FinishId,
  type Language,
  type MaterialId,
  NonEmptyString,
  type Ok,
  type OrderId,
  ok,
  type PrintingMethodId,
  Result,
} from '@mpb/shared'
import { type BlobLinks, UploadIssue, type UploadTransport } from '@mpb/ui-files'
import { type AppI18n, type I18nArgs, Loaders, ref, ThemeController, ToastState } from '@mpb/ui-kit'
import { ArtworkPreviewHandle, FileUploads, toUploadPayload, type UploadJob } from '@mpb/ui-shared'
import { batch } from 'solid-js'
import { AdminRoute } from './admin-route.ts'
import { StaffArtworkSlot } from './staff-artwork-slot.ts'

/** What the backoffice needs from its host; everything but the first four is optional. */
export type BackofficeStateOptions = {
  client: BackofficeFacade
  i18n: AppI18n<Language>
  /** Sends picked files to the backoffice (in-process for the static demo, HTTP against the API server). */
  uploads: UploadTransport
  /** Download links of stored artwork files. */
  blobLinks: BlobLinks
  initialRoute?: AdminRoute
  onRouteChange?: (route: AdminRoute) => void
  onLanguagePersist?: (language: Language) => void
  onDataMutated?: () => unknown
  theme?: ThemeController
  /** Token saved by a previous visit; resumed when still valid, otherwise cleared and the login gate is shown. */
  savedSession?: SessionToken | undefined
  /** Persists or clears the staff session token (browser glue: `localStorage`) so a reload stays signed in. */
  onSessionPersist?: (token: SessionToken | undefined) => void
  /** Triggers a browser download from authenticated binary bytes (manufacturing PDFs). */
  onDownloadBytes?: (fileName: string, contentType: string, bytes: Uint8Array<ArrayBuffer>) => unknown
  /** Load the initial route's data for a resumed session now. The unified SPA passes `false` when it boots into the
   * storefront: staff data then loads on the first `navigate` into `#/admin` instead of delaying the first paint.
   */
  loadRouteData?: boolean
}

type Agreed = Pick<CustomerPriceAgreement, 'target' | 'currency'>

/** Reactive backoffice coordinator: staff auth, routing, order intake, catalog, pricing, customers, staff & store
 * settings. Every operation reports its own failure in `errorBanner`; editors that must stay open on a failure get a
 * `boolean` (or `undefined`) back.
 */
export class BackofficeState {
  readonly client: BackofficeFacade
  readonly i18n: AppI18n<Language>
  readonly theme: ThemeController
  readonly blobLinks: BlobLinks

  readonly route = ref<AdminRoute>(AdminRoute.Dashboard)
  readonly auth = ref<StaffAuthResult | undefined>(undefined)
  readonly dashboard = ref<BackofficeDashboardSummary | undefined>(undefined)

  readonly orders = ref<readonly OrderView[]>([])
  readonly orderStatusFilter = ref<OrderStatusKind | undefined>(undefined)
  readonly orderSearch = ref('')
  readonly selectedOrder = ref<OrderView | undefined>(undefined)
  readonly selectedOrderArtwork = ref<readonly ArtworkSubmissionView[]>([])
  readonly productionProfiles = ref<readonly ProductionProfile[]>([])
  readonly selectedOrderSnapshots = ref<readonly DesignSnapshot[]>([])
  readonly selectedOrderProductionOutputs = ref<readonly ProductionOutput[]>([])
  readonly generatingProductionFor = ref<DesignSnapshotId | undefined>(undefined)
  readonly artworkPreview: ArtworkPreviewHandle

  readonly catalog = ref<ProductCatalog | undefined>(undefined)
  readonly ruleset = ref<CompatibilityRuleset | undefined>(undefined)

  readonly pricelists = ref<readonly Pricelist[]>([])
  readonly agreements = ref<readonly CustomerPriceAgreement[]>([])
  readonly promoCodes = ref<readonly PromoCode[]>([])
  readonly costSheets = ref<readonly ProductionCostSheet[]>([])
  readonly pricingFocusTab = ref('simulator')
  readonly pricingFocusCustomerId = ref<CustomerId | undefined>(undefined)

  readonly customers = ref<readonly CustomerView[]>([])
  readonly customerStatusFilter = ref<CustomerStatus | undefined>(undefined)
  readonly customerSearch = ref('')
  readonly selectedCustomer = ref<CustomerDetailView | undefined>(undefined)

  readonly staffMembers = ref<readonly StaffMemberView[]>([])
  readonly deliverySettings = ref<StoreDeliverySettingsView | undefined>(undefined)

  readonly mobileNavOpen = ref(false)
  readonly toast = new ToastState()
  readonly errorBanner = ref<string | undefined>(undefined)
  readonly busy = ref(false)

  /** Background loads (staff uploads); handlers never await them. */
  readonly loaders = new Loaders()
  /** The order detail's staff artwork uploads (one drop zone per slot). */
  readonly staffUploads = new FileUploads<string, StaffArtworkSlot>(StaffArtworkSlot.key)

  readonly #options: BackofficeStateOptions
  readonly #viewState = new Map<string, unknown>()
  #detailLoads = 0

  private constructor(options: BackofficeStateOptions, resumed: StaffAuthResult | undefined) {
    this.#options = options
    this.client = options.client
    this.i18n = options.i18n
    this.theme = options.theme ?? new ThemeController()
    this.blobLinks = options.blobLinks
    this.artworkPreview = new ArtworkPreviewHandle(options.blobLinks)
    this.route.set(options.initialRoute ?? AdminRoute.Dashboard)
    this.auth.set(resumed)
    this.staffUploads.run(
      this.loaders,
      options.uploads,
      () => Result.fromOption(this.#token(), () => signInRequired),
      (job, upload) => this.#claimStaffUpload(job, upload),
    )
  }

  /** Resumes a saved staff session if it is still valid, and loads the initial route's data. */
  static async init(options: BackofficeStateOptions): Promise<BackofficeState> {
    const { savedSession, client } = options
    const resumed =
      savedSession === undefined ? undefined : Result.toOption(await client.validateStaffSession(savedSession))
    if (resumed) options.onSessionPersist?.(resumed.session.token)
    else if (savedSession !== undefined) options.onSessionPersist?.(undefined)
    const state = new BackofficeState(options, resumed)
    if (resumed && options.loadRouteData !== false) await state.refreshCurrentRoute()
    return state
  }

  /** Waits until background loads (uploads) and event handlers have finished (tests). */
  settled(): Promise<void> {
    return this.loaders.settled()
  }

  /** View state (table search & page, active tab, form drafts) that outlives its view: routed views are re-created on
   * every visit, and find it again under `key` until the staff member signs out.
   */
  remember<T>(key: string, create: () => T): T {
    if (!this.#viewState.has(key)) this.#viewState.set(key, create())
    return this.#viewState.get(key) as T
  }

  // ── Roles ──────────────────────────────────────────────────────────────────

  currentRoles(auth = this.auth()): readonly EmployeeRole[] {
    return auth?.employee.roles ?? []
  }

  canIntake(auth = this.auth()): boolean {
    return this.#hasRole(auth, 'Operator', 'Manager', 'Admin')
  }

  canManage(auth = this.auth()): boolean {
    return this.#hasRole(auth, 'Manager', 'Admin')
  }

  isAdmin(auth = this.auth()): boolean {
    return this.#hasRole(auth, 'Admin')
  }

  #hasRole(auth: StaffAuthResult | undefined, ...roles: EmployeeRole[]): boolean {
    return this.currentRoles(auth).some(r => roles.includes(r))
  }

  // ── Calls & messages ───────────────────────────────────────────────────────

  #token(): SessionToken | undefined {
    return this.auth.peek()?.session.token
  }

  /** Calls the facade with the staff session. A failure goes to the error banner (a dead session also signs out) and
   * yields `undefined`.
   */
  async #call<A>(f: (token: SessionToken) => AsyncResult<A, BackofficeError>): Promise<Ok<A> | undefined> {
    const token = this.#token()
    if (token === undefined) return undefined
    const res = await f(token)
    if (res.ok) return res
    if (res.error._tag === 'Unauthenticated' || res.error._tag === 'NotAnEmployeeSession') {
      this.auth.set(undefined)
      this.#viewState.clear()
      this.#options.onSessionPersist?.(undefined)
    }
    this.errorBanner.set(BackofficeError.message(res.error))
    return undefined
  }

  /** `#call`, then on success `refresh` and a toast. Yields whether it succeeded. */
  async #mutate(
    f: (token: SessionToken) => AsyncResult<unknown, BackofficeError>,
    options: { refresh: () => Promise<unknown>; toast?: string; notifyMutated?: boolean },
  ): Promise<boolean> {
    if (!(await this.#call(f))) return false
    await options.refresh()
    if (options.notifyMutated !== false) await this.#options.onDataMutated?.()
    this.#toast(options.toast ?? 'adm-toast-saved')
    return true
  }

  /** `raw` trimmed, or `undefined` after showing `missingMessage` when it is empty. */
  #required(raw: string, missingMessage: string): NonEmptyString | undefined {
    const text = Result.toOption(NonEmptyString.of(raw))
    if (text === undefined) this.errorBanner.set(missingMessage)
    return text
  }

  #toast(key: string, args?: I18nArgs): void {
    this.showToast(this.i18n.now(key, args))
  }

  showToast(message: string): void {
    this.toast.show(message)
  }

  dismissToast(): void {
    this.toast.dismiss()
  }

  dismissError(): void {
    this.errorBanner.set(undefined)
  }

  /** Company registry (ARES) lookup for the customer forms; errors stay in the form (no error banner). */
  async lookupCompany(query: string): AsyncResult<RegisteredCompany, CompanyLookupError> {
    const token = this.#token()
    if (token === undefined) return err({ _tag: 'RegistryUnavailable', detail: 'not signed in' })
    return Result.mapError(await this.client.lookupCompany(token, query), e =>
      e._tag === 'CompanyLookupFailure'
        ? e.error
        : { _tag: 'RegistryUnavailable', detail: BackofficeError.message(e) },
    )
  }

  setLanguage(language: Language): void {
    this.i18n.setLanguage(language)
    this.#options.onLanguagePersist?.(language)
  }

  // ── Authentication ─────────────────────────────────────────────────────────

  async login(emailRaw: string, passwordRaw: string): AsyncResult<StaffAuthResult, string> {
    batch(() => {
      this.errorBanner.set(undefined)
      this.busy.set(true)
    })
    try {
      const email = EmailAddress.of(emailRaw)
      if (!email.ok) return email
      const password = NonEmptyString.of(passwordRaw)
      if (!password.ok) return password
      const res = await this.client.loginStaff(email.value, password.value)
      if (!res.ok) return err(BackofficeError.message(res.error))
      this.auth.set(res.value)
      this.#options.onSessionPersist?.(res.value.session.token)
      await this.refreshCurrentRoute()
      this.#toast('adm-toast-signed-in', { name: res.value.employee.displayName })
      return res
    } finally {
      this.busy.set(false)
    }
  }

  async logout(): Promise<void> {
    const token = this.#token()
    if (token !== undefined) await this.client.logoutStaff(token)
    batch(() => {
      this.auth.set(undefined)
      this.dashboard.set(undefined)
      this.orders.set([])
      this.selectedOrder.set(undefined)
      this.selectedOrderArtwork.set([])
      this.customers.set([])
      this.selectedCustomer.set(undefined)
      this.staffMembers.set([])
      this.errorBanner.set(undefined)
    })
    this.#viewState.clear()
    this.#options.onSessionPersist?.(undefined)
    this.#toast('adm-toast-signed-out')
  }

  // ── Routing & data loading ─────────────────────────────────────────────────

  async navigate(next: AdminRoute, options: { syncHash?: boolean } = {}): Promise<void> {
    batch(() => {
      // Leaving a page stops its running upload (nothing is claimed).
      if (AdminRoute.toHash(this.route.peek()) !== AdminRoute.toHash(next)) this.staffUploads.cancelAll()
      this.mobileNavOpen.set(false)
      this.errorBanner.set(undefined)
      this.route.set(next)
    })
    if (options.syncHash !== false) this.#options.onRouteChange?.(next)
    await this.refreshRoute(next)
  }

  refreshCurrentRoute(): Promise<void> {
    return this.refreshRoute(this.route.peek())
  }

  async refreshRoute(route: AdminRoute): Promise<void> {
    if (this.#token() === undefined) return
    switch (route._tag) {
      case 'Dashboard':
        return this.refreshDashboard()
      case 'Orders':
        return this.refreshOrders()
      case 'OrderDetail':
        return this.refreshOrderDetail(route.orderId)
      case 'Catalog':
        return this.refreshCatalog()
      case 'Pricing':
        return this.refreshPricing()
      case 'Customers':
        return this.refreshCustomers()
      case 'StaffAndSettings':
        return this.refreshStaffAndSettings()
      default:
        return absurd(route)
    }
  }

  async refreshDashboard(): Promise<void> {
    const res = await this.#call(t => this.client.getDashboardSummary(t))
    if (res) this.dashboard.set(res.value)
  }

  async refreshOrders(): Promise<void> {
    const res = await this.#call(t => this.client.listOrders(t))
    if (res) this.orders.set(res.value)
  }

  /** Loads everything the order detail shows; the order asked for last wins. */
  async refreshOrderDetail(orderId: OrderId): Promise<void> {
    const load = ++this.#detailLoads
    const [order, artwork, snapshots, outputs, profiles] = await Promise.all([
      this.#call(t => this.client.getOrder(t, orderId)),
      this.#call(t => this.client.listOrderArtwork(t, orderId)),
      this.#call(t => this.client.listOrderDesignSnapshots(t, orderId)),
      this.#call(t => this.client.listOrderProductionOutputs(t, orderId)),
      this.productionProfiles.peek().length > 0
        ? undefined
        : this.#call(t => this.client.listProductionProfiles(t)),
    ])
    if (load !== this.#detailLoads) return
    batch(() => {
      if (profiles) this.productionProfiles.set(profiles.value)
      this.selectedOrder.set(order?.value)
      this.selectedOrderArtwork.set(artwork?.value ?? [])
      this.selectedOrderSnapshots.set(snapshots?.value ?? [])
      this.selectedOrderProductionOutputs.set(outputs?.value ?? [])
    })
  }

  /** Reloads the order detail after a change to `orderId`, unless another order has been opened meanwhile. */
  async #reloadOrderDetail(orderId: OrderId): Promise<void> {
    const shown = this.selectedOrder.peek()
    if (shown === undefined || shown.id === orderId) await this.refreshOrderDetail(orderId)
  }

  async refreshCatalog(): Promise<void> {
    const [catalog, ruleset] = await Promise.all([
      this.#call(t => this.client.getCatalog(t)),
      this.#call(t => this.client.getRuleset(t)),
    ])
    batch(() => {
      if (catalog) this.catalog.set(catalog.value)
      if (ruleset) this.ruleset.set(ruleset.value)
    })
  }

  async refreshPricing(): Promise<void> {
    const [catalog, pricelists, agreements, promoCodes, costSheets, customers] = await Promise.all([
      this.#call(t => this.client.getCatalog(t)),
      this.#call(t => this.client.listPricelists(t)),
      this.#call(t => this.client.listAgreements(t)),
      this.#call(t => this.client.listPromoCodes(t)),
      this.#call(t => this.client.listCostSheets(t)),
      this.#call(t => this.client.listCustomers(t)),
    ])
    batch(() => {
      if (catalog) this.catalog.set(catalog.value)
      if (pricelists) this.pricelists.set(pricelists.value)
      if (agreements) this.agreements.set(agreements.value)
      if (promoCodes) this.promoCodes.set(promoCodes.value)
      if (costSheets) this.costSheets.set(costSheets.value)
      if (customers) this.customers.set(customers.value)
    })
  }

  async refreshCustomers(): Promise<void> {
    const [customers, agreements, orders] = await Promise.all([
      this.#call(t => this.client.listCustomers(t)),
      this.#call(t => this.client.listAgreements(t)),
      this.#call(t => this.client.listOrders(t)),
    ])
    batch(() => {
      if (customers) this.customers.set(customers.value)
      if (agreements) this.agreements.set(agreements.value)
      if (orders) this.orders.set(orders.value)
    })
    const selected = this.selectedCustomer.peek()
    if (selected) await this.selectCustomer(selected.customer.id)
  }

  openCustomerPricing(customerId: CustomerId): Promise<void> {
    batch(() => {
      this.pricingFocusTab.set('agreements')
      this.pricingFocusCustomerId.set(customerId)
    })
    return this.navigate(AdminRoute.Pricing)
  }

  async selectCustomer(id: CustomerId): Promise<void> {
    const res = await this.#call(t => this.client.getCustomerDetail(t, id))
    if (res) this.selectedCustomer.set(res.value)
  }

  async refreshStaffAndSettings(): Promise<void> {
    if (this.canManage(this.auth.peek())) {
      const staff = await this.#call(t => this.client.listStaffMembers(t))
      if (staff) this.staffMembers.set(staff.value)
    } else this.staffMembers.set([])
    const delivery = await this.#call(t => this.client.getStoreDeliverySettings(t))
    if (delivery) this.deliverySettings.set(delivery.value)
  }

  // ── Order intake mutations ─────────────────────────────────────────────────

  async #updateOrder(f: (token: SessionToken) => AsyncResult<OrderView, BackofficeError>): Promise<boolean> {
    const updated = await this.#call(f)
    if (!updated) return false
    this.selectedOrder.set(updated.value)
    await Promise.all([this.refreshOrders(), this.refreshDashboard()])
    await this.#options.onDataMutated?.()
    this.#toast('adm-toast-order-updated')
    return true
  }

  acceptOrder(orderId: OrderId, noteRaw = ''): Promise<boolean> {
    return this.#updateOrder(t => this.client.acceptOrder(t, orderId, optionalText(noteRaw)))
  }

  confirmOrderPayment(orderId: OrderId, noteRaw = ''): Promise<boolean> {
    return this.#updateOrder(t => this.client.confirmOrderPayment(t, orderId, optionalText(noteRaw)))
  }

  markOrderPaymentStatus(orderId: OrderId, status: PaymentStatus, noteRaw = ''): Promise<boolean> {
    return this.#updateOrder(t => this.client.markOrderPaymentStatus(t, orderId, status, optionalText(noteRaw)))
  }

  editOrderLine(cmd: EditOrderLineCmd): Promise<boolean> {
    return this.#updateOrder(t => this.client.editOrderLine(t, cmd))
  }

  async putOrderOnHold(orderId: OrderId, reasonRaw: string): Promise<boolean> {
    const reason = this.#required(reasonRaw, 'Please enter a reason to put this order on hold.')
    return reason !== undefined && this.#updateOrder(t => this.client.putOrderOnHold(t, orderId, reason))
  }

  resumeOrderFromHold(orderId: OrderId, noteRaw = ''): Promise<boolean> {
    return this.#updateOrder(t => this.client.resumeOrderFromHold(t, orderId, optionalText(noteRaw)))
  }

  advanceOrderStage(orderId: OrderId, target: OrderStatus, noteRaw = ''): Promise<boolean> {
    return this.#updateOrder(t => this.client.advanceOrderStage(t, orderId, target, optionalText(noteRaw)))
  }

  async cancelOrder(orderId: OrderId, reasonRaw: string): Promise<boolean> {
    const reason = this.#required(reasonRaw, 'Please enter a cancellation reason.')
    return reason !== undefined && this.#updateOrder(t => this.client.cancelOrder(t, orderId, reason))
  }

  async addOrderNote(orderId: OrderId, textRaw: string): Promise<boolean> {
    const text = this.#required(textRaw, 'Note text must not be empty.')
    return text !== undefined && this.#updateOrder(t => this.client.addOrderInternalNote(t, orderId, text))
  }

  // ── Artwork review & staff uploads ─────────────────────────────────────────

  async #updateOrderFiles(
    orderId: OrderId,
    f: (token: SessionToken) => AsyncResult<unknown, BackofficeError>,
    toast?: string,
  ): Promise<void> {
    const refresh = () => this.#reloadOrderDetail(orderId)
    await this.#mutate(f, { refresh, notifyMutated: false, ...(toast && { toast }) })
  }

  approveArtwork(orderId: OrderId, artworkId: ArtworkId, overrideFailures: boolean): Promise<void> {
    return this.#updateOrderFiles(orderId, t => this.client.approveArtwork(t, artworkId, overrideFailures))
  }

  async requestArtworkChanges(orderId: OrderId, artworkId: ArtworkId, notesRaw: string): Promise<void> {
    const notes = this.#required(notesRaw, 'Please describe the required artwork changes.')
    if (notes) await this.#updateOrderFiles(orderId, t => this.client.requestArtworkChanges(t, artworkId, notes))
  }

  async rejectArtwork(orderId: OrderId, artworkId: ArtworkId, reasonRaw: string): Promise<void> {
    const reason = this.#required(reasonRaw, 'Please provide a rejection reason.')
    if (reason) await this.#updateOrderFiles(orderId, t => this.client.rejectArtwork(t, artworkId, reason))
  }

  rerunArtworkPreflight(orderId: OrderId, artworkId: ArtworkId): Promise<void> {
    return this.#updateOrderFiles(
      orderId,
      t => this.client.rerunArtworkPreflight(t, orderId, artworkId),
      'adm-od-artwork-preflight-toast',
    )
  }

  notifyLinkCopied(): void {
    this.#toast('adm-od-artwork-link-copied')
  }

  /** Claims a finished staff upload for its slot, then refreshes the order. */
  async #claimStaffUpload(job: UploadJob<StaffArtworkSlot>, upload: UploadId): AsyncResult<void, UploadIssue> {
    const token = this.#token()
    if (token === undefined) return err(signInRequired)
    const slot = job.target
    const payload = staffPayload(job, upload, slot.expectedTrim)
    const claimed =
      slot._tag === 'Revision'
        ? await this.client.uploadStaffArtworkRevision(token, slot.orderId, slot.artworkId, payload)
        : await this.client.uploadStaffOrderLineArtwork(token, slot.orderId, slot.lineIndex, slot.componentKey, payload)
    if (!claimed.ok) return err(UploadIssue.fromBackoffice(claimed.error))
    await this.#reloadOrderDetail(slot.orderId)
    this.#toast('adm-od-artwork-uploaded-toast')
    return ok()
  }

  // ── Manufacturing PDFs (backoffice only) ───────────────────────────────────

  async generateProductionPdf(
    orderId: OrderId,
    snapshotId: DesignSnapshotId,
    profileId: ProductionProfileId,
  ): Promise<void> {
    this.generatingProductionFor.set(snapshotId)
    try {
      await this.#updateOrderFiles(
        orderId,
        t => this.client.generateProductionPdf(t, orderId, snapshotId, profileId),
        'adm-od-pdf-generated-toast',
      )
    } finally {
      this.generatingProductionFor.set(undefined)
    }
  }

  async downloadProductionPdf(outputId: ProductionOutputId, role: ProductionFileRole): Promise<void> {
    const res = await this.#call(t => this.client.downloadProductionFile(t, outputId, role))
    if (!res) return
    const [file, content] = res.value
    const bytes = await blobResult(() => Bytes.collect(content.body))
    if (bytes.ok) await this.#options.onDownloadBytes?.(file.fileName, content.info.contentType, bytes.value)
    else this.errorBanner.set(BlobError.message(bytes.error))
  }

  // ── Catalog mutations (edits answer with the new catalog / ruleset) ────────

  async #updateCatalog(
    f: (token: SessionToken) => AsyncResult<ProductCatalog, BackofficeError>,
    toast = 'adm-toast-saved',
  ): Promise<void> {
    const updated = await this.#call(f)
    if (!updated) return
    this.catalog.set(updated.value)
    await this.#options.onDataMutated?.()
    this.#toast(toast)
  }

  async #updateRuleset(
    f: (token: SessionToken) => AsyncResult<CompatibilityRuleset, BackofficeError>,
    toast = 'adm-toast-saved',
  ): Promise<void> {
    const updated = await this.#call(f)
    if (!updated) return
    this.ruleset.set(updated.value)
    await this.#options.onDataMutated?.()
    this.#toast(toast)
  }

  upsertCategory(category: ProductCategory): Promise<void> {
    return this.#updateCatalog(t => this.client.upsertCategory(t, category))
  }

  deleteCategory(id: CategoryId): Promise<void> {
    return this.#updateCatalog(t => this.client.deleteCategory(t, id), 'adm-toast-deleted')
  }

  upsertMaterial(material: Material): Promise<void> {
    return this.#updateCatalog(t => this.client.upsertMaterial(t, material))
  }

  deleteMaterial(id: MaterialId): Promise<void> {
    return this.#updateCatalog(t => this.client.deleteMaterial(t, id), 'adm-toast-deleted')
  }

  upsertFinish(finish: Finish): Promise<void> {
    return this.#updateCatalog(t => this.client.upsertFinish(t, finish))
  }

  deleteFinish(id: FinishId): Promise<void> {
    return this.#updateCatalog(t => this.client.deleteFinish(t, id), 'adm-toast-deleted')
  }

  upsertPrintingMethod(method: PrintingMethod): Promise<void> {
    return this.#updateCatalog(t => this.client.upsertPrintingMethod(t, method))
  }

  deletePrintingMethod(id: PrintingMethodId): Promise<void> {
    return this.#updateCatalog(t => this.client.deletePrintingMethod(t, id), 'adm-toast-deleted')
  }

  upsertShowcaseListing(listing: ShowcaseListing): Promise<void> {
    return this.#updateCatalog(t => this.client.upsertShowcaseListing(t, listing))
  }

  deleteShowcaseListing(categoryId: CategoryId): Promise<void> {
    return this.#updateCatalog(t => this.client.deleteShowcaseListing(t, categoryId), 'adm-toast-deleted')
  }

  upsertRule(rule: CompatibilityRule): Promise<void> {
    return this.#updateRuleset(t => this.client.upsertRule(t, rule))
  }

  deleteRule(id: RuleId): Promise<void> {
    return this.#updateRuleset(t => this.client.deleteRule(t, id), 'adm-toast-deleted')
  }

  // ── Pricing mutations & simulation ─────────────────────────────────────────

  #mutatePricing(
    f: (token: SessionToken) => AsyncResult<unknown, BackofficeError>,
    toast = 'adm-toast-saved',
  ): Promise<boolean> {
    return this.#mutate(f, { refresh: () => this.refreshPricing(), toast })
  }

  async simulateMargin(cmd: MarginSimulationCmd): Promise<MarginSimulationResult | undefined> {
    return (await this.#call(t => this.client.simulateMargin(t, cmd)))?.value
  }

  savePromoCode(promo: PromoCode): Promise<boolean> {
    return this.#mutatePricing(t => this.client.savePromoCode(t, promo))
  }

  togglePromoActive(id: DiscountCodeId, active: boolean): Promise<boolean> {
    return this.#mutatePricing(t => this.client.setPromoCodeActive(t, id, active))
  }

  deletePromoCode(id: DiscountCodeId): Promise<boolean> {
    return this.#mutatePricing(t => this.client.deletePromoCode(t, id), 'adm-toast-deleted')
  }

  saveAgreement(agreement: CustomerPriceAgreement): Promise<boolean> {
    return this.replaceAgreement(undefined, agreement)
  }

  /** Saves `agreement`; when it replaces an agreement with a different target/currency (re-targeted in the editor), the
   * previous one is deleted afterwards. Returns whether the save succeeded.
   */
  async replaceAgreement(previous: Agreed | undefined, agreement: CustomerPriceAgreement): Promise<boolean> {
    return this.#mutate(t => this.client.saveAgreement(t, agreement), {
      refresh: async () => {
        if (
          previous &&
          !(AgreementTarget.equals(previous.target, agreement.target) && previous.currency === agreement.currency)
        )
          await this.#call(t => this.client.deleteAgreement(t, previous.target, previous.currency))
        await this.refreshPricing()
      },
    })
  }

  deleteAgreement(target: AgreementTarget, currency: Currency): Promise<boolean> {
    return this.#mutatePricing(t => this.client.deleteAgreement(t, target, currency), 'adm-toast-deleted')
  }

  savePricelist(pricelist: Pricelist): Promise<boolean> {
    return this.#mutatePricing(t => this.client.savePricelist(t, pricelist))
  }

  /** Cost sheets are internal: the storefront's prices do not change. */
  saveCostSheet(sheet: ProductionCostSheet): Promise<boolean> {
    return this.#mutate(t => this.client.saveCostSheet(t, sheet), {
      refresh: () => this.refreshPricing(),
      notifyMutated: false,
    })
  }

  // ── Customer mutations (`true` = saved: editors close only then) ───────────

  async #refreshAfterCustomerChange(id: CustomerId): Promise<void> {
    await Promise.all([this.refreshCustomers(), this.refreshDashboard()])
    await this.selectCustomer(id)
  }

  #mutateCustomer(
    id: CustomerId,
    f: (token: SessionToken) => AsyncResult<CustomerView, BackofficeError>,
  ): Promise<boolean> {
    return this.#mutate(f, { refresh: () => this.#refreshAfterCustomerChange(id) })
  }

  /** Registers a customer and returns its id on success (so the view can open the new record). */
  async registerCustomer(cmd: RegisterCustomerCmd): Promise<CustomerId | undefined> {
    const created = await this.#call(t => this.client.registerCustomer(t, cmd))
    if (!created) return undefined
    await this.#refreshAfterCustomerChange(created.value.id)
    await this.#options.onDataMutated?.()
    this.#toast('adm-toast-saved')
    return created.value.id
  }

  approveCustomer(id: CustomerId): Promise<boolean> {
    return this.#mutateCustomer(id, t => this.client.approveCustomer(t, id))
  }

  async suspendCustomer(id: CustomerId, reasonRaw: string): Promise<boolean> {
    const reason = this.#required(reasonRaw, 'Please enter a suspension reason.')
    return reason !== undefined && this.#mutateCustomer(id, t => this.client.suspendCustomer(t, id, reason))
  }

  async deactivateCustomer(id: CustomerId, reasonRaw: string): Promise<boolean> {
    const reason = this.#required(reasonRaw, 'Please enter a deactivation reason.')
    return reason !== undefined && this.#mutateCustomer(id, t => this.client.deactivateCustomer(t, id, reason))
  }

  changeCustomerTier(id: CustomerId, tier: CustomerTier): Promise<boolean> {
    return this.#mutateCustomer(id, t => this.client.changeCustomerTier(t, id, tier))
  }

  grantCustomerPaymentTerms(id: CustomerId, terms: PaymentTerms): Promise<boolean> {
    return this.#mutateCustomer(id, t => this.client.grantCustomerPaymentTerms(t, id, terms))
  }

  async addCustomerNote(id: CustomerId, textRaw: string): Promise<boolean> {
    const text = this.#required(textRaw, 'Note text must not be empty.')
    return text !== undefined && this.#mutateCustomer(id, t => this.client.addCustomerNote(t, id, text))
  }

  updateCustomerProfile(cmd: UpdateCustomerProfileCmd): Promise<boolean> {
    return this.#mutateCustomer(cmd.id, t => this.client.updateCustomerProfile(t, cmd))
  }

  /** Opens a customer's detail in the Customers screen (e.g. from the dashboard approvals queue). */
  async openCustomer(id: CustomerId): Promise<void> {
    await this.selectCustomer(id)
    await this.navigate(AdminRoute.Customers)
  }

  // ── Staff & store settings mutations ───────────────────────────────────────

  #mutateSettings(
    f: (token: SessionToken) => AsyncResult<unknown, BackofficeError>,
    options: { toast?: string; notifyMutated?: boolean } = {},
  ): Promise<boolean> {
    return this.#mutate(f, { refresh: () => this.refreshStaffAndSettings(), ...options })
  }

  createStaffMember(cmd: CreateStaffCmd): Promise<boolean> {
    return this.#mutateSettings(t => this.client.createStaffMember(t, cmd), { notifyMutated: false })
  }

  async updateStaffRoles(id: EmployeeId, roles: readonly EmployeeRole[]): Promise<boolean> {
    if (roles.length === 0) {
      this.errorBanner.set('A staff member must have at least one role.')
      return false
    }
    return this.#mutateSettings(t => this.client.updateStaffRoles(t, id, roles), { notifyMutated: false })
  }

  setStaffActive(id: EmployeeId, active: boolean): Promise<boolean> {
    return this.#mutateSettings(t => this.client.setStaffActive(t, id, active), { notifyMutated: false })
  }

  upsertPickupLocation(location: ShopPickupLocation): Promise<boolean> {
    return this.#mutateSettings(t => this.client.upsertPickupLocation(t, location))
  }

  deletePickupLocation(id: DeliveryOptionId): Promise<boolean> {
    return this.#mutateSettings(t => this.client.deletePickupLocation(t, id), { toast: 'adm-toast-deleted' })
  }

  upsertCourierOption(option: CourierServiceOption): Promise<boolean> {
    return this.#mutateSettings(t => this.client.upsertCourierOption(t, option))
  }

  deleteCourierOption(currency: Currency, id: DeliveryOptionId): Promise<boolean> {
    return this.#mutateSettings(t => this.client.deleteCourierOption(t, currency, id), { toast: 'adm-toast-deleted' })
  }

  upsertBankAccount(currency: Currency, account: BankAccountConfig): Promise<boolean> {
    return this.#mutateSettings(t => this.client.upsertBankAccount(t, currency, account))
  }
}

const signInRequired: UploadIssue = { _tag: 'SignInRequired' }
const optionalText = (raw: string): NonEmptyString | undefined => Result.toOption(NonEmptyString.of(raw))

function staffPayload(
  job: UploadJob<StaffArtworkSlot>,
  upload: UploadId,
  trim: Dimension2D,
): StaffArtworkUploadPayload {
  // The staff command has no transparency flag; everything else is inferred as for customer uploads.
  const { hasUnflattenedTransparency: _, designId: _design, ...payload } = toUploadPayload(job.file, upload, trim)
  return payload
}
