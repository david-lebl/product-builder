import { type Handlers, UploadInstruction, UploadReceipt } from '@mpb/api-kernel'
import { type RateLimiter, registerApi } from '@mpb/api-kernel/server'
import { OrderAccessKey } from '@mpb/ordering-core'
import { type AsyncResult, FileFormat, ok, Result } from '@mpb/shared'
import { OrderAccess, StorefrontError, type StorefrontFacade } from '@mpb/storefront-api'
import { StorefrontApi } from '@mpb/storefront-http-api'
import type { FastifyInstance } from 'fastify'

const { OrderKeyHeader, uploadParts } = StorefrontApi

/** The guest order a link's key opens; a missing or malformed key is an unknown link. */
const linkKey = (headers: { [OrderKeyHeader]?: string | undefined }): Result<OrderAccessKey, StorefrontError> =>
  Result.mapError(OrderAccessKey.of(headers[OrderKeyHeader] ?? ''), () => ({
    _tag: 'OrderFailure',
    error: { _tag: 'OrderLinkNotFound' },
  }))

async function linked<A>(
  headers: { [OrderKeyHeader]?: string | undefined },
  f: (access: OrderAccess) => AsyncResult<A, StorefrontError>,
): AsyncResult<A, StorefrontError> {
  const key = linkKey(headers)
  return key.ok ? f(OrderAccess.Link(key.value)) : key
}

