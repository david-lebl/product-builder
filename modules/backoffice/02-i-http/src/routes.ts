import { type Handlers, UploadInstruction, UploadReceipt } from '@mpb/api-kernel'
import { type RateLimiter, registerApi } from '@mpb/api-kernel/server'
import { BackofficeError, type BackofficeFacade } from '@mpb/backoffice-api'
import { BackofficeApi } from '@mpb/backoffice-http-api'
import { ok, Result } from '@mpb/shared'
import type { FastifyInstance } from 'fastify'

/** `BackofficeApi` answered by a facade, which also enforces the staff roles. */
export function backofficeHandlers(facade: BackofficeFacade): Handlers<typeof BackofficeApi> {
  return {
    loginStaff: ({ body }) => facade.loginStaff(body.email, body.password),
    validateStaffSession: ({ token }) => facade.validateStaffSession(token),
    logoutStaff: async ({ token }) => ok(await facade.logoutStaff(token)),
    getDashboardSummary: ({ token }) => facade.getDashboardSummary(token),
    listOrders: ({ token, body }) => facade.listOrders(token, body),
    getOrder: ({ token, params }) => facade.getOrder(token, params.orderId),
    acceptOrder: ({ token, params, body }) => facade.acceptOrder(token, params.orderId, body.note),
    putOrderOnHold: ({ token, params, body }) => facade.putOrderOnHold(token, params.orderId, body.reason),
    resumeOrderFromHold: ({ token, params, body }) => facade.resumeOrderFromHold(token, params.orderId, body.note),
    advanceOrderStage: ({ token, params, body }) =>
      facade.advanceOrderStage(token, params.orderId, body.target, body.note),
    confirmOrderPayment: ({ token, params, body }) => facade.confirmOrderPayment(token, params.orderId, body.note),
    markOrderPaymentStatus: ({ token, params, body }) =>
      facade.markOrderPaymentStatus(token, params.orderId, body.status, body.note),
    editOrderLine: ({ token, body }) => facade.editOrderLine(token, body),
    cancelOrder: ({ token, params, body }) => facade.cancelOrder(token, params.orderId, body.reason),
    addOrderInternalNote: ({ token, params, body }) => facade.addOrderInternalNote(token, params.orderId, body.text),
    beginUpload: async ({ token, body: b }) =>
      Result.map(await facade.beginUpload(token, b.purpose, b.fileName, b.sizeBytes), ticket =>
        UploadInstruction.from(ticket, BackofficeApi.uploadParts),
      ),
    receiveUpload: async ({ token, params, body }) =>
      Result.map(await facade.receiveUpload(token, params.uploadId, params.part, body), UploadReceipt.from),
    listOrderArtwork: ({ token, params }) => facade.listOrderArtwork(token, params.orderId),
    approveArtwork: ({ token, params, body }) => facade.approveArtwork(token, params.artworkId, body.overrideFailures),
    requestArtworkChanges: ({ token, params, body }) =>
      facade.requestArtworkChanges(token, params.artworkId, body.text),
    rejectArtwork: ({ token, params, body }) => facade.rejectArtwork(token, params.artworkId, body.reason),
    uploadStaffArtworkRevision: ({ token, params, body }) =>
      facade.uploadStaffArtworkRevision(token, params.orderId, params.artworkId, body),
    uploadStaffOrderLineArtwork: ({ token, params, body }) =>
      facade.uploadStaffOrderLineArtwork(token, params.orderId, body.lineIndex, body.componentKey, body.payload),
    rerunArtworkPreflight: ({ token, params }) => facade.rerunArtworkPreflight(token, params.orderId, params.artworkId),
    getCatalog: ({ token }) => facade.getCatalog(token),
    getRuleset: ({ token }) => facade.getRuleset(token),
    upsertCategory: ({ token, body }) => facade.upsertCategory(token, body),
    deleteCategory: ({ token, params }) => facade.deleteCategory(token, params.id),
    upsertMaterial: ({ token, body }) => facade.upsertMaterial(token, body),
    deleteMaterial: ({ token, params }) => facade.deleteMaterial(token, params.id),
    upsertFinish: ({ token, body }) => facade.upsertFinish(token, body),
    deleteFinish: ({ token, params }) => facade.deleteFinish(token, params.id),
    upsertPrintingMethod: ({ token, body }) => facade.upsertPrintingMethod(token, body),
    deletePrintingMethod: ({ token, params }) => facade.deletePrintingMethod(token, params.id),
    upsertShowcaseListing: ({ token, body }) => facade.upsertShowcaseListing(token, body),
    deleteShowcaseListing: ({ token, params }) => facade.deleteShowcaseListing(token, params.categoryId),
    upsertRule: ({ token, body }) => facade.upsertRule(token, body),
    deleteRule: ({ token, params }) => facade.deleteRule(token, params.id),
    listPricelists: ({ token }) => facade.listPricelists(token),
    savePricelist: ({ token, body }) => facade.savePricelist(token, body),
    listAgreements: ({ token }) => facade.listAgreements(token),
    saveAgreement: ({ token, body }) => facade.saveAgreement(token, body),
    deleteAgreement: ({ token, body }) => facade.deleteAgreement(token, body.target, body.currency),
    listPromoCodes: ({ token }) => facade.listPromoCodes(token),
    savePromoCode: ({ token, body }) => facade.savePromoCode(token, body),
    setPromoCodeActive: ({ token, params, body }) => facade.setPromoCodeActive(token, params.id, body.active),
    deletePromoCode: ({ token, params }) => facade.deletePromoCode(token, params.id),
    listCostSheets: ({ token }) => facade.listCostSheets(token),
    saveCostSheet: ({ token, body }) => facade.saveCostSheet(token, body),
    simulateMargin: ({ token, body }) => facade.simulateMargin(token, body),
    listCustomers: ({ token, body }) => facade.listCustomers(token, body),
    getCustomerDetail: ({ token, params }) => facade.getCustomerDetail(token, params.customerId),
    lookupCompany: ({ token, params }) => facade.lookupCompany(token, params.query),
    registerCustomer: ({ token, body }) => facade.registerCustomer(token, body),
    approveCustomer: ({ token, params }) => facade.approveCustomer(token, params.customerId),
    suspendCustomer: ({ token, params, body }) => facade.suspendCustomer(token, params.customerId, body.reason),
    deactivateCustomer: ({ token, params, body }) => facade.deactivateCustomer(token, params.customerId, body.reason),
    changeCustomerTier: ({ token, params, body }) => facade.changeCustomerTier(token, params.customerId, body.tier),
    grantCustomerPaymentTerms: ({ token, params, body }) =>
      facade.grantCustomerPaymentTerms(token, params.customerId, body),
    updateCustomerProfile: ({ token, body }) => facade.updateCustomerProfile(token, body),
    addCustomerNote: ({ token, params, body }) => facade.addCustomerNote(token, params.customerId, body.text),
    listStaffMembers: ({ token }) => facade.listStaffMembers(token),
    createStaffMember: ({ token, body }) => facade.createStaffMember(token, body),
    updateStaffRoles: ({ token, params, body }) => facade.updateStaffRoles(token, params.employeeId, body.roles),
    setStaffActive: ({ token, params, body }) => facade.setStaffActive(token, params.employeeId, body.active),
    resetStaffPassword: ({ token, body }) => facade.resetStaffPassword(token, body.email, body.newPassword),
    getStoreDeliverySettings: ({ token }) => facade.getStoreDeliverySettings(token),
    upsertPickupLocation: ({ token, body }) => facade.upsertPickupLocation(token, body),
    deletePickupLocation: ({ token, params }) => facade.deletePickupLocation(token, params.id),
    upsertCourierOption: ({ token, body }) => facade.upsertCourierOption(token, body),
    deleteCourierOption: ({ token, params }) => facade.deleteCourierOption(token, params.currency, params.id),
    upsertBankAccount: ({ token, params, body }) => facade.upsertBankAccount(token, params.currency, body),
    listProductionProfiles: ({ token }) => facade.listProductionProfiles(token),
    listOrderDesignSnapshots: ({ token, params }) => facade.listOrderDesignSnapshots(token, params.orderId),
    listOrderProductionOutputs: ({ token, params }) => facade.listOrderProductionOutputs(token, params.orderId),
    generateProductionPdf: ({ token, params, body }) =>
      facade.generateProductionPdf(token, params.orderId, body.snapshotId, body.profileId),
    downloadProductionFile: async ({ token, params }) =>
      Result.map(
        await facade.downloadProductionFile(token, params.outputId, params.role),
        ([file, { info, body }]) => ({
          contentType: info.contentType,
          size: info.size,
          headers: {
            'Content-Disposition': `attachment; filename="${file.fileName.replace(/[^A-Za-z0-9._-]/g, '_')}"`,
            'X-Content-Type-Options': 'nosniff',
            'Cache-Control': 'private, no-store',
          },
          body,
        }),
      ),
  }
}

/** Serves `/api/v1/admin`. `throttles.uploads` guards announcing files and receiving their parts. */
export function registerBackofficeRoutes(
  app: FastifyInstance,
  facade: BackofficeFacade,
  options: { readonly throttles?: { readonly uploads?: RateLimiter } } = {},
): void {
  registerApi(app, BackofficeApi, backofficeHandlers(facade), {
    ...options,
    message: BackofficeError.message,
    unauthenticated: BackofficeError.Unauthenticated(),
  })
}
