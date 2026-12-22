import type {
  ArtworkSubmissionView,
  PartNumber,
  UploadId,
  UploadProgress,
  UploadPurpose,
  UploadTicket,
} from '@mpb/artwork-core'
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
  CustomerFilter,
  CustomerView,
  PaymentTerms,
  RegisterCustomerCmd,
  RegisteredCompany,
  UpdateCustomerProfileCmd,
} from '@mpb/customers-core'
import type {
  DesignSnapshot,
  ProductionFile,
  ProductionFileRole,
  ProductionOutput,
  ProductionOutputId,
  ProductionProfile,
  ProductionProfileId,
} from '@mpb/design-core'
import type { CreateStaffCmd, EmployeeRole, SessionToken, StaffMemberView } from '@mpb/identity-core'
import type {
  BankAccountConfig,
  BankAccounts,
  CourierServiceOption,
  DeliveryOptionId,
  EditOrderLineCmd,
  OrderFilter,
  OrderStatus,
  OrderView,
  PaymentStatus,
  ShopPickupLocation,
} from '@mpb/ordering-core'
import type {
  AgreementTarget,
  CustomerPriceAgreement,
  Pricelist,
  ProductionCostSheet,
  PromoCode,
} from '@mpb/pricing-core'
import type {
  ArtworkId,
  AsyncResult,
  BlobContent,
  ByteSize,
  ByteStream,
  CategoryId,
  ComponentKey,
  Currency,
  CustomerId,
  CustomerTier,
  DesignSnapshotId,
  DiscountCodeId,
  EmailAddress,
  EmployeeId,
  FinishId,
  MaterialId,
  NonEmptyString,
  OrderId,
  PrintingMethodId,
} from '@mpb/shared'
import type { BackofficeError } from './errors.ts'
import type {
  BackofficeDashboardSummary,
  CustomerDetailView,
  MarginSimulationCmd,
  MarginSimulationResult,
  StaffArtworkUploadPayload,
  StaffAuthResult,
  StoreDeliverySettingsView,
} from './models.ts'

type Answer<A> = AsyncResult<A, BackofficeError>

/** Role-based backoffice BFF over the public services of the bounded contexts.
 *
 * Every operation except `loginStaff` validates the session token, checks that the caller is an employee and enforces
 * role permissions:
 *   - any staff role: read views, notes, artwork review
 *   - intake staff (`Operator`, `Manager`, `Admin`): acceptance, hold/resume, stage progression, payments, cancellation
 *   - `Manager` | `Admin`: catalog, pricing, agreements, promo codes, cost sheets, customers, delivery/bank settings
 *   - `Admin`: staff directory & roles
 */
