package mpbuilder.backoffice

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import zio.*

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
  def loginStaff(email: EmailAddress, rawPassword: NonEmptyString): IO[BackofficeError, StaffAuthResult]
  def validateStaffSession(token: SessionToken): IO[BackofficeError, StaffAuthResult]
  def logoutStaff(token: SessionToken): UIO[Unit]

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────
  def getDashboardSummary(token: SessionToken): IO[BackofficeError, BackofficeDashboardSummary]

  // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────
  def listOrders(
      token: SessionToken,
      filter: OrderFilter = OrderFilter()
  ): IO[BackofficeError, List[OrderView]]
  def getOrder(token: SessionToken, orderId: OrderId): IO[BackofficeError, OrderView]
  def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): IO[BackofficeError, OrderView]
  def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): IO[BackofficeError, OrderView]
  def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): IO[BackofficeError, OrderView]
  def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString] = None
  ): IO[BackofficeError, OrderView]
  def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): IO[BackofficeError, OrderView]
  def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString] = None
  ): IO[BackofficeError, OrderView]
  def editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): IO[BackofficeError, OrderView]
  def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): IO[BackofficeError, OrderView]
  def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): IO[BackofficeError, OrderView]

  // ── 4. Artwork Review ──────────────────────────────────────────────────────
  def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[ArtworkSubmissionView]]
  def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean = false
  ): IO[BackofficeError, ArtworkSubmissionView]
  def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): IO[BackofficeError, ArtworkSubmissionView]
  def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): IO[BackofficeError, ArtworkSubmissionView]

  /** Stages an upload owned by the calling staff member (staff file limits) and says where to send its bytes. */
  def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): IO[BackofficeError, UploadTicket]

  /** Receives `part` of one of the calling staff member's staged uploads (see `ArtworkService.receiveUpload`). */
  def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): IO[BackofficeError, UploadProgress]

  /** Claims `payload.file`'s staged uploads (the caller's) as a corrected revision. */
  def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): IO[BackofficeError, ArtworkSubmissionView]

  /** Claims `payload.file`'s staged uploads (the caller's) for an order line (a new revision when it has artwork). */
  def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): IO[BackofficeError, ArtworkSubmissionView]
  def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): IO[BackofficeError, ArtworkSubmissionView]

  // ── 4b. Manufacturing PDFs (Design Studio → Multi-RIP, Backoffice-Only) ────
  def listProductionProfiles(token: SessionToken): IO[BackofficeError, List[ProductionProfile]]
  def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[DesignSnapshot]]
  def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[ProductionOutput]]
  def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): IO[BackofficeError, ProductionOutput]
  def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): IO[BackofficeError, (ProductionFile, BlobContent)]

  // ── 5. Catalog Management ──────────────────────────────────────────────────
  def getCatalog(token: SessionToken): IO[BackofficeError, ProductCatalog]
  def getRuleset(token: SessionToken): IO[BackofficeError, CompatibilityRuleset]
  def upsertCategory(token: SessionToken, category: ProductCategory): IO[BackofficeError, ProductCatalog]
  def deleteCategory(token: SessionToken, id: CategoryId): IO[BackofficeError, ProductCatalog]
  def upsertMaterial(token: SessionToken, material: Material): IO[BackofficeError, ProductCatalog]
  def deleteMaterial(token: SessionToken, id: MaterialId): IO[BackofficeError, ProductCatalog]
  def upsertFinish(token: SessionToken, finish: Finish): IO[BackofficeError, ProductCatalog]
  def deleteFinish(token: SessionToken, id: FinishId): IO[BackofficeError, ProductCatalog]
  def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): IO[BackofficeError, ProductCatalog]
  def deletePrintingMethod(token: SessionToken, id: PrintingMethodId): IO[BackofficeError, ProductCatalog]
  def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): IO[BackofficeError, ProductCatalog]
  def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): IO[BackofficeError, ProductCatalog]
  def upsertRule(token: SessionToken, rule: CompatibilityRule): IO[BackofficeError, CompatibilityRuleset]
  def deleteRule(token: SessionToken, id: RuleId): IO[BackofficeError, CompatibilityRuleset]

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────
  def listPricelists(token: SessionToken): IO[BackofficeError, List[Pricelist]]
  def savePricelist(token: SessionToken, pricelist: Pricelist): IO[BackofficeError, Pricelist]
  def listAgreements(token: SessionToken): IO[BackofficeError, List[CustomerPriceAgreement]]
  def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): IO[BackofficeError, CustomerPriceAgreement]
  def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): IO[BackofficeError, Unit]
  def listPromoCodes(token: SessionToken): IO[BackofficeError, List[PromoCode]]
  def savePromoCode(token: SessionToken, promo: PromoCode): IO[BackofficeError, PromoCode]
  def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): IO[BackofficeError, PromoCode]
  def deletePromoCode(token: SessionToken, id: DiscountCodeId): IO[BackofficeError, Unit]
  def listCostSheets(token: SessionToken): IO[BackofficeError, List[ProductionCostSheet]]
  def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): IO[BackofficeError, ProductionCostSheet]
  def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): IO[BackofficeError, MarginSimulationResult]

  // ── 7. Customer Management ─────────────────────────────────────────────────
  def listCustomers(
      token: SessionToken,
      filter: CustomerFilter = CustomerFilter()
  ): IO[BackofficeError, List[CustomerView]]
  def getCustomerDetail(token: SessionToken, id: CustomerId): IO[BackofficeError, CustomerDetailView]
  def registerCustomer(token: SessionToken, cmd: RegisterCustomerCmd): IO[BackofficeError, CustomerView]
  def approveCustomer(token: SessionToken, id: CustomerId): IO[BackofficeError, CustomerView]
  def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): IO[BackofficeError, CustomerView]
  def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): IO[BackofficeError, CustomerView]
  def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): IO[BackofficeError, CustomerView]
  def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): IO[BackofficeError, CustomerView]
  def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): IO[BackofficeError, CustomerView]
  def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): IO[BackofficeError, CustomerView]

  /** Looks a company up in the public business registry (ARES) by IČO or legal-entity DIČ — any staff role. */
  def lookupCompany(token: SessionToken, query: String): IO[BackofficeError, RegisteredCompany]

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────
  def listStaffMembers(token: SessionToken): IO[BackofficeError, List[StaffMemberView]]
  def createStaffMember(token: SessionToken, cmd: CreateStaffCmd): IO[BackofficeError, StaffMemberView]
  def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): IO[BackofficeError, StaffMemberView]
  def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): IO[BackofficeError, StaffMemberView]
  def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): IO[BackofficeError, Unit]

  def getStoreDeliverySettings(token: SessionToken): IO[BackofficeError, StoreDeliverySettingsView]
  def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): IO[BackofficeError, List[ShopPickupLocation]]
  def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): IO[BackofficeError, List[ShopPickupLocation]]
  def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): IO[BackofficeError, List[CourierServiceOption]]
  def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): IO[BackofficeError, List[CourierServiceOption]]
  def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): IO[BackofficeError, Map[Currency, BankAccountConfig]]
