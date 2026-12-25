import { type ClientOptions, createApiClient, UploadReceipt } from '@mpb/api-kernel'
import { DesignAssetArea } from '@mpb/design-core'
import {
  type AsyncResult,
  BlobKey,
  Bytes,
  err,
  FileFormat,
  Instant,
  MediaType,
  NonEmptyString,
  ok,
  Quantity,
  Result,
  Sha256,
} from '@mpb/shared'
import { StorefrontError, type StorefrontFacade } from '@mpb/storefront-api'
import { StorefrontApi } from '@mpb/storefront-http-api'
import { blobOf, collectPart, fileNameOf, ticketOf } from './facade-support.ts'

/** The value of a call whose failure is a defect. */
async function orThrow<A>(call: AsyncResult<A, StorefrontError>): Promise<A> {
  const r = await call
  if (!r.ok) throw new Error(StorefrontError.message(r.error))
  return r.value
}

/** `StorefrontFacade` over HTTP (`/api/v1/storefront`). Drop-in replacement for the in-memory facade. The order
 * operations go to `/me/orders/{id}/…`, or — for a guest order's link — to `/order-link/…` with the link's secret in the
 * `X-Order-Key` header (never in the URL).
 */
export function createHttpStorefrontFacade(options: ClientOptions): StorefrontFacade {
  const api = createApiClient(StorefrontApi, options)
  const linkHeaders = (key: string) => ({ [StorefrontApi.OrderKeyHeader]: key })
  const startSession = () => orThrow(api.startSession({}))

  return {
    getCatalog: () => orThrow(api.getCatalog({})),
    listShowcaseListings: () => orThrow(api.listShowcaseListings({})),
    getExchangeRate: (from, to) => api.getExchangeRate({ params: { from, to } }),
    compatibleFinishes: (categoryId, componentKey, materialId, printingMethodId, alreadySelected = []) =>
      api.compatibleFinishes({
        body: {
          categoryId,
          componentKey,
          materialId,
          printingMethodId,
          alreadySelectedFinishIds: [...alreadySelected],
        },
      }),
    finishParameterLimits: (categoryId, componentKey, materialId, printingMethodId) =>
      api.finishParameterLimits({ body: { categoryId, componentKey, materialId, printingMethodId } }),
    configureAndQuote: (cmd, currency, speed = 'Standard', token, promoCode, lang = 'En') =>
      api.configureAndQuote({ token, body: { cmd, currency, speed, promoCode, lang } }),
    pricePreset: (categoryId, presetId, currency, speed = 'Standard', specsOverride, token, lang = 'En') =>
      api.pricePreset({ token, body: { categoryId, presetId, currency, speed, specsOverride, lang } }),
    quotePriceMatrix: (cmd, quantities, currency, token, promoCode) =>
      api.quotePriceMatrix({ token, body: { cmd, quantities: [...quantities], currency, promoCode } }),

    startSession,
    currentSession: token => api.currentSession({ token }),
    loginWithPassword: (token, email, password) => api.loginWithPassword({ token, body: { email, password } }),
    requestCustomerOtp: (identifier, language = 'En') => api.requestCustomerOtp({ body: { identifier, language } }),
    verifyOtp: (token, challengeId, code) => api.verifyOtp({ token, body: { challengeId, code } }),
    // A session the server refuses to end still has to be replaced by a fresh guest one.
    logout: async token => {
      const r = await api.logout({ token })
      return r.ok ? r.value : startSession()
    },
    lookupCompany: (token, query) => api.lookupCompany({ token, params: { query } }),

    getCart: async token => Result.map(await api.getCart({ token }), r => r.cart),
    addConfiguredProductToCart: (
      token,
      cmd,
      currency,
      speed = 'Standard',
      copies = Quantity.one,
      artworkIds = {},
      productionNote,
    ) => api.addConfiguredProductToCart({ token, body: { cmd, currency, speed, copies, artworkIds, productionNote } }),
    getCartLineConfiguration: (token, lineId) => api.getCartLineConfiguration({ token, params: { lineId } }),
    updateCartLineConfiguration: (token, lineId, cmd, currency, speed = 'Standard', artworkIds = {}, productionNote) =>
      api.updateCartLineConfiguration({
        token,
        params: { lineId },
        body: { cmd, currency, speed, artworkIds, productionNote },
      }),
    updateCartLineCopies: (token, lineId, copies) =>
      api.updateCartLineCopies({ token, params: { lineId }, body: { copies } }),
    removeCartLine: async (token, lineId) =>
      Result.map(await api.removeCartLine({ token, params: { lineId } }), r => r.cart),
    clearCart: token => api.clearCart({ token }),
    applyCartPromo: (token, code) => api.applyCartPromo({ token, body: { code } }),
    removeCartPromo: async token => Result.map(await api.removeCartPromo({ token }), r => r.cart),

    getCheckoutOptions: (token, source, currency, promoCode) =>
      api.getCheckoutOptions({ token, body: { source, currency, promoCode } }),
    previewCheckout: (token, source, currency, deliveryChoice, promoCode) =>
      api.previewCheckout({ token, body: { source, currency, deliveryChoice, promoCode } }),
    submitCheckout: (token, body) => api.submitCheckout({ token, body }),

    listMyOrders: token => api.listMyOrders({ token }),
    updateMyAddresses: (token, billingAddress, shippingAddresses, defaultShippingIndex) =>
      api.updateMyAddresses({
        token,
        body: { billingAddress, shippingAddresses: [...shippingAddresses], defaultShippingIndex },
      }),
    getOrder: (token, access) =>
      access._tag === 'Mine'
        ? api.getOrder({ token, params: { orderId: access.orderId } })
        : api.getLinkedOrder({ token, headers: linkHeaders(access.key) }),
    linkGuestOrderToAccount: (token, key) => api.linkGuestOrderToAccount({ token, headers: linkHeaders(key) }),
    getOrderPaymentInstructions: (token, access) =>
      access._tag === 'Mine'
        ? api.getOrderPaymentInstructions({ token, params: { orderId: access.orderId } })
        : api.getLinkedOrderPaymentInstructions({ token, headers: linkHeaders(access.key) }),
    listOrderArtworks: (token, access) =>
      access._tag === 'Mine'
        ? api.listOrderArtworks({ token, params: { orderId: access.orderId } })
        : api.listLinkedOrderArtworks({ token, headers: linkHeaders(access.key) }),
    uploadOrderLineArtwork: (token, access, lineIndex, componentKey, payload) => {
      const body = { lineIndex, componentKey, payload }
      return access._tag === 'Mine'
        ? api.uploadOrderLineArtwork({ token, params: { orderId: access.orderId }, body })
        : api.uploadLinkedOrderLineArtwork({ token, headers: linkHeaders(access.key), body })
    },
    updateOrderLineProductionNote: (token, access, lineId, note) =>
      access._tag === 'Mine'
        ? api.updateOrderLineProductionNote({
            token,
            params: { orderId: access.orderId, lineId },
            body: { note },
          })
        : api.updateLinkedOrderLineProductionNote({
            token,
            params: { lineId },
            headers: linkHeaders(access.key),
            body: { note },
          }),
    reuploadOrderArtwork: (token, access, artworkId, body) =>
      access._tag === 'Mine'
        ? api.reuploadOrderArtwork({ token, params: { orderId: access.orderId, artworkId }, body })
        : api.reuploadLinkedOrderArtwork({ token, params: { artworkId }, headers: linkHeaders(access.key), body }),

    beginUpload: async (token, purpose, fileName, sizeBytes) =>
      Result.map(await api.beginUpload({ token, body: { purpose, fileName, sizeBytes } }), i => ticketOf(i, sizeBytes)),
    receiveUpload: async (token, uploadId, part, stream) => {
      const body = await collectPart(stream)
      if (!body.ok) return err({ _tag: 'ArtworkFailure', error: body.error })
      const r = await api.receiveUpload({ token, params: { uploadId, part }, body: body.value })
      return Result.map(r, UploadReceipt.progress)
    },
    uploadDraftArtwork: (token, componentKey, expectedTrimSize, expectedPageCount, payload) =>
      api.uploadDraftArtwork({ token, body: { componentKey, expectedTrimSize, expectedPageCount, payload } }),
    deleteDraftArtwork: (token, artworkId) => api.deleteDraftArtwork({ token, params: { artworkId } }),

    listMyDesigns: token => api.listMyDesigns({ token }),
    getDesign: (token, designId) => api.getDesign({ token, params: { designId } }),
    createDesign: (token, id, name, document) => api.createDesign({ token, body: { id, name, document } }),
    saveDesign: (token, designId, expectedRevision, name, document) =>
      api.saveDesign({ token, params: { designId }, body: { expectedRevision, name, document } }),
    renameDesign: (token, designId, name) => api.renameDesign({ token, params: { designId }, body: { name } }),
    duplicateDesign: (token, designId, name) => api.duplicateDesign({ token, params: { designId }, body: { name } }),
    deleteDesign: (token, designId) => api.deleteDesign({ token, params: { designId } }),
    checkDesignAssets: async (token, sha256s) =>
      sha256s.length === 0
        ? ok({})
        : Result.map(await api.checkDesignAssets({ token, body: { sha256s: [...sha256s] } }), r =>
            Object.fromEntries(r.assets.map(a => [a.sha256, a])),
          ),
    registerDesignAsset: (token, uploadId, pixelWidth, pixelHeight) =>
      api.registerDesignAsset({ token, body: { uploadId, pixelWidth, pixelHeight } }),
    // The answer is the photo alone: what its headers do not say (pixels, upload time) is filled with placeholders.
    openDesignAsset: async (token, assetId) => {
      const r = await api.openDesignAsset({ token, params: { assetId } })
      if (!r.ok) return r
      const bytes = await Bytes.collect(r.value.body)
      const contentType = Result.getOrElse(MediaType.of(r.value.contentType), MediaType.OctetStream)
      const format = FileFormat.fromMediaType(contentType) ?? 'png'
      const sha256 = Sha256.digest(bytes)
      const storageKey = Result.getOrElse(DesignAssetArea.assetKey(sha256), BlobKey.unsafe(`designs/assets/${assetId}`))
      const blob = blobOf(storageKey, contentType, bytes)
      const record = {
        id: assetId,
        sha256,
        storageKey,
        fileName: NonEmptyString.unsafe(fileNameOf(r.value) ?? `${assetId}.${format}`),
        format,
        pixelWidth: 1,
        pixelHeight: 1,
        size: blob.info.size,
        createdAt: Instant.fromMillis(0),
      }
      return ok([record, blob])
    },
  }
}
