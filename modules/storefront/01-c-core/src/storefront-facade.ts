import {
  ArtworkOwner,
  type ArtworkSource,
  type ArtworkSubmissionView,
  PreflightRequirement,
  UploadOwner,
} from '@mpb/artwork-core'
import { ConfigurationId, type ConfigureProductCmd } from '@mpb/catalog-core'
import { CompanyRegistry, CustomerActor, type CustomerView } from '@mpb/customers-core'
import { DesignAssetArea } from '@mpb/design-core'
import type { SessionToken } from '@mpb/identity-core'
import {
  type CartLine,
  type OrderActor,
  OrderLineId,
  OrderStatus,
  type OrderView,
  ProductSnapshot,
} from '@mpb/ordering-core'
import { type ArtworkId, DesignId, type Dimension2D, err, NonNegativeMm, ok, Result, Shopper } from '@mpb/shared'
import {
  ArtworkUploadPayload,
  type CartLineConfiguration,
  type OrderAccess,
  type StorefrontFacade,
} from '@mpb/storefront-api'
import { createCheckout, invoiceTerms } from './checkout.ts'
import { createCurrencyConversionService } from './currency-conversion.ts'
import { createDrafts } from './drafts.ts'
import { createQuoting } from './quoting.ts'
import { type Caller, createSessions, uploaderOf } from './sessions.ts'
import { type Answer, type StorefrontFacadeDeps, wrap } from './support.ts'
import * as Translators from './translators.ts'

export type { StorefrontFacadeDeps } from './support.ts'

const LargeFormatMm = 400

/** Preflight requirement for an artwork; order lines pass their ordered bleed, drafts fall back to 3 mm. */
const preflightRequirement = (
  expectedTrimSize: Dimension2D,
  expectedPageCount: number | undefined,
  orderedBleed?: NonNegativeMm,
): PreflightRequirement =>
  PreflightRequirement.make({
    expectedTrimSize,
    requiredBleed: orderedBleed ?? NonNegativeMm.unsafe(3),
    minResolutionDpi:
      expectedTrimSize.width.gte(LargeFormatMm) || expectedTrimSize.height.gte(LargeFormatMm) ? 150 : 300,
    expectedPageCount,
  })

/** An order the caller opened: uploads to it are the session shopper's, made with their limits. */
type OpenedOrder = { caller: Caller; order: OrderView }

const uploadedBy = ({ shopper, customer }: Caller) => ({
  uploader: uploaderOf(customer),
  uploadedBy: UploadOwner.Shopper(shopper),
})

const uploadsLocked = ({ id: orderId, status }: OrderView) =>
  err({ _tag: 'OrderAlreadyAcceptedForArtwork', orderId, status } as const)