/** `StorefrontApi` answered by a facade. */
export function storefrontHandlers(facade: StorefrontFacade): Handlers<typeof StorefrontApi> {
  return {
    getCatalog: async () => ok(await facade.getCatalog()),
    listShowcaseListings: async () => ok(await facade.listShowcaseListings()),
    getExchangeRate: ({ params: { from, to } }) => facade.getExchangeRate(from, to),
    compatibleFinishes: ({ body: b }) =>
      facade.compatibleFinishes(
        b.categoryId,
        b.componentKey,
        b.materialId,
        b.printingMethodId,
        b.alreadySelectedFinishIds,
      ),
    finishParameterLimits: ({ body: b }) =>
      facade.finishParameterLimits(b.categoryId, b.componentKey, b.materialId, b.printingMethodId),
    configureAndQuote: ({ token, body: b }) =>
      facade.configureAndQuote(b.cmd, b.currency, b.speed, token, b.promoCode, b.lang),
    pricePreset: ({ token, body: b }) =>
      facade.pricePreset(b.categoryId, b.presetId, b.currency, b.speed, b.specsOverride, token, b.lang),
    quotePriceMatrix: ({ token, body: b }) =>
      facade.quotePriceMatrix(b.cmd, b.quantities, b.currency, token, b.promoCode),

    startSession: async () => ok(await facade.startSession()),
    currentSession: ({ token }) => facade.currentSession(token),
    loginWithPassword: ({ token, body }) => facade.loginWithPassword(token, body.email, body.password),
    requestCustomerOtp: ({ body }) => facade.requestCustomerOtp(body.identifier, body.language),
    verifyOtp: ({ token, body }) => facade.verifyOtp(token, body.challengeId, body.code),
    logout: async ({ token }) => ok(await facade.logout(token)),
    lookupCompany: ({ token, params }) => facade.lookupCompany(token, params.query),

    getCart: async ({ token }) => Result.map(await facade.getCart(token), cart => ({ cart })),
    addConfiguredProductToCart: ({ token, body: b }) =>
      facade.addConfiguredProductToCart(token, b.cmd, b.currency, b.speed, b.copies, b.artworkIds, b.productionNote),
    getCartLineConfiguration: ({ token, params }) => facade.getCartLineConfiguration(token, params.lineId),
    updateCartLineConfiguration: ({ token, params, body: b }) =>
      facade.updateCartLineConfiguration(
        token,
        params.lineId,
        b.cmd,
        b.currency,
        b.speed,
        b.artworkIds,
        b.productionNote,
      ),
    updateCartLineCopies: ({ token, params, body }) => facade.updateCartLineCopies(token, params.lineId, body.copies),
    removeCartLine: async ({ token, params }) =>
      Result.map(await facade.removeCartLine(token, params.lineId), cart => ({ cart })),
    clearCart: ({ token }) => facade.clearCart(token),
    applyCartPromo: ({ token, body }) => facade.applyCartPromo(token, body.code),
    removeCartPromo: async ({ token }) => Result.map(await facade.removeCartPromo(token), cart => ({ cart })),

    getCheckoutOptions: ({ token, body: b }) => facade.getCheckoutOptions(token, b.source, b.currency, b.promoCode),
    previewCheckout: ({ token, body: b }) =>
      facade.previewCheckout(token, b.source, b.currency, b.deliveryChoice, b.promoCode),
    submitCheckout: ({ token, body }) => facade.submitCheckout(token, body),

    listMyOrders: ({ token }) => facade.listMyOrders(token),
    updateMyAddresses: ({ token, body: b }) =>
      facade.updateMyAddresses(token, b.billingAddress, b.shippingAddresses, b.defaultShippingIndex),
    getOrder: ({ token, params }) => facade.getOrder(token, OrderAccess.Mine(params.orderId)),
    getOrderPaymentInstructions: ({ token, params }) =>
      facade.getOrderPaymentInstructions(token, OrderAccess.Mine(params.orderId)),
    listOrderArtworks: ({ token, params }) => facade.listOrderArtworks(token, OrderAccess.Mine(params.orderId)),
    uploadOrderLineArtwork: ({ token, params, body: b }) =>
      facade.uploadOrderLineArtwork(token, OrderAccess.Mine(params.orderId), b.lineIndex, b.componentKey, b.payload),
    updateOrderLineProductionNote: ({ token, params: { orderId, lineId }, body }) =>
      facade.updateOrderLineProductionNote(token, OrderAccess.Mine(orderId), lineId, body.note),
    reuploadOrderArtwork: ({ token, params: { orderId, artworkId }, body }) =>
      facade.reuploadOrderArtwork(token, OrderAccess.Mine(orderId), artworkId, body),

    getLinkedOrder: ({ token, headers }) => linked(headers, access => facade.getOrder(token, access)),
    getLinkedOrderPaymentInstructions: ({ token, headers }) =>
      linked(headers, access => facade.getOrderPaymentInstructions(token, access)),
    listLinkedOrderArtworks: ({ token, headers }) => linked(headers, access => facade.listOrderArtworks(token, access)),
    uploadLinkedOrderLineArtwork: ({ token, headers, body: b }) =>
      linked(headers, access => facade.uploadOrderLineArtwork(token, access, b.lineIndex, b.componentKey, b.payload)),
    updateLinkedOrderLineProductionNote: ({ token, headers, params, body }) =>
      linked(headers, access => facade.updateOrderLineProductionNote(token, access, params.lineId, body.note)),
    reuploadLinkedOrderArtwork: ({ token, headers, params, body }) =>
      linked(headers, access => facade.reuploadOrderArtwork(token, access, params.artworkId, body)),
    linkGuestOrderToAccount: async ({ token, headers }) => {
      const key = linkKey(headers)
      return key.ok ? facade.linkGuestOrderToAccount(token, key.value) : key
    },

    beginUpload: async ({ token, body: b }) =>
      Result.map(await facade.beginUpload(token, b.purpose, b.fileName, b.sizeBytes), ticket =>
        UploadInstruction.from(ticket, uploadParts),
      ),
    receiveUpload: async ({ token, params, body }) =>
      Result.map(await facade.receiveUpload(token, params.uploadId, params.part, body), UploadReceipt.from),
    uploadDraftArtwork: ({ token, body: b }) =>
      facade.uploadDraftArtwork(token, b.componentKey, b.expectedTrimSize, b.expectedPageCount, b.payload),
    deleteDraftArtwork: ({ token, params }) => facade.deleteDraftArtwork(token, params.artworkId),

    listMyDesigns: ({ token }) => facade.listMyDesigns(token),
    createDesign: ({ token, body: b }) => facade.createDesign(token, b.id, b.name, b.document),
    checkDesignAssets: async ({ token, body }) =>
      Result.map(await facade.checkDesignAssets(token, body.sha256s), assets => ({ assets: Object.values(assets) })),
    registerDesignAsset: ({ token, body: b }) =>
      facade.registerDesignAsset(token, b.uploadId, b.pixelWidth, b.pixelHeight),
    openDesignAsset: async ({ token, params }) =>
      Result.map(await facade.openDesignAsset(token, params.assetId), ([record, { info, body }]) => {
        const disposition = FileFormat.info(record.format).inlineSafe ? 'inline' : 'attachment'
        return {
          contentType: info.contentType,
          size: info.size,
          headers: {
            'Content-Disposition': `${disposition}; filename="${record.fileName.replace(/[^A-Za-z0-9._-]/g, '_')}"`,
            'X-Content-Type-Options': 'nosniff',
            'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox",
            'Cache-Control': 'private, max-age=3600',
          },
          body,
        }
      }),
    getDesign: ({ token, params }) => facade.getDesign(token, params.designId),
    saveDesign: ({ token, params, body: b }) =>
      facade.saveDesign(token, params.designId, b.expectedRevision, b.name, b.document),
    renameDesign: ({ token, params, body }) => facade.renameDesign(token, params.designId, body.name),
    duplicateDesign: ({ token, params, body }) => facade.duplicateDesign(token, params.designId, body.name),
    deleteDesign: ({ token, params }) => facade.deleteDesign(token, params.designId),
  }
}

/** Serves `/api/v1/storefront`. `throttles`: `uploads` guards announcing files and receiving their parts,
 * `guestSessions` the creation of guest sessions.
 */
export function registerStorefrontRoutes(
  app: FastifyInstance,
  facade: StorefrontFacade,
  options: { readonly throttles?: { readonly uploads?: RateLimiter; readonly guestSessions?: RateLimiter } } = {},
): void {
  registerApi(app, StorefrontApi, storefrontHandlers(facade), {
    ...options,
    message: StorefrontError.message,
    unauthenticated: { _tag: 'IdentityFailure', error: { _tag: 'SessionNotFound' } },
  })
}
