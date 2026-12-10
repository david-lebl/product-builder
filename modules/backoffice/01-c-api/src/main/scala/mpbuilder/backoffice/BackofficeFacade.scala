package mpbuilder.backoffice

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import kyo.*

/** Role-based Backoffice / Admin BFF orchestrating all bounded contexts via public APIs only.
  *
  * Every operation (except `loginStaff`) validates the `SessionToken` via `IdentityService`,
  * verifies the caller is a `Principal.Employee`, and enforces role permissions:
  *   - Any staff role (`Operator`, `Prepress`, `Manager`, `Admin`): read views, notes, artwork review
  *   - Intake staff (`Operator`, `Manager`, `Admin`): order acceptance, hold/resume, manual stage progression, payment confirmation, cancellation
  *   - `Manager` | `Admin`: catalog CRUD, pricing/agreements/promo/cost-sheet CRUD, customer management, store delivery/bank settings
  *   - `Admin`: staff directory & role administration
  */
trait BackofficeFacade:

  // ── 1. Staff Authentication ────────────────────────────────────────────────
  def loginStaff(email: EmailAddress, rawPassword: NonEmptyString): StaffAuthResult < (Async & Abort[BackofficeError])
  def validateStaffSession(token: SessionToken): StaffAuthResult < (Async & Abort[BackofficeError])
  def logoutStaff(token: SessionToken): Unit < Async

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────
  def getDashboardSummary(token: SessionToken): BackofficeDashboardSummary < (Async & Abort[BackofficeError])

  // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────
  def listOrders(
      token: SessionToken,
      filter: OrderFilter = OrderFilter()
  ): List[OrderView] < (Async & Abort[BackofficeError])
  def getOrder(token: SessionToken, orderId: OrderId): OrderView < (Async & Abort[BackofficeError])
  def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): OrderView < (Async & Abort[BackofficeError])
  def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): OrderView < (Async & Abort[BackofficeError])
  def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): OrderView < (Async & Abort[BackofficeError])
  def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString] = None
  ): OrderView < (Async & Abort[BackofficeError])
  def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): OrderView < (Async & Abort[BackofficeError])
  def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString] = None
  ): OrderView < (Async & Abort[BackofficeError])
  def editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): OrderView < (Async & Abort[BackofficeError])
  def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): OrderView < (Async & Abort[BackofficeError])
  def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): OrderView < (Async & Abort[BackofficeError])

  // ── 4. Artwork Review ──────────────────────────────────────────────────────
  def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): List[ArtworkSubmissionView] < (Async & Abort[BackofficeError])
  def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean = false
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError])
  def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError])
  def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError])

  /** Stages an upload owned by the calling staff member (staff file limits) and says where to send its bytes. */
  def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): UploadTicket < (Async & Abort[BackofficeError])

  /** Receives `part` of one of the calling staff member's staged uploads (see `ArtworkService.receiveUpload`). */
  def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): UploadProgress < (Async & Abort[BackofficeError])

  /** Claims `payload.file`'s staged uploads (the caller's) as a corrected revision. */
  def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError])

  /** Claims `payload.file`'s staged uploads (the caller's) for an order line (a new revision when it has artwork). */
  def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError])
  def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError])

  // ── 4b. Manufacturing PDFs (Design Studio → Multi-RIP, Backoffice-Only) ────
  def listProductionProfiles(token: SessionToken): List[ProductionProfile] < (Async & Abort[BackofficeError])
  def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): List[DesignSnapshot] < (Async & Abort[BackofficeError])
  def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): List[ProductionOutput] < (Async & Abort[BackofficeError])
  def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): ProductionOutput < (Async & Abort[BackofficeError])
  def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): (ProductionFile, BlobContent) < (Async & Abort[BackofficeError])

  // ── 5. Catalog Management ──────────────────────────────────────────────────
  def getCatalog(token: SessionToken): ProductCatalog < (Async & Abort[BackofficeError])
  def getRuleset(token: SessionToken): CompatibilityRuleset < (Async & Abort[BackofficeError])
  def upsertCategory(token: SessionToken, category: ProductCategory): ProductCatalog < (Async & Abort[BackofficeError])
  def deleteCategory(token: SessionToken, id: CategoryId): ProductCatalog < (Async & Abort[BackofficeError])
  def upsertMaterial(token: SessionToken, material: Material): ProductCatalog < (Async & Abort[BackofficeError])
  def deleteMaterial(token: SessionToken, id: MaterialId): ProductCatalog < (Async & Abort[BackofficeError])
  def upsertFinish(token: SessionToken, finish: Finish): ProductCatalog < (Async & Abort[BackofficeError])
  def deleteFinish(token: SessionToken, id: FinishId): ProductCatalog < (Async & Abort[BackofficeError])
  def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): ProductCatalog < (Async & Abort[BackofficeError])
  def deletePrintingMethod(token: SessionToken, id: PrintingMethodId): ProductCatalog < (Async & Abort[BackofficeError])
  def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): ProductCatalog < (Async & Abort[BackofficeError])
  def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): ProductCatalog < (Async & Abort[BackofficeError])
  def upsertRule(token: SessionToken, rule: CompatibilityRule): CompatibilityRuleset < (Async & Abort[BackofficeError])
  def deleteRule(token: SessionToken, id: RuleId): CompatibilityRuleset < (Async & Abort[BackofficeError])

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────
  def listPricelists(token: SessionToken): List[Pricelist] < (Async & Abort[BackofficeError])
  def savePricelist(token: SessionToken, pricelist: Pricelist): Pricelist < (Async & Abort[BackofficeError])
  def listAgreements(token: SessionToken): List[CustomerPriceAgreement] < (Async & Abort[BackofficeError])
  def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): CustomerPriceAgreement < (Async & Abort[BackofficeError])
  def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): Unit < (Async & Abort[BackofficeError])
  def listPromoCodes(token: SessionToken): List[PromoCode] < (Async & Abort[BackofficeError])
  def savePromoCode(token: SessionToken, promo: PromoCode): PromoCode < (Async & Abort[BackofficeError])
  def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): PromoCode < (Async & Abort[BackofficeError])
  def deletePromoCode(token: SessionToken, id: DiscountCodeId): Unit < (Async & Abort[BackofficeError])
  def listCostSheets(token: SessionToken): List[ProductionCostSheet] < (Async & Abort[BackofficeError])
  def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): ProductionCostSheet < (Async & Abort[BackofficeError])
  def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): MarginSimulationResult < (Async & Abort[BackofficeError])

  // ── 7. Customer Management ─────────────────────────────────────────────────
  def listCustomers(
      token: SessionToken,
      filter: CustomerFilter = CustomerFilter()
  ): List[CustomerView] < (Async & Abort[BackofficeError])
  def getCustomerDetail(token: SessionToken, id: CustomerId): CustomerDetailView < (Async & Abort[BackofficeError])
  def registerCustomer(token: SessionToken, cmd: RegisterCustomerCmd): CustomerView < (Async & Abort[BackofficeError])
  def approveCustomer(token: SessionToken, id: CustomerId): CustomerView < (Async & Abort[BackofficeError])
  def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): CustomerView < (Async & Abort[BackofficeError])
  def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): CustomerView < (Async & Abort[BackofficeError])
  def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): CustomerView < (Async & Abort[BackofficeError])
  def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): CustomerView < (Async & Abort[BackofficeError])
  def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): CustomerView < (Async & Abort[BackofficeError])
  def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): CustomerView < (Async & Abort[BackofficeError])

  /** Looks a company up in the public business registry (ARES) by IČO or legal-entity DIČ — any staff role. */
  def lookupCompany(token: SessionToken, query: String): RegisteredCompany < (Async & Abort[BackofficeError])

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────
  def listStaffMembers(token: SessionToken): List[StaffMemberView] < (Async & Abort[BackofficeError])
  def createStaffMember(token: SessionToken, cmd: CreateStaffCmd): StaffMemberView < (Async & Abort[BackofficeError])
  def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): StaffMemberView < (Async & Abort[BackofficeError])
  def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): StaffMemberView < (Async & Abort[BackofficeError])
  def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): Unit < (Async & Abort[BackofficeError])

  def getStoreDeliverySettings(token: SessionToken): StoreDeliverySettingsView < (Async & Abort[BackofficeError])
  def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): List[ShopPickupLocation] < (Async & Abort[BackofficeError])
  def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): List[ShopPickupLocation] < (Async & Abort[BackofficeError])
  def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): List[CourierServiceOption] < (Async & Abort[BackofficeError])
  def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): List[CourierServiceOption] < (Async & Abort[BackofficeError])
  def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): Map[Currency, BankAccountConfig] < (Async & Abort[BackofficeError])
