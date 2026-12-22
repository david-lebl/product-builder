import {
  ArtworkOwner,
  type ArtworkService,
  type ArtworkSubmissionView,
  PreflightRequirement,
  UploadOwner,
} from '@mpb/artwork-core'
import {
  type BackofficeError,
  type BackofficeFacade,
  StaffArtworkUploadPayload,
  type StaffAuthResult,
} from '@mpb/backoffice-api'
import { type CatalogService, ConfigurationId } from '@mpb/catalog-core'
import { CompanyRegistry, CustomerActor, type CustomerService } from '@mpb/customers-core'
import { type DesignProductionService, type DesignService, ProductionOutputId } from '@mpb/design-core'
import {
  AuthSession,
  type EmployeePrincipal,
  EmployeeRole,
  IdentityError,
  type IdentityService,
  type SessionToken,
} from '@mpb/identity-core'
import {
  type CheckoutOptionsService,
  type CourierServiceOption,
  OrderLineId,
  type OrderService,
  type OrderStatus,
  type OrderView,
  ProductSnapshot,
} from '@mpb/ordering-core'
import type { PriceQuoteCmd, PricingService } from '@mpb/pricing-core'
import {
  ArtworkId,
  type AsyncResult,
  type Currency,
  type Dimension2D,
  err,
  type IdSequence,
  Instant,
  NonNegativeMm,
  type OrderId,
  ok,
  QuoteId,
  Result,
} from '@mpb/shared'
import { toPricingSubject } from './pricing-subject.ts'

export type BackofficeFacadeDeps = {
  catalog: CatalogService
  pricing: PricingService
  customers: CustomerService
  identity: IdentityService
  orders: OrderService
  checkoutOptions: CheckoutOptionsService
  artwork: ArtworkService
  designs: DesignService
  production: DesignProductionService
  idSequence: IdSequence
  companyRegistry: CompanyRegistry
}

const AnyStaff = EmployeeRole.options
const Intake: readonly EmployeeRole[] = ['Operator', 'Manager', 'Admin']
const IntakeOrPrepress: readonly EmployeeRole[] = [...Intake, 'Prepress']
const ManagerAdmin: readonly EmployeeRole[] = ['Manager', 'Admin']
const AdminOnly: readonly EmployeeRole[] = ['Admin']

type WrappedError = Extract<BackofficeError, { error: unknown }>

/** Waits for a context's answer and wraps its error into the facade's `tag` failure. */
const wrap = async <T extends WrappedError['_tag'], A>(
  tag: T,
  answer: AsyncResult<A, Extract<WrappedError, { _tag: T }>['error']>,
): AsyncResult<A, BackofficeError> =>
  Result.mapError(await answer, error => ({ _tag: tag, error }) as unknown as BackofficeError)

/** An answer that cannot fail. */
const always = async <A>(answer: Promise<A>): AsyncResult<A, never> => ok(await answer)

const authResult = (session: AuthSession, { _tag, ...employee }: EmployeePrincipal): StaffAuthResult => ({
  session,
  employee,
})

const actorOf = (emp: EmployeePrincipal): CustomerActor => CustomerActor.Employee(emp.employeeId, emp.displayName)

const LargeFormatMm = 400

/** Preflight requirement for an order-line artwork; the bleed is the ordered one (3 mm when the artwork has no line). */
const preflightRequirement = (
  expectedTrimSize: Dimension2D,
  expectedPageCount: number,
  orderedBleed: NonNegativeMm | undefined,
): PreflightRequirement =>
  PreflightRequirement.make({
    expectedTrimSize,
    requiredBleed: orderedBleed ?? NonNegativeMm.unsafe(3),
    minResolutionDpi:
      expectedTrimSize.width.gte(LargeFormatMm) || expectedTrimSize.height.gte(LargeFormatMm) ? 150 : 300,
    expectedPageCount,
  })