/** The storefront BFF over the public services of the bounded contexts (see [[StorefrontFacade]]). */
export function createStorefrontFacade(deps: StorefrontFacadeDeps): StorefrontFacade {
  const { catalog, customers, identity, artwork, carts, checkoutOptions, orders, designs, idSequence } = deps
  const conversion = deps.currencyConversion ?? createCurrencyConversionService()
  const sessions = createSessions(deps)
  const quoting = createQuoting(deps, conversion)
  const drafts = createDrafts(deps)
  const { promoSnapshot, ...checkout } = createCheckout(deps, sessions, quoting, drafts)

  /** Runs `f` for the session's shopper. */
  const asShopper = async <A>(token: SessionToken, f: (shopper: Shopper) => Answer<A>): Answer<A> => {
    const shopper = await sessions.shopper(token)
    return shopper.ok ? f(shopper.value) : shopper
  }
  /** Runs `f` for the session's shopper together with their customer account. */
  const asCaller = async <A>(token: SessionToken, f: (caller: Caller) => Answer<A>): Answer<A> => {
    const caller = await sessions.caller(token)
    return caller.ok ? f(caller.value) : caller
  }
  const asCustomer = async <A>(token: SessionToken, f: (customer: CustomerView) => Answer<A>): Answer<A> => {
    const customer = await sessions.customer(token)
    return customer.ok ? f(customer.value) : customer
  }

  // ── Cart ───────────────────────────────────────────────────────────────────

  const cartLine = async (shopper: Shopper, lineId: OrderLineId): Answer<CartLine> =>
    Result.fromOption(
      (await carts.getCart(shopper))?.lines.find(l => l.lineId === lineId),
      () => ({
        _tag: 'OrderFailure',
        error: { _tag: 'CartLineNotFound', lineId },
      }),
    )

  /** The snapshot keeps the effective bleed; request it only when it differs from the product's default, so the
   * re-opened configuration behaves like the original (e.g. switching to large format picks its larger default).
   */
  const withoutDefaultBleed = async (cmd: ConfigureProductCmd, bleed: NonNegativeMm): Promise<ConfigureProductCmd> => {
    const auto = { ...cmd, specs: { ...cmd.specs, bleed: undefined } }
    const configured = await catalog.configure(auto)
    return configured.ok && Translators.defaultBleed(configured.value.product).eq(bleed) ? auto : cmd
  }

  // ── Orders ─────────────────────────────────────────────────────────────────

  const loadOrder = async ({ customer }: Caller, access: OrderAccess): Answer<OrderView> => {
    if (access._tag === 'Link') return wrap('OrderFailure', orders.getOrderByAccessKey(access.key))
    if (!customer) return err({ _tag: 'NotACustomerSession' })
    const { orderId } = access
    const order = await wrap('OrderFailure', orders.getOrder(orderId))
    return order.ok && order.value.customer.customerId !== customer.id ? err({ _tag: 'OrderNotOwned', orderId }) : order
  }

  /** Runs `f` on the order `access` names: one of the signed-in customer's own orders, or the guest order of a link (any
   * storefront session may follow a link; holding it is the authorisation).
   */
  const onOrder = <A>(token: SessionToken, access: OrderAccess, f: (opened: OpenedOrder) => Answer<A>): Answer<A> =>
    asCaller(token, async caller => {
      const order = await loadOrder(caller, access)
      return order.ok ? f({ caller, order: order.value }) : order
    })

  /** A new revision of one of the order's artworks: before acceptance, or later when prepress asked for a new file. */
  const reviseArtwork = async (
    { caller, order }: OpenedOrder,
    artworkId: ArtworkId,
    payload: ArtworkUploadPayload,
  ): Answer<ArtworkSubmissionView> => {
    const found = await wrap('ArtworkFailure', artwork.getById(artworkId))
    if (!found.ok) return found
    const { owner, status, componentKey, latestRevision } = found.value
    if (owner._tag !== 'OrderLineRef' || owner.orderId !== order.id)
      return err({ _tag: 'OrderNotOwned', orderId: order.id })
    const needsRevision = status._tag === 'ChangesRequested' || status._tag === 'PreflightFailed'
    const allowed =
      OrderStatus.allowsCustomerArtworkUpload(order.status) || (needsRevision && !OrderStatus.isTerminal(order.status))
    if (!allowed) return uploadsLocked(order)

    const product = order.lines[owner.lineIndex]?.product
    const { trimSize, pageCount } = latestRevision.extractedSpecs
    const expectedTrim = product ? ProductSnapshot.component(product, componentKey).finishedSize : trimSize
    return wrap(
      'ArtworkFailure',
      artwork.uploadRevision({
        artworkId,
        file: payload.file,
        extractedSpecs: ArtworkUploadPayload.extractedSpecs(
          payload,
          payload.trimSizeOverride ?? expectedTrim,
          payload.pageCount ?? pageCount,
        ),
        requirement: preflightRequirement(expectedTrim, pageCount, product && ProductSnapshot.bleed(product)),
        ...uploadedBy(caller),
      }),
    )
  }

  const startSession = async () => ({ session: await identity.startGuestSession() })

  return {
    // ── Catalog & product builder ────────────────────────────────────────────
    getCatalog: () => catalog.getCatalog(),
    async listShowcaseListings() {
      const { showcases, categories } = await catalog.getCatalog()
      return Object.values(showcases)
        .filter(s => s.enabled && categories[s.categoryId]?.enabled)
        .sort((a, b) => a.sortOrder - b.sortOrder)
    },
    getExchangeRate: (from, to) => conversion.getExchangeRate(from, to),
    compatibleFinishes: (...args) => wrap('CatalogFailure', catalog.compatibleFinishes(...args)),
    finishParameterLimits: (...args) => wrap('CatalogFailure', catalog.finishParameterLimits(...args)),

    async configureAndQuote(cmd, currency, speed, token, promoCode, lang) {
      const customer = await sessions.optionalCustomer(token)
      if (!customer.ok) return customer
      return quoting.quote({ customer: customer.value, cmd, currency, speed, promoCode, lang })
    },
    async pricePreset(categoryId, presetId, currency, speed, specsOverride, token, lang) {
      const category = await wrap('CatalogFailure', catalog.getCategory(categoryId))
      if (!category.ok) return category
      const preset = category.value.presets.find(p => p.id === presetId)
      if (!preset) return err({ _tag: 'PresetNotFound', categoryId, presetId })
      const configId = ConfigurationId.unsafe(`cfg-${presetId}-${await idSequence.next()}`)
      const cmd = Translators.presetToConfigureCmd(configId, categoryId, preset, specsOverride)
      const customer = await sessions.optionalCustomer(token)
      if (!customer.ok) return customer
      return quoting.quote({ customer: customer.value, cmd, currency, speed, lang })
    },
    async quotePriceMatrix(cmd, quantities, currency, token, promoCode) {
      const customer = await sessions.optionalCustomer(token)
      if (!customer.ok) return customer
      return quoting.priceMatrix({ customer: customer.value, cmd, currency, promoCode }, quantities)
    },

    // ── Authentication & session ─────────────────────────────────────────────
    startSession,
    currentSession: async token => Result.map(await sessions.caller(token), c => c.session),
    loginWithPassword: (token, email, rawPassword) =>
      sessions.upgrade(token, () => identity.loginWithPassword(email, rawPassword)),
    requestCustomerOtp: (identifier, language) =>
      wrap('IdentityFailure', identity.requestCustomerOtp(identifier, language)),
    verifyOtp: (token, challengeId, code) => sessions.upgrade(token, () => identity.verifyOtp(challengeId, code)),
    async logout(token) {
      await identity.logout(token)
      return startSession()
    },
    lookupCompany: (token, query) =>
      asShopper(token, () => wrap('CompanyLookupFailure', CompanyRegistry.lookupQuery(deps.companyRegistry, query))),

    // ── Shopping cart ────────────────────────────────────────────────────────
    getCart: token => asShopper(token, async shopper => ok(await carts.getCart(shopper))),

    addConfiguredProductToCart: (token, cmd, currency, speed = 'Standard', copies, artworkIds = {}, productionNote) =>
      asCaller(token, async ({ shopper, customer }) => {
        const owned = await drafts.verifyOwned(shopper, artworkIds)
        if (!owned.ok) return owned
        const quoted = await quoting.quote({ customer, cmd, currency, speed })
        if (!quoted.ok) return quoted
        const lineId = OrderLineId.unsafe(`line-${await idSequence.next()}`)
        const own = await drafts.forLine(shopper, lineId, artworkIds)
        if (!own.ok) return own
        const line = Translators.toCartLine({
          lineId,
          product: quoted.value.configuration.product,
          speed,
          quote: quoted.value.pricing.effectiveQuote,
          copies,
          artworkIds: own.value,
          productionNote,
        })
        return wrap('OrderFailure', carts.addLine(shopper, line))
      }),

    getCartLineConfiguration: (token, lineId) =>
      asShopper(token, async shopper => {
        const found = await cartLine(shopper, lineId)
        if (!found.ok) return found
        const { product, runQuantity, versionCount, speed, copies, artworkIds, productionNote } = found.value
        const configId = ConfigurationId.unsafe(`cfg-line-${await idSequence.next()}`)
        const explicit = Translators.toConfigureCmd(configId, product, runQuantity, versionCount)
        const cmd = await withoutDefaultBleed(explicit, ProductSnapshot.bleed(product))
        const artworks: CartLineConfiguration['artworks'] = {}
        for (const [componentKey, artworkId] of Object.entries(artworkIds)) {
          const view = await artwork.getById(artworkId)
          if (view.ok) artworks[componentKey] = view.value
        }
        return ok({ lineId, cmd, speed, copies, artworks, productionNote })
      }),

    updateCartLineConfiguration: (token, lineId, cmd, currency, speed = 'Standard', artworkIds = {}, productionNote) =>
      asCaller(token, async ({ shopper, customer }) => {
        const existing = await cartLine(shopper, lineId)
        if (!existing.ok) return existing
        const owned = await drafts.verifyOwned(shopper, artworkIds)
        if (!owned.ok) return owned
        const quoted = await quoting.quote({ customer, cmd, currency, speed })
        if (!quoted.ok) return quoted
        const own = await drafts.forLine(shopper, lineId, artworkIds)
        if (!own.ok) return own
        const line = Translators.toCartLine({
          lineId,
          product: quoted.value.configuration.product,
          speed,
          quote: quoted.value.pricing.effectiveQuote,
          copies: existing.value.copies,
          artworkIds: own.value,
          productionNote,
        })
        const cart = await wrap('OrderFailure', carts.replaceLine(shopper, line))
        if (!cart.ok) return cart
        // Artworks the edit replaced or removed are referenced by nothing any more (best effort).
        const kept = new Set(Object.values(own.value))
        for (const artworkId of new Set(Object.values(existing.value.artworkIds)))
          if (!kept.has(artworkId)) await artwork.deleteDraft(artworkId)
        return cart
      }),

    updateCartLineCopies: (token, lineId, copies) =>
      asShopper(token, shopper => wrap('OrderFailure', carts.updateLineCopies(shopper, lineId, copies))),
    removeCartLine: (token, lineId) =>
      asShopper(token, shopper => wrap('OrderFailure', carts.removeLine(shopper, lineId))),
    clearCart: token => asShopper(token, async shopper => ok(await carts.clearCart(shopper))),
    applyCartPromo: (token, promoCode) =>
      asCaller(token, async ({ shopper, customer }) => {
        const cart = await carts.getCart(shopper)
        if (!cart) return err({ _tag: 'OrderFailure', error: { _tag: 'EmptyCart' } })
        const promo = await promoSnapshot(promoCode, cart.lines, cart.currency, customer)
        return promo.ok ? wrap('OrderFailure', carts.applyPromo(shopper, promo.value)) : promo
      }),
    removeCartPromo: token => asShopper(token, async shopper => ok(await carts.removePromo(shopper))),

    // ── Checkout & order history ─────────────────────────────────────────────
    ...checkout,
    listMyOrders: token => asCustomer(token, async customer => ok(await orders.listOrdersByCustomer(customer.id))),
    updateMyAddresses: (token, billingAddress, shippingAddresses, defaultShippingIndex) =>
      asCustomer(token, customer =>
        wrap(
          'CustomerFailure',
          customers.updateAddresses({
            id: customer.id,
            billingAddress,
            shippingAddresses: [...shippingAddresses],
            defaultShippingIndex,
            actor: CustomerActor.CustomerSelf(customer.id, Translators.fullName(customer)),
          }),
        ),
      ),

    // ── Order self-service ───────────────────────────────────────────────────
    getOrder: (token, access) => onOrder(token, access, async ({ order }) => ok(order)),
    linkGuestOrderToAccount: (token, key) =>
      asCustomer(token, customer => {
        const actor: OrderActor = { _tag: 'Customer', customerId: customer.id, name: Translators.fullName(customer) }
        return wrap('OrderFailure', orders.linkGuestOrderToCustomer(key, customer.id, actor))
      }),
    getOrderPaymentInstructions: (token, access) =>
      onOrder(token, access, async ({ caller: { customer }, order }) => {
        // A guest order has no invoice terms, even when a signed-in customer follows its link.
        const owner = customer?.id === order.customer.customerId ? customer : undefined
        const { grandTotalGross, currency } = order.totals
        const { dueDays } = invoiceTerms(owner)
        return ok(
          await checkoutOptions.generatePaymentInstructions(
            order.orderNumber,
            order.payment.method,
            grandTotalGross,
            currency,
            dueDays,
          ),
        )
      }),

    beginUpload: (token, purpose, fileName, size) =>
      asCaller(token, ({ shopper, customer }) =>
        wrap(
          'ArtworkFailure',
          artwork.beginUpload({
            owner: UploadOwner.Shopper(shopper),
            purpose,
            fileName,
            size,
            uploader: uploaderOf(customer),
          }),
        ),
      ),
    receiveUpload: (token, uploadId, part, body) =>
      asShopper(token, shopper =>
        wrap('ArtworkFailure', artwork.receiveUpload(uploadId, UploadOwner.Shopper(shopper), part, body)),
      ),

    uploadDraftArtwork: (token, componentKey, expectedTrimSize, expectedPageCount, payload) =>
      asCaller(token, async caller => {
        const { designId } = payload
        let source: ArtworkSource = { _tag: 'CustomerUpload' }
        if (designId !== undefined) {
          const design = await wrap('DesignFailure', designs.get(designId, caller.shopper))
          if (!design.ok) return design
          source = { _tag: 'DesignStudio', designId }
        }
        return wrap(
          'ArtworkFailure',
          artwork.upload({
            artworkId: await drafts.nextArtworkId(),
            owner: ArtworkOwner.Draft(caller.shopper),
            componentKey,
            file: payload.file,
            extractedSpecs: ArtworkUploadPayload.extractedSpecs(
              payload,
              payload.trimSizeOverride ?? expectedTrimSize,
              payload.pageCount ?? expectedPageCount ?? 1,
            ),
            requirement: preflightRequirement(expectedTrimSize, expectedPageCount),
            ...uploadedBy(caller),
            source,
          }),
        )
      }),
    deleteDraftArtwork: (token, artworkId) =>
      asShopper(token, async shopper => {
        const isOwn = ({ owner }: ArtworkSubmissionView) =>
          owner._tag === 'Draft' && Shopper.equals(owner.shopper, shopper)
        const owned = await drafts.verify([artworkId], isOwn)
        if (!owned.ok) return owned
        const cart = await carts.getCart(shopper)
        // Still printed by a cart line: the configurator only lets go of it (an edit that replaces it deletes it).
        if (cart?.lines.some(l => Object.values(l.artworkIds).includes(artworkId))) return ok()
        return wrap('ArtworkFailure', artwork.deleteDraft(artworkId))
      }),

    listOrderArtworks: (token, access) =>
      onOrder(token, access, async ({ order }) => {
        const byLine = await Promise.all(
          order.lines.map((_, lineIndex) => artwork.listByOwner(ArtworkOwner.OrderLineRef(order.id, lineIndex))),
        )
        return ok(byLine.flat())
      }),
    uploadOrderLineArtwork: (token, access, lineIndex, componentKey, payload) =>
      onOrder(token, access, async opened => {
        const { caller, order } = opened
        if (!OrderStatus.allowsCustomerArtworkUpload(order.status)) return uploadsLocked(order)
        const product = order.lines[lineIndex]?.product
        if (!product) {
          const lineId = OrderLineId.unsafe(`index-${lineIndex}`)
          return err({ _tag: 'OrderFailure', error: { _tag: 'OrderLineNotFound', orderId: order.id, lineId } })
        }
        const owner = ArtworkOwner.OrderLineRef(order.id, lineIndex)
        const existing = (await artwork.listByOwner(owner)).find(a => a.componentKey === componentKey)
        if (existing) return reviseArtwork(opened, existing.id, payload)

        const { finishedSize } = ProductSnapshot.component(product, componentKey)
        const expectedPages = ProductSnapshot.expectedArtworkPages(product, componentKey)
        const artworkId = await drafts.nextArtworkId()
        const uploaded = await wrap(
          'ArtworkFailure',
          artwork.upload({
            artworkId,
            owner,
            componentKey,
            file: payload.file,
            extractedSpecs: ArtworkUploadPayload.extractedSpecs(
              payload,
              payload.trimSizeOverride ?? finishedSize,
              payload.pageCount ?? expectedPages,
            ),
            requirement: preflightRequirement(finishedSize, expectedPages, ProductSnapshot.bleed(product)),
            ...uploadedBy(caller),
          }),
        )
        if (!uploaded.ok) return uploaded
        const attached = await wrap('OrderFailure', orders.attachArtwork(order.id, lineIndex, componentKey, artworkId))
        return attached.ok ? uploaded : attached
      }),
    updateOrderLineProductionNote: (token, access, lineId, note) =>
      onOrder(token, access, ({ order }) => {
        const { customerId, fullName: name } = order.customer
        const actor: OrderActor = { _tag: 'Customer', customerId, name }
        return wrap('OrderFailure', orders.updateLineProductionNote(order.id, lineId, note, actor))
      }),
    reuploadOrderArtwork: (token, access, artworkId, payload) =>
      onOrder(token, access, opened => reviseArtwork(opened, artworkId, payload)),

    // ── Design Studio ────────────────────────────────────────────────────────
    listMyDesigns: token => asShopper(token, async shopper => ok(await designs.listByOwner(shopper))),
    getDesign: (token, id) => asShopper(token, shopper => wrap('DesignFailure', designs.get(id, shopper))),
    createDesign: (token, id, name, document) =>
      asShopper(token, owner => wrap('DesignFailure', designs.create({ id, owner, name, document }))),
    saveDesign: (token, id, expectedRevision, name, document) =>
      asShopper(token, requester =>
        wrap('DesignFailure', designs.save({ id, requester, expectedRevision, name, document })),
      ),
    renameDesign: (token, id, name) =>
      asShopper(token, shopper => wrap('DesignFailure', designs.rename(id, shopper, name))),
    duplicateDesign: (token, id, name) =>
      asShopper(token, async shopper => {
        const newId = DesignId.unsafe(`dsg-${await idSequence.next()}`)
        return wrap('DesignFailure', designs.duplicate(id, newId, shopper, name))
      }),
    deleteDesign: (token, id) => asShopper(token, shopper => wrap('DesignFailure', designs.delete(id, shopper))),
    checkDesignAssets: (token, sha256s) =>
      asShopper(token, async shopper => ok(await designs.checkAssets(shopper, sha256s))),
    registerDesignAsset: (token, uploadId, pixelWidth, pixelHeight) =>
      asShopper(token, async owner => {
        const claimed = await wrap(
          'ArtworkFailure',
          artwork.claimDesignAssetUpload(uploadId, UploadOwner.Shopper(owner), DesignAssetArea.assetKey),
        )
        if (!claimed.ok) return claimed
        const [fileName, { key: storageKey, format, size, sha256 }] = claimed.value
        return wrap(
          'DesignFailure',
          designs.registerAsset({ owner, fileName, storageKey, format, size, sha256, pixelWidth, pixelHeight }),
        )
      }),
    openDesignAsset: (token, assetId) =>
      asShopper(token, shopper => wrap('DesignFailure', designs.openAsset(assetId, shopper))),
  }
}