export type BackofficeFacade = {
  // ── Staff authentication ───────────────────────────────────────────────────
  loginStaff(email: EmailAddress, rawPassword: NonEmptyString): Answer<StaffAuthResult>
  validateStaffSession(token: SessionToken): Answer<StaffAuthResult>
  logoutStaff(token: SessionToken): Promise<void>

  getDashboardSummary(token: SessionToken): Answer<BackofficeDashboardSummary>

  // ── Order intake & manual lifecycle ────────────────────────────────────────
  listOrders(token: SessionToken, filter?: Partial<OrderFilter>): Answer<OrderView[]>
  getOrder(token: SessionToken, orderId: OrderId): Answer<OrderView>
  acceptOrder(token: SessionToken, orderId: OrderId, note?: NonEmptyString): Answer<OrderView>
  putOrderOnHold(token: SessionToken, orderId: OrderId, reason: NonEmptyString): Answer<OrderView>
  resumeOrderFromHold(token: SessionToken, orderId: OrderId, note?: NonEmptyString): Answer<OrderView>
  advanceOrderStage(
    token: SessionToken,
    orderId: OrderId,
    target: OrderStatus,
    note?: NonEmptyString,
  ): Answer<OrderView>
  confirmOrderPayment(token: SessionToken, orderId: OrderId, note?: NonEmptyString): Answer<OrderView>
  markOrderPaymentStatus(
    token: SessionToken,
    orderId: OrderId,
    status: PaymentStatus,
    note?: NonEmptyString,
  ): Answer<OrderView>
  editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): Answer<OrderView>
  cancelOrder(token: SessionToken, orderId: OrderId, reason: NonEmptyString): Answer<OrderView>
  addOrderInternalNote(token: SessionToken, orderId: OrderId, text: NonEmptyString): Answer<OrderView>

  // ── Artwork review ─────────────────────────────────────────────────────────
  listOrderArtwork(token: SessionToken, orderId: OrderId): Answer<ArtworkSubmissionView[]>
  approveArtwork(token: SessionToken, artworkId: ArtworkId, overrideFailures?: boolean): Answer<ArtworkSubmissionView>
  requestArtworkChanges(token: SessionToken, artworkId: ArtworkId, notes: NonEmptyString): Answer<ArtworkSubmissionView>
  rejectArtwork(token: SessionToken, artworkId: ArtworkId, reason: NonEmptyString): Answer<ArtworkSubmissionView>
  /** Stages an upload owned by the calling staff member (staff file limits) and says where to send its bytes. */
  beginUpload(
    token: SessionToken,
    purpose: UploadPurpose,
    fileName: NonEmptyString,
    size: ByteSize,
  ): Answer<UploadTicket>
  /** Receives `part` of one of the calling staff member's staged uploads (see `ArtworkService.receiveUpload`). */
  receiveUpload(token: SessionToken, uploadId: UploadId, part: PartNumber, body: ByteStream): Answer<UploadProgress>
  /** Claims `payload.file`'s staged uploads (the caller's) as a corrected revision. */
  uploadStaffArtworkRevision(
    token: SessionToken,
    orderId: OrderId,
    artworkId: ArtworkId,
    payload: StaffArtworkUploadPayload,
  ): Answer<ArtworkSubmissionView>
  /** Claims `payload.file`'s staged uploads (the caller's) for an order line (a new revision when it has artwork). */
  uploadStaffOrderLineArtwork(
    token: SessionToken,
    orderId: OrderId,
    lineIndex: number,
    componentKey: ComponentKey,
    payload: StaffArtworkUploadPayload,
  ): Answer<ArtworkSubmissionView>
  rerunArtworkPreflight(token: SessionToken, orderId: OrderId, artworkId: ArtworkId): Answer<ArtworkSubmissionView>

  // ── Manufacturing PDFs (Design Studio → multi-RIP, backoffice only) ────────
  listProductionProfiles(token: SessionToken): Answer<ProductionProfile[]>
  listOrderDesignSnapshots(token: SessionToken, orderId: OrderId): Answer<DesignSnapshot[]>
  listOrderProductionOutputs(token: SessionToken, orderId: OrderId): Answer<ProductionOutput[]>
  generateProductionPdf(
    token: SessionToken,
    orderId: OrderId,
    snapshotId: DesignSnapshotId,
    profileId: ProductionProfileId,
  ): Answer<ProductionOutput>
  downloadProductionFile(
    token: SessionToken,
    outputId: ProductionOutputId,
    role: ProductionFileRole,
  ): Answer<[ProductionFile, BlobContent]>

  // ── Catalog management (edits return the new catalog / ruleset) ────────────
  getCatalog(token: SessionToken): Answer<ProductCatalog>
  getRuleset(token: SessionToken): Answer<CompatibilityRuleset>
  upsertCategory(token: SessionToken, category: ProductCategory): Answer<ProductCatalog>
  deleteCategory(token: SessionToken, id: CategoryId): Answer<ProductCatalog>
  upsertMaterial(token: SessionToken, material: Material): Answer<ProductCatalog>
  deleteMaterial(token: SessionToken, id: MaterialId): Answer<ProductCatalog>
  upsertFinish(token: SessionToken, finish: Finish): Answer<ProductCatalog>
  deleteFinish(token: SessionToken, id: FinishId): Answer<ProductCatalog>
  upsertPrintingMethod(token: SessionToken, method: PrintingMethod): Answer<ProductCatalog>
  deletePrintingMethod(token: SessionToken, id: PrintingMethodId): Answer<ProductCatalog>
  upsertShowcaseListing(token: SessionToken, listing: ShowcaseListing): Answer<ProductCatalog>
  deleteShowcaseListing(token: SessionToken, categoryId: CategoryId): Answer<ProductCatalog>
  upsertRule(token: SessionToken, rule: CompatibilityRule): Answer<CompatibilityRuleset>
  deleteRule(token: SessionToken, id: RuleId): Answer<CompatibilityRuleset>

  // ── Pricing, agreements, promos & margin simulation ────────────────────────
  listPricelists(token: SessionToken): Answer<Pricelist[]>
  savePricelist(token: SessionToken, pricelist: Pricelist): Answer<Pricelist>
  listAgreements(token: SessionToken): Answer<CustomerPriceAgreement[]>
  saveAgreement(token: SessionToken, agreement: CustomerPriceAgreement): Answer<CustomerPriceAgreement>
  deleteAgreement(token: SessionToken, target: AgreementTarget, currency: Currency): Answer<void>
  listPromoCodes(token: SessionToken): Answer<PromoCode[]>
  savePromoCode(token: SessionToken, promo: PromoCode): Answer<PromoCode>
  setPromoCodeActive(token: SessionToken, id: DiscountCodeId, active: boolean): Answer<PromoCode>
  deletePromoCode(token: SessionToken, id: DiscountCodeId): Answer<void>
  listCostSheets(token: SessionToken): Answer<ProductionCostSheet[]>
  saveCostSheet(token: SessionToken, sheet: ProductionCostSheet): Answer<ProductionCostSheet>
  simulateMargin(token: SessionToken, cmd: MarginSimulationCmd): Answer<MarginSimulationResult>

  // ── Customer management ────────────────────────────────────────────────────
  listCustomers(token: SessionToken, filter?: CustomerFilter): Answer<CustomerView[]>
  getCustomerDetail(token: SessionToken, id: CustomerId): Answer<CustomerDetailView>
  registerCustomer(token: SessionToken, cmd: RegisterCustomerCmd): Answer<CustomerView>
  approveCustomer(token: SessionToken, id: CustomerId): Answer<CustomerView>
  suspendCustomer(token: SessionToken, id: CustomerId, reason: NonEmptyString): Answer<CustomerView>
  deactivateCustomer(token: SessionToken, id: CustomerId, reason: NonEmptyString): Answer<CustomerView>
  changeCustomerTier(token: SessionToken, id: CustomerId, tier: CustomerTier): Answer<CustomerView>
  grantCustomerPaymentTerms(token: SessionToken, id: CustomerId, terms: PaymentTerms): Answer<CustomerView>
  updateCustomerProfile(token: SessionToken, cmd: UpdateCustomerProfileCmd): Answer<CustomerView>
  addCustomerNote(token: SessionToken, id: CustomerId, text: NonEmptyString): Answer<CustomerView>
  /** Looks a company up in the public business registry (ARES) by IČO or legal-entity DIČ — any staff role. */
  lookupCompany(token: SessionToken, query: string): Answer<RegisteredCompany>

  // ── Staff directory & store delivery / bank settings ───────────────────────
  listStaffMembers(token: SessionToken): Answer<StaffMemberView[]>
  createStaffMember(token: SessionToken, cmd: CreateStaffCmd): Answer<StaffMemberView>
  updateStaffRoles(token: SessionToken, employeeId: EmployeeId, roles: readonly EmployeeRole[]): Answer<StaffMemberView>
  setStaffActive(token: SessionToken, employeeId: EmployeeId, isActive: boolean): Answer<StaffMemberView>
  resetStaffPassword(token: SessionToken, email: EmailAddress, newRawPassword: NonEmptyString): Answer<void>

  getStoreDeliverySettings(token: SessionToken): Answer<StoreDeliverySettingsView>
  upsertPickupLocation(token: SessionToken, loc: ShopPickupLocation): Answer<ShopPickupLocation[]>
  deletePickupLocation(token: SessionToken, id: DeliveryOptionId): Answer<ShopPickupLocation[]>
  upsertCourierOption(token: SessionToken, opt: CourierServiceOption): Answer<CourierServiceOption[]>
  deleteCourierOption(token: SessionToken, currency: Currency, id: DeliveryOptionId): Answer<CourierServiceOption[]>
  upsertBankAccount(token: SessionToken, currency: Currency, account: BankAccountConfig): Answer<BankAccounts>
}