/** The backoffice BFF over the public services of the bounded contexts; see [[BackofficeFacade]] for who may do what. */
export function createBackofficeFacade(deps: BackofficeFacadeDeps): BackofficeFacade {
  const { catalog, pricing, customers, identity, orders, checkoutOptions, artwork, designs, production } = deps

  const authenticate = async (
    token: SessionToken,
  ): AsyncResult<{ session: AuthSession; employee: EmployeePrincipal }, BackofficeError> => {
    const session = await identity.validateSession(token)
    if (!session.ok) return err({ _tag: 'Unauthenticated', reason: IdentityError.message(session.error) })
    const employee = AuthSession.employee(session.value)
    return employee ? ok({ session: session.value, employee }) : err({ _tag: 'NotAnEmployeeSession' })
  }

  /** Runs `action` for an employee holding one of `roles`. */
  const as = async <A>(
    token: SessionToken,
    roles: readonly EmployeeRole[],
    action: (employee: EmployeePrincipal) => AsyncResult<A, BackofficeError>,
  ): AsyncResult<A, BackofficeError> => {
    const auth = await authenticate(token)
    if (!auth.ok) return auth
    const { employee } = auth.value
    return employee.roles.some(r => roles.includes(r))
      ? action(employee)
      : err({ _tag: 'Forbidden', requiredRoles: [...roles], actualRoles: employee.roles })
  }

  const orderOf = (orderId: OrderId): AsyncResult<OrderView, BackofficeError> =>
    wrap('OrderFailure', orders.getOrder(orderId))

  /** `order`'s artworks with the index of the line they belong to. */
  const artworksOf = async (order: OrderView): Promise<{ artwork: ArtworkSubmissionView; lineIndex: number }[]> => {
    const byLine = await Promise.all(
      order.lines.map((_, lineIndex) => artwork.listByOwner(ArtworkOwner.OrderLineRef(order.id, lineIndex))),
    )
    return byLine.flatMap((artworks, lineIndex) => artworks.map(a => ({ artwork: a, lineIndex })))
  }

  /** The product of the order line `existing` was submitted for, and the trim size it has to have. */
  const orderedSpecOf = (order: OrderView, existing: ArtworkSubmissionView) => {
    const product = existing.owner._tag === 'OrderLineRef' ? order.lines[existing.owner.lineIndex]?.product : undefined
    const trimSize = product
      ? ProductSnapshot.component(product, existing.componentKey).finishedSize
      : existing.latestRevision.extractedSpecs.trimSize
    return { product, trimSize }
  }

  const uploadRevision = async (
    emp: EmployeePrincipal,
    order: OrderView,
    existing: ArtworkSubmissionView,
    payload: StaffArtworkUploadPayload,
  ): AsyncResult<ArtworkSubmissionView, BackofficeError> => {
    const { product, trimSize } = orderedSpecOf(order, existing)
    const pageCount = payload.pageCount ?? existing.latestRevision.extractedSpecs.pageCount
    return wrap(
      'ArtworkFailure',
      artwork.uploadRevision({
        artworkId: existing.id,
        file: payload.file,
        extractedSpecs: StaffArtworkUploadPayload.extractedSpecs(payload, trimSize, pageCount),
        requirement: preflightRequirement(trimSize, pageCount, product && ProductSnapshot.bleed(product)),
        uploader: 'Staff',
        uploadedBy: UploadOwner.Staff(emp.employeeId),
      }),
    )
  }

  const couriersIn = async (currency: Currency): Promise<CourierServiceOption[]> =>
    (await checkoutOptions.listAllCourierOptions()).filter(o => o.currency === currency)

  return {
    // ── Staff authentication ─────────────────────────────────────────────────
    async loginStaff(email, rawPassword) {
      const session = await wrap('IdentityFailure', identity.loginWithPassword(email, rawPassword))
      if (!session.ok) return session
      const employee = AuthSession.employee(session.value)
      if (employee) return ok(authResult(session.value, employee))
      await identity.logout(session.value.token)
      return err({ _tag: 'NotAnEmployeeSession' })
    },
    validateStaffSession: async token =>
      Result.map(await authenticate(token), ({ session, employee }) => authResult(session, employee)),
    logoutStaff: token => identity.logout(token),

    getDashboardSummary: token =>
      as(token, AnyStaff, async () => {
        const [allOrders, allCustomers, promos, cat] = await Promise.all([
          orders.listOrders(),
          customers.listCustomers(),
          pricing.listPromoCodes(),
          catalog.getCatalog(),
        ])
        const inStatus = (...tags: OrderStatus['_tag'][]) => allOrders.filter(o => tags.includes(o.status._tag)).length
        const pendingCustomers = allCustomers.filter(c => c.status === 'PendingApproval')
        return ok({
          totalOrders: allOrders.length,
          ordersAwaitingIntake: inStatus('Placed', 'AwaitingPayment', 'Confirmed'),
          ordersAwaitingPayment: inStatus('AwaitingPayment'),
          ordersAccepted: inStatus('Accepted'),
          ordersInProduction: inStatus('InProduction'),
          ordersReadyForDispatch: inStatus('ReadyForDispatch'),
          ordersOnHold: inStatus('OnHold'),
          ordersCompleted: inStatus('Completed'),
          pendingB2BCustomers: pendingCustomers.length,
          totalCustomers: allCustomers.length,
          activePromoCodes: promos.filter(p => p.isActive).length,
          catalogCategoryCount: Object.keys(cat.categories).length,
          catalogMaterialCount: Object.keys(cat.materials).length,
          recentOrders: allOrders.slice(0, 10),
          pendingCustomers,
        })
      }),

    // ── Order intake & manual lifecycle ──────────────────────────────────────
    listOrders: (token, filter) => as(token, AnyStaff, () => always(orders.listOrders(filter))),
    getOrder: (token, orderId) => as(token, AnyStaff, () => orderOf(orderId)),
    acceptOrder: (token, orderId, note) =>
      as(token, Intake, emp =>
        wrap('OrderFailure', orders.acceptOrder(orderId, emp.employeeId, emp.displayName, note)),
      ),
    putOrderOnHold: (token, orderId, reason) =>
      as(token, Intake, emp =>
        wrap('OrderFailure', orders.putOnHold(orderId, emp.employeeId, emp.displayName, reason)),
      ),
    resumeOrderFromHold: (token, orderId, note) =>
      as(token, Intake, emp =>
        wrap('OrderFailure', orders.resumeFromHold(orderId, emp.employeeId, emp.displayName, note)),
      ),
    advanceOrderStage: (token, orderId, target, note) =>
      as(token, Intake, emp =>
        wrap('OrderFailure', orders.advanceStage(orderId, target, emp.employeeId, emp.displayName, note)),
      ),
    confirmOrderPayment: (token, orderId, note) =>
      as(token, Intake, emp =>
        wrap('OrderFailure', orders.confirmPaymentByStaff(orderId, emp.employeeId, emp.displayName, note)),
      ),
    markOrderPaymentStatus: (token, orderId, status, note) =>
      as(token, ManagerAdmin, emp =>
        wrap('OrderFailure', orders.markPaymentStatus(orderId, status, emp.employeeId, emp.displayName, note)),
      ),
    editOrderLine: (token, cmd) =>
      as(token, IntakeOrPrepress, emp =>
        wrap('OrderFailure', orders.editOrderLine(cmd, emp.employeeId, emp.displayName)),
      ),
    cancelOrder: (token, orderId, reason) =>
      as(token, Intake, emp =>
        wrap('OrderFailure', orders.cancelByStaff(orderId, emp.employeeId, emp.displayName, reason)),
      ),
    addOrderInternalNote: (token, orderId, text) =>
      as(token, AnyStaff, emp =>
        wrap('OrderFailure', orders.addInternalNote(orderId, emp.employeeId, emp.displayName, text)),
      ),

    // ── Artwork review ───────────────────────────────────────────────────────
    listOrderArtwork: (token, orderId) =>
      as(token, AnyStaff, async () => {
        const order = await orderOf(orderId)
        return order.ok ? ok((await artworksOf(order.value)).map(a => a.artwork)) : order
      }),
    approveArtwork: (token, artworkId, overrideFailures = false) =>
      as(token, AnyStaff, emp => wrap('ArtworkFailure', artwork.approve(artworkId, emp.employeeId, overrideFailures))),
    requestArtworkChanges: (token, artworkId, notes) =>
      as(token, AnyStaff, () => wrap('ArtworkFailure', artwork.requestChanges(artworkId, notes))),
    rejectArtwork: (token, artworkId, reason) =>
      as(token, AnyStaff, emp => wrap('ArtworkFailure', artwork.reject(artworkId, emp.employeeId, reason))),
    beginUpload: (token, purpose, fileName, size) =>
      as(token, AnyStaff, emp =>
        wrap(
          'ArtworkFailure',
          artwork.beginUpload({
            owner: UploadOwner.Staff(emp.employeeId),
            purpose,
            fileName,
            size,
            uploader: 'Staff',
          }),
        ),
      ),
    receiveUpload: (token, uploadId, part, body) =>
      as(token, AnyStaff, emp =>
        wrap('ArtworkFailure', artwork.receiveUpload(uploadId, UploadOwner.Staff(emp.employeeId), part, body)),
      ),

    uploadStaffArtworkRevision: (token, orderId, artworkId, payload) =>
      as(token, AnyStaff, async emp => {
        const order = await orderOf(orderId)
        if (!order.ok) return order
        const existing = await wrap('ArtworkFailure', artwork.getById(artworkId))
        return existing.ok ? uploadRevision(emp, order.value, existing.value, payload) : existing
      }),

    uploadStaffOrderLineArtwork: (token, orderId, lineIndex, componentKey, payload) =>
      as(token, AnyStaff, async emp => {
        const order = await orderOf(orderId)
        if (!order.ok) return order
        const product = order.value.lines[lineIndex]?.product
        if (!product) {
          const lineId = OrderLineId.unsafe(`index-${lineIndex}`)
          return err({ _tag: 'OrderFailure', error: { _tag: 'OrderLineNotFound', orderId, lineId } })
        }
        const owner = ArtworkOwner.OrderLineRef(orderId, lineIndex)
        const existing = (await artwork.listByOwner(owner)).find(a => a.componentKey === componentKey)
        if (existing && existing.status._tag !== 'OperatorApproved')
          return uploadRevision(emp, order.value, existing, payload)

        const trimSize = ProductSnapshot.component(product, componentKey).finishedSize
        const pageCount = payload.pageCount ?? ProductSnapshot.expectedArtworkPages(product, componentKey)
        const suffix = 1000 + Math.floor(Math.random() * 8999)
        const artworkId = ArtworkId.unsafe(`art-staff-${Instant.toMillis(Instant.now())}-${suffix}`)
        const view = await wrap(
          'ArtworkFailure',
          artwork.upload({
            artworkId,
            owner,
            componentKey,
            file: payload.file,
            extractedSpecs: StaffArtworkUploadPayload.extractedSpecs(payload, trimSize, pageCount),
            requirement: preflightRequirement(trimSize, pageCount, ProductSnapshot.bleed(product)),
            uploader: 'Staff',
            uploadedBy: UploadOwner.Staff(emp.employeeId),
          }),
        )
        if (!view.ok) return view
        const attached = await wrap('OrderFailure', orders.attachArtwork(orderId, lineIndex, componentKey, artworkId))
        return attached.ok ? view : attached
      }),

    rerunArtworkPreflight: (token, orderId, artworkId) =>
      as(token, AnyStaff, async () => {
        const order = await orderOf(orderId)
        if (!order.ok) return order
        const existing = await wrap('ArtworkFailure', artwork.getById(artworkId))
        if (!existing.ok) return existing
        const { product, trimSize } = orderedSpecOf(order.value, existing.value)
        const pageCount = product
          ? ProductSnapshot.expectedArtworkPages(product, existing.value.componentKey)
          : existing.value.latestRevision.extractedSpecs.pageCount
        const requirement = preflightRequirement(trimSize, pageCount, product && ProductSnapshot.bleed(product))
        return wrap('ArtworkFailure', artwork.runPreflight(artworkId, requirement))
      }),

    // ── Manufacturing PDFs ───────────────────────────────────────────────────
    listProductionProfiles: token => as(token, AnyStaff, async () => ok(production.listProfiles())),
    listOrderDesignSnapshots: (token, orderId) =>
      as(token, AnyStaff, async () => {
        const order = await orderOf(orderId)
        return order.ok ? ok(await designs.listSnapshotsByOrder(orderId)) : order
      }),
    listOrderProductionOutputs: (token, orderId) =>
      as(token, AnyStaff, async () => {
        const order = await orderOf(orderId)
        return order.ok ? ok(await production.listByOrder(orderId)) : order
      }),
    generateProductionPdf: (token, orderId, snapshotId, profileId) =>
      as(token, AnyStaff, async emp => {
        const order = await orderOf(orderId)
        if (!order.ok) return order
        const found = await wrap('DesignFailure', designs.getSnapshot(snapshotId))
        if (!found.ok) return found
        const snapshot = found.value
        if (snapshot.orderId !== orderId)
          return err({ _tag: 'DesignFailure', error: { _tag: 'SnapshotNotFound', snapshotId } })
        const product = order.value.lines[snapshot.lineIndex]?.product
        const ink = product && ProductSnapshot.component(product, snapshot.componentKey).ink
        return wrap(
          'DesignFailure',
          production.generate({
            outputId: ProductionOutputId.unsafe(`pout-${await deps.idSequence.next()}`),
            snapshotId,
            profileId,
            requestedBy: emp.employeeId,
            includeWhiteUnderprint:
              ink !== undefined && [ink.front, ink.back].some(side => side.specialInks.includes('White')),
          }),
        )
      }),
    downloadProductionFile: (token, outputId, role) =>
      as(token, AnyStaff, () => wrap('DesignFailure', production.openFile(outputId, role))),

    // ── Catalog management ───────────────────────────────────────────────────
    getCatalog: token => as(token, AnyStaff, () => always(catalog.getCatalog())),
    getRuleset: token => as(token, AnyStaff, () => always(catalog.getRuleset())),
    upsertCategory: (token, category) =>
      as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.upsertCategory(category))),
    deleteCategory: (token, id) => as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.deleteCategory(id))),
    upsertMaterial: (token, material) =>
      as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.upsertMaterial(material))),
    deleteMaterial: (token, id) => as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.deleteMaterial(id))),
    upsertFinish: (token, finish) =>
      as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.upsertFinish(finish))),
    deleteFinish: (token, id) => as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.deleteFinish(id))),
    upsertPrintingMethod: (token, method) =>
      as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.upsertPrintingMethod(method))),
    deletePrintingMethod: (token, id) =>
      as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.deletePrintingMethod(id))),
    upsertShowcaseListing: (token, listing) =>
      as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.upsertShowcaseListing(listing))),
    deleteShowcaseListing: (token, categoryId) =>
      as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.deleteShowcaseListing(categoryId))),
    upsertRule: (token, rule) => as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.upsertRule(rule))),
    deleteRule: (token, id) => as(token, ManagerAdmin, () => wrap('CatalogFailure', catalog.deleteRule(id))),

    // ── Pricing, agreements, promos & margin simulation ──────────────────────
    listPricelists: token => as(token, AnyStaff, () => always(pricing.listPricelists())),
    savePricelist: (token, pricelist) =>
      as(token, ManagerAdmin, () => wrap('PricingFailure', pricing.savePricelist(pricelist))),
    listAgreements: token => as(token, AnyStaff, () => always(pricing.listAgreements())),
    saveAgreement: (token, agreement) =>
      as(token, ManagerAdmin, () => wrap('PricingFailure', pricing.saveAgreement(agreement))),
    deleteAgreement: (token, target, currency) =>
      as(token, ManagerAdmin, () => always(pricing.deleteAgreement(target, currency))),
    listPromoCodes: token => as(token, AnyStaff, () => always(pricing.listPromoCodes())),
    savePromoCode: (token, promo) =>
      as(token, ManagerAdmin, () => wrap('PricingFailure', pricing.savePromoCode(promo))),
    setPromoCodeActive: (token, id, active) =>
      as(token, ManagerAdmin, () => wrap('PricingFailure', pricing.setPromoCodeActive(id, active))),
    deletePromoCode: (token, id) => as(token, ManagerAdmin, () => always(pricing.deletePromoCode(id))),
    listCostSheets: token => as(token, AnyStaff, () => always(pricing.listCostSheets())),
    saveCostSheet: (token, sheet) =>
      as(token, ManagerAdmin, () => wrap('PricingFailure', pricing.saveCostSheet(sheet))),

    simulateMargin: (token, cmd) =>
      as(token, AnyStaff, async () => {
        const { categoryId, presetId, quantity } = cmd
        const category = await wrap('CatalogFailure', catalog.getCategory(categoryId))
        if (!category.ok) return category
        const preset = category.value.presets.find(p => p.id === presetId)
        if (!preset) return err({ _tag: 'PresetNotFound', categoryId, presetId })
        const configured = await wrap(
          'CatalogFailure',
          catalog.configure({
            configurationId: ConfigurationId.unsafe(`sim-${presetId}-${quantity}`),
            categoryId,
            components: preset.components,
            specs: { ...preset.defaultSpecs, quantity },
          }),
        )
        if (!configured.ok) return configured
        const subject = toPricingSubject(configured.value.product, cmd.speed)
        const quoteCmd: PriceQuoteCmd = {
          quoteId: QuoteId.unsafe(`sim-q-${presetId}`),
          subject,
          currency: cmd.currency,
          customerId: cmd.customerId,
          customerTier: cmd.customerTier,
          promoCode: cmd.promoCode,
        }
        const quote = await wrap('PricingFailure', pricing.quote(quoteCmd))
        if (!quote.ok) return quote
        const margin = await wrap('PricingFailure', pricing.analyzeMargin(quoteCmd))
        if (!margin.ok) return margin
        const sheetsUsedTotal = subject.components.reduce((n, c) => n + c.sheetsUsed, 0)
        return ok({ quote: quote.value, margin: margin.value, sheetsUsedTotal })
      }),

    // ── Customer management ──────────────────────────────────────────────────
    listCustomers: (token, filter) => as(token, AnyStaff, () => always(customers.listCustomers(filter))),
    getCustomerDetail: (token, id) =>
      as(token, AnyStaff, async () => {
        const customer = await wrap('CustomerFailure', customers.getById(id))
        if (!customer.ok) return customer
        const [theirOrders, agreements] = await Promise.all([orders.listOrdersByCustomer(id), pricing.listAgreements()])
        const entries = await Promise.all(
          theirOrders.map(async order =>
            (await artworksOf(order)).map(a => ({
              artwork: a.artwork,
              orderId: order.id,
              orderNumber: order.orderNumber,
              orderStatus: order.status,
              lineIndex: a.lineIndex,
              productName: order.lines[a.lineIndex]!.product.categoryName,
            })),
          ),
        )
        return ok({
          customer: customer.value,
          orders: theirOrders,
          agreements: agreements.filter(a => a.target._tag === 'SpecificCustomer' && a.target.customerId === id),
          artworks: entries.flat().sort((a, b) => Instant.compare(b.artwork.createdAt, a.artwork.createdAt)),
        })
      }),
    registerCustomer: (token, cmd) => as(token, ManagerAdmin, () => wrap('CustomerFailure', customers.register(cmd))),
    approveCustomer: (token, id) =>
      as(token, ManagerAdmin, emp => wrap('CustomerFailure', customers.approve(id, actorOf(emp)))),
    suspendCustomer: (token, id, reason) =>
      as(token, ManagerAdmin, emp =>
        wrap('CustomerFailure', customers.suspend(id, reason, emp.employeeId, emp.displayName)),
      ),
    deactivateCustomer: (token, id, reason) =>
      as(token, ManagerAdmin, emp =>
        wrap('CustomerFailure', customers.deactivate(id, reason, emp.employeeId, emp.displayName)),
      ),
    changeCustomerTier: (token, id, tier) =>
      as(token, ManagerAdmin, emp => wrap('CustomerFailure', customers.changeTier(id, tier, actorOf(emp)))),
    grantCustomerPaymentTerms: (token, id, terms) =>
      as(token, ManagerAdmin, emp => wrap('CustomerFailure', customers.grantPaymentTerms(id, terms, actorOf(emp)))),
    updateCustomerProfile: (token, cmd) =>
      as(token, ManagerAdmin, emp => wrap('CustomerFailure', customers.updateProfile({ ...cmd, actor: actorOf(emp) }))),
    addCustomerNote: (token, id, text) =>
      as(token, AnyStaff, emp => wrap('CustomerFailure', customers.addNote(id, text, emp.employeeId, emp.displayName))),
    lookupCompany: (token, query) =>
      as(token, AnyStaff, () => wrap('CompanyLookupFailure', CompanyRegistry.lookupQuery(deps.companyRegistry, query))),

    // ── Staff directory & store delivery / bank settings ─────────────────────
    listStaffMembers: token => as(token, ManagerAdmin, () => always(identity.listStaffMembers())),
    createStaffMember: (token, cmd) =>
      as(token, AdminOnly, () => wrap('IdentityFailure', identity.createStaffMember(cmd))),
    updateStaffRoles: (token, employeeId, roles) =>
      as(token, AdminOnly, () => wrap('IdentityFailure', identity.updateStaffRoles(employeeId, roles))),
    setStaffActive: (token, employeeId, isActive) =>
      as(token, AdminOnly, () => wrap('IdentityFailure', identity.setStaffActive(employeeId, isActive))),
    resetStaffPassword: (token, email, newRawPassword) =>
      as(token, AdminOnly, () => wrap('IdentityFailure', identity.resetPassword(email, newRawPassword))),

    getStoreDeliverySettings: token =>
      as(token, AnyStaff, async () => {
        const [pickupLocations, couriers, bankAccounts] = await Promise.all([
          checkoutOptions.listAllPickupLocations(),
          checkoutOptions.listAllCourierOptions(),
          checkoutOptions.listBankAccounts(),
        ])
        return ok({ pickupLocations, couriersByCurrency: Object.groupBy(couriers, c => c.currency), bankAccounts })
      }),
    upsertPickupLocation: (token, loc) =>
      as(token, ManagerAdmin, async () => {
        await checkoutOptions.upsertPickupLocation(loc)
        return ok(await checkoutOptions.listAllPickupLocations())
      }),
    deletePickupLocation: (token, id) =>
      as(token, ManagerAdmin, async () => {
        await checkoutOptions.deletePickupLocation(id)
        return ok(await checkoutOptions.listAllPickupLocations())
      }),
    upsertCourierOption: (token, opt) =>
      as(token, ManagerAdmin, async () => {
        await checkoutOptions.upsertCourierOption(opt)
        return ok(await couriersIn(opt.currency))
      }),
    deleteCourierOption: (token, currency, id) =>
      as(token, ManagerAdmin, async () => {
        await checkoutOptions.deleteCourierOption(id, currency)
        return ok(await couriersIn(currency))
      }),
    upsertBankAccount: (token, currency, account) =>
      as(token, ManagerAdmin, async () => {
        await checkoutOptions.upsertBankAccount(currency, account)
        return ok(await checkoutOptions.listBankAccounts())
      }),
  }
}
