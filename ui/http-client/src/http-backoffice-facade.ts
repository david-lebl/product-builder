import { type ClientOptions, createApiClient, UploadReceipt } from '@mpb/api-kernel'
import type { BackofficeFacade } from '@mpb/backoffice-api'
import { BackofficeApi } from '@mpb/backoffice-http-api'
import { type ProductionFile, ProductionFileRole } from '@mpb/design-core'
import { BlobKey, Bytes, err, MediaType, NonEmptyString, ok, Result, Sha256 } from '@mpb/shared'
import { blobOf, collectPart, fileNameOf, ticketOf } from './facade-support.ts'

/** `BackofficeFacade` over HTTP (`/api/v1/admin`). Staff roles are enforced by the server. */
export function createHttpBackofficeFacade(options: ClientOptions): BackofficeFacade {
  const api = createApiClient(BackofficeApi, options)
  return {
    loginStaff: (email, password) => api.loginStaff({ body: { email, password } }),
    validateStaffSession: token => api.validateStaffSession({ token }),
    logoutStaff: async token => {
      await api.logoutStaff({ token })
    },
    getDashboardSummary: token => api.getDashboardSummary({ token }),

    listOrders: (token, filter = {}) => api.listOrders({ token, body: { statuses: [], ...filter } }),
    getOrder: (token, orderId) => api.getOrder({ token, params: { orderId } }),
    acceptOrder: (token, orderId, note) => api.acceptOrder({ token, params: { orderId }, body: { note } }),
    putOrderOnHold: (token, orderId, reason) => api.putOrderOnHold({ token, params: { orderId }, body: { reason } }),
    resumeOrderFromHold: (token, orderId, note) =>
      api.resumeOrderFromHold({ token, params: { orderId }, body: { note } }),
    advanceOrderStage: (token, orderId, target, note) =>
      api.advanceOrderStage({ token, params: { orderId }, body: { target, note } }),
    confirmOrderPayment: (token, orderId, note) =>
      api.confirmOrderPayment({ token, params: { orderId }, body: { note } }),
    markOrderPaymentStatus: (token, orderId, status, note) =>
      api.markOrderPaymentStatus({ token, params: { orderId }, body: { status, note } }),
    editOrderLine: (token, body) => api.editOrderLine({ token, body }),
    cancelOrder: (token, orderId, reason) => api.cancelOrder({ token, params: { orderId }, body: { reason } }),
    addOrderInternalNote: (token, orderId, text) =>
      api.addOrderInternalNote({ token, params: { orderId }, body: { text } }),

    listOrderArtwork: (token, orderId) => api.listOrderArtwork({ token, params: { orderId } }),
    approveArtwork: (token, artworkId, overrideFailures = false) =>
      api.approveArtwork({ token, params: { artworkId }, body: { overrideFailures } }),
    requestArtworkChanges: (token, artworkId, text) =>
      api.requestArtworkChanges({ token, params: { artworkId }, body: { text } }),
    rejectArtwork: (token, artworkId, reason) => api.rejectArtwork({ token, params: { artworkId }, body: { reason } }),
    beginUpload: async (token, purpose, fileName, sizeBytes) =>
      Result.map(await api.beginUpload({ token, body: { purpose, fileName, sizeBytes } }), i => ticketOf(i, sizeBytes)),
    receiveUpload: async (token, uploadId, part, stream) => {
      const body = await collectPart(stream)
      if (!body.ok) return err({ _tag: 'ArtworkFailure', error: body.error })
      const r = await api.receiveUpload({ token, params: { uploadId, part }, body: body.value })
      return Result.map(r, UploadReceipt.progress)
    },
    uploadStaffArtworkRevision: (token, orderId, artworkId, body) =>
      api.uploadStaffArtworkRevision({ token, params: { orderId, artworkId }, body }),
    uploadStaffOrderLineArtwork: (token, orderId, lineIndex, componentKey, payload) =>
      api.uploadStaffOrderLineArtwork({ token, params: { orderId }, body: { lineIndex, componentKey, payload } }),
    rerunArtworkPreflight: (token, orderId, artworkId) =>
      api.rerunArtworkPreflight({ token, params: { orderId, artworkId } }),

    listProductionProfiles: token => api.listProductionProfiles({ token }),
    listOrderDesignSnapshots: (token, orderId) => api.listOrderDesignSnapshots({ token, params: { orderId } }),
    listOrderProductionOutputs: (token, orderId) => api.listOrderProductionOutputs({ token, params: { orderId } }),
    generateProductionPdf: (token, orderId, snapshotId, profileId) =>
      api.generateProductionPdf({ token, params: { orderId }, body: { snapshotId, profileId } }),
    downloadProductionFile: async (token, outputId, role) => {
      const r = await api.downloadProductionFile({ token, params: { outputId, role } })
      if (!r.ok) return r
      const bytes = await Bytes.collect(r.value.body)
      const slug = ProductionFileRole.fileSlug(role)
      const blob = blobOf(
        BlobKey.unsafe(`production/${outputId}/${slug}.pdf`),
        Result.getOrElse(MediaType.of(r.value.contentType), MediaType.Pdf),
        bytes,
      )
      const file: ProductionFile = {
        role,
        fileName: NonEmptyString.unsafe(fileNameOf(r.value) ?? `${outputId}-${slug}.pdf`),
        blobKey: blob.info.key,
        format: 'pdf',
        size: blob.info.size,
        sha256: Sha256.digest(bytes),
      }
      return ok([file, blob])
    },

    getCatalog: token => api.getCatalog({ token }),
    getRuleset: token => api.getRuleset({ token }),
    upsertCategory: (token, body) => api.upsertCategory({ token, body }),
    deleteCategory: (token, id) => api.deleteCategory({ token, params: { id } }),
    upsertMaterial: (token, body) => api.upsertMaterial({ token, body }),
    deleteMaterial: (token, id) => api.deleteMaterial({ token, params: { id } }),
    upsertFinish: (token, body) => api.upsertFinish({ token, body }),
    deleteFinish: (token, id) => api.deleteFinish({ token, params: { id } }),
    upsertPrintingMethod: (token, body) => api.upsertPrintingMethod({ token, body }),
    deletePrintingMethod: (token, id) => api.deletePrintingMethod({ token, params: { id } }),
    upsertShowcaseListing: (token, body) => api.upsertShowcaseListing({ token, body }),
    deleteShowcaseListing: (token, categoryId) => api.deleteShowcaseListing({ token, params: { categoryId } }),
    upsertRule: (token, body) => api.upsertRule({ token, body }),
    deleteRule: (token, id) => api.deleteRule({ token, params: { id } }),

    listPricelists: token => api.listPricelists({ token }),
    savePricelist: (token, body) => api.savePricelist({ token, body }),
    listAgreements: token => api.listAgreements({ token }),
    saveAgreement: (token, body) => api.saveAgreement({ token, body }),
    deleteAgreement: (token, target, currency) => api.deleteAgreement({ token, body: { target, currency } }),
    listPromoCodes: token => api.listPromoCodes({ token }),
    savePromoCode: (token, body) => api.savePromoCode({ token, body }),
    setPromoCodeActive: (token, id, active) => api.setPromoCodeActive({ token, params: { id }, body: { active } }),
    deletePromoCode: (token, id) => api.deletePromoCode({ token, params: { id } }),
    listCostSheets: token => api.listCostSheets({ token }),
    saveCostSheet: (token, body) => api.saveCostSheet({ token, body }),
    simulateMargin: (token, body) => api.simulateMargin({ token, body }),

    listCustomers: (token, filter = {}) => api.listCustomers({ token, body: filter }),
    getCustomerDetail: (token, customerId) => api.getCustomerDetail({ token, params: { customerId } }),
    registerCustomer: (token, body) => api.registerCustomer({ token, body }),
    approveCustomer: (token, customerId) => api.approveCustomer({ token, params: { customerId } }),
    suspendCustomer: (token, customerId, reason) =>
      api.suspendCustomer({ token, params: { customerId }, body: { reason } }),
    deactivateCustomer: (token, customerId, reason) =>
      api.deactivateCustomer({ token, params: { customerId }, body: { reason } }),
    changeCustomerTier: (token, customerId, tier) =>
      api.changeCustomerTier({ token, params: { customerId }, body: { tier } }),
    grantCustomerPaymentTerms: (token, customerId, body) =>
      api.grantCustomerPaymentTerms({ token, params: { customerId }, body }),
    updateCustomerProfile: (token, body) => api.updateCustomerProfile({ token, body }),
    addCustomerNote: (token, customerId, text) =>
      api.addCustomerNote({ token, params: { customerId }, body: { text } }),
    lookupCompany: (token, query) => api.lookupCompany({ token, params: { query } }),

    listStaffMembers: token => api.listStaffMembers({ token }),
    createStaffMember: (token, body) => api.createStaffMember({ token, body }),
    updateStaffRoles: (token, employeeId, roles) =>
      api.updateStaffRoles({ token, params: { employeeId }, body: { roles: [...roles] } }),
    setStaffActive: (token, employeeId, active) =>
      api.setStaffActive({ token, params: { employeeId }, body: { active } }),
    resetStaffPassword: (token, email, newPassword) => api.resetStaffPassword({ token, body: { email, newPassword } }),

    getStoreDeliverySettings: token => api.getStoreDeliverySettings({ token }),
    upsertPickupLocation: (token, body) => api.upsertPickupLocation({ token, body }),
    deletePickupLocation: (token, id) => api.deletePickupLocation({ token, params: { id } }),
    upsertCourierOption: (token, body) => api.upsertCourierOption({ token, body }),
    deleteCourierOption: (token, currency, id) => api.deleteCourierOption({ token, params: { currency, id } }),
    upsertBankAccount: (token, currency, body) => api.upsertBankAccount({ token, params: { currency }, body }),
  }
}
