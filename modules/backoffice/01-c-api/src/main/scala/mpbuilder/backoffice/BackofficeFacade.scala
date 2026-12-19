package mpbuilder.backoffice

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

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
  def loginStaff(email: EmailAddress, rawPassword: NonEmptyString): Either[BackofficeError, StaffAuthResult]
  def validateStaffSession(token: SessionToken): Either[BackofficeError, StaffAuthResult]
  def logoutStaff(token: SessionToken): Unit

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────
  def getDashboardSummary(token: SessionToken): Either[BackofficeError, BackofficeDashboardSummary]

  // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────
  def listOrders(
      token: SessionToken,
      filter: OrderFilter = OrderFilter()
  ): Either[BackofficeError, List[OrderView]]
  def getOrder(token: SessionToken, orderId: OrderId): Either[BackofficeError, OrderView]
  def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): Either[BackofficeError, OrderView]
  def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): Either[BackofficeError, OrderView]
  def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): Either[BackofficeError, OrderView]
  def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString] = None
  ): Either[BackofficeError, OrderView]
  def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): Either[BackofficeError, OrderView]
  def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString] = None
  ): Either[BackofficeError, OrderView]
  def editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): Either[BackofficeError, OrderView]
  def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): Either[BackofficeError, OrderView]
  def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): Either[BackofficeError, OrderView]

  // ── 4. Artwork Review ──────────────────────────────────────────────────────
  def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): Either[BackofficeError, List[ArtworkSubmissionView]]
  def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean = false
  ): Either[BackofficeError, ArtworkSubmissionView]
  def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): Either[BackofficeError, ArtworkSubmissionView]
  def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): Either[BackofficeError, ArtworkSubmissionView]

  /** Stages an upload owned by the calling staff member (staff file limits) and says where to send its bytes. */
  def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): Either[BackofficeError, UploadTicket]

  /** Receives `part` of one of the calling staff member's staged uploads (see `ArtworkService.receiveUpload`). */
  def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): Either[BackofficeError, UploadProgress]

  /** Claims `payload.file`'s staged uploads (the caller's) as a corrected revision. */
  def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): Either[BackofficeError, ArtworkSubmissionView]

  /** Claims `payload.file`'s staged uploads (the caller's) for an order line (a new revision when it has artwork). */
  def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): Either[BackofficeError, ArtworkSubmissionView]
  def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): Either[BackofficeError, ArtworkSubmissionView]

  // ── 4b. Manufacturing PDFs (Design Studio → Multi-RIP, Backoffice-Only) ────
  def listProductionProfiles(token: SessionToken): Either[BackofficeError, List[ProductionProfile]]
  def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): Either[BackofficeError, List[DesignSnapshot]]
  def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): Either[BackofficeError, List[ProductionOutput]]
  def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): Either[BackofficeError, ProductionOutput]
  def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): Either[BackofficeError, (ProductionFile, BlobContent)]

  // ── 5. Catalog Management ──────────────────────────────────────────────────
  def getCatalog(token: SessionToken): Either[BackofficeError, ProductCatalog]
  def getRuleset(token: SessionToken): Either[BackofficeError, CompatibilityRuleset]
  def upsertCategory(token: SessionToken, category: ProductCategory): Either[BackofficeError, ProductCatalog]
  def deleteCategory(token: SessionToken, id: CategoryId): Either[BackofficeError, ProductCatalog]
  def upsertMaterial(token: SessionToken, material: Material): Either[BackofficeError, ProductCatalog]
  def deleteMaterial(token: SessionToken, id: MaterialId): Either[BackofficeError, ProductCatalog]
  def upsertFinish(token: SessionToken, finish: Finish): Either[BackofficeError, ProductCatalog]
  def deleteFinish(token: SessionToken, id: FinishId): Either[BackofficeError, ProductCatalog]
  def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): Either[BackofficeError, ProductCatalog]
  def deletePrintingMethod(token: SessionToken, id: PrintingMethodId): Either[BackofficeError, ProductCatalog]
  def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): Either[BackofficeError, ProductCatalog]
  def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): Either[BackofficeError, ProductCatalog]
  def upsertRule(token: SessionToken, rule: CompatibilityRule): Either[BackofficeError, CompatibilityRuleset]
  def deleteRule(token: SessionToken, id: RuleId): Either[BackofficeError, CompatibilityRuleset]

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────
  def listPricelists(token: SessionToken): Either[BackofficeError, List[Pricelist]]
  def savePricelist(token: SessionToken, pricelist: Pricelist): Either[BackofficeError, Pricelist]
  def listAgreements(token: SessionToken): Either[BackofficeError, List[CustomerPriceAgreement]]
  def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): Either[BackofficeError, CustomerPriceAgreement]
  def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): Either[BackofficeError, Unit]
  def listPromoCodes(token: SessionToken): Either[BackofficeError, List[PromoCode]]
  def savePromoCode(token: SessionToken, promo: PromoCode): Either[BackofficeError, PromoCode]
  def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): Either[BackofficeError, PromoCode]
  def deletePromoCode(token: SessionToken, id: DiscountCodeId): Either[BackofficeError, Unit]
  def listCostSheets(token: SessionToken): Either[BackofficeError, List[ProductionCostSheet]]
  def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): Either[BackofficeError, ProductionCostSheet]
  def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): Either[BackofficeError, MarginSimulationResult]

  // ── 7. Customer Management ─────────────────────────────────────────────────
  def listCustomers(
      token: SessionToken,
      filter: CustomerFilter = CustomerFilter()
  ): Either[BackofficeError, List[CustomerView]]
  def getCustomerDetail(token: SessionToken, id: CustomerId): Either[BackofficeError, CustomerDetailView]
  def registerCustomer(token: SessionToken, cmd: RegisterCustomerCmd): Either[BackofficeError, CustomerView]
  def approveCustomer(token: SessionToken, id: CustomerId): Either[BackofficeError, CustomerView]
  def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): Either[BackofficeError, CustomerView]
  def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): Either[BackofficeError, CustomerView]
  def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): Either[BackofficeError, CustomerView]
  def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): Either[BackofficeError, CustomerView]
  def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): Either[BackofficeError, CustomerView]
  def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): Either[BackofficeError, CustomerView]

  /** Looks a company up in the public business registry (ARES) by IČO or legal-entity DIČ — any staff role. */
  def lookupCompany(token: SessionToken, query: String): Either[BackofficeError, RegisteredCompany]

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────
  def listStaffMembers(token: SessionToken): Either[BackofficeError, List[StaffMemberView]]
  def createStaffMember(token: SessionToken, cmd: CreateStaffCmd): Either[BackofficeError, StaffMemberView]
  def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): Either[BackofficeError, StaffMemberView]
  def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): Either[BackofficeError, StaffMemberView]
  def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): Either[BackofficeError, Unit]

  def getStoreDeliverySettings(token: SessionToken): Either[BackofficeError, StoreDeliverySettingsView]
  def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): Either[BackofficeError, List[ShopPickupLocation]]
  def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): Either[BackofficeError, List[ShopPickupLocation]]
  def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): Either[BackofficeError, List[CourierServiceOption]]
  def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): Either[BackofficeError, List[CourierServiceOption]]
  def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): Either[BackofficeError, Map[Currency, BankAccountConfig]]
