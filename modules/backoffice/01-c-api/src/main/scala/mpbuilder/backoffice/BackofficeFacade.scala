package mpbuilder.backoffice

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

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
  def loginStaff(email: EmailAddress, rawPassword: NonEmptyString): EitherT[IO, BackofficeError, StaffAuthResult]
  def validateStaffSession(token: SessionToken): EitherT[IO, BackofficeError, StaffAuthResult]
  def logoutStaff(token: SessionToken): IO[Unit]

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────
  def getDashboardSummary(token: SessionToken): EitherT[IO, BackofficeError, BackofficeDashboardSummary]

  // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────
  def listOrders(
      token: SessionToken,
      filter: OrderFilter = OrderFilter()
  ): EitherT[IO, BackofficeError, List[OrderView]]
  def getOrder(token: SessionToken, orderId: OrderId): EitherT[IO, BackofficeError, OrderView]
  def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): EitherT[IO, BackofficeError, OrderView]
  def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView]
  def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): EitherT[IO, BackofficeError, OrderView]
  def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString] = None
  ): EitherT[IO, BackofficeError, OrderView]
  def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): EitherT[IO, BackofficeError, OrderView]
  def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString] = None
  ): EitherT[IO, BackofficeError, OrderView]
  def editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): EitherT[IO, BackofficeError, OrderView]
  def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView]
  def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView]

  // ── 4. Artwork Review ──────────────────────────────────────────────────────
  def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[ArtworkSubmissionView]]
  def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean = false
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView]
  def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView]
  def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView]

  /** Stages an upload owned by the calling staff member (staff file limits) and says where to send its bytes. */
  def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): EitherT[IO, BackofficeError, UploadTicket]

  /** Receives `part` of one of the calling staff member's staged uploads (see `ArtworkService.receiveUpload`). */
  def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): EitherT[IO, BackofficeError, UploadProgress]

  /** Claims `payload.file`'s staged uploads (the caller's) as a corrected revision. */
  def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView]

  /** Claims `payload.file`'s staged uploads (the caller's) for an order line (a new revision when it has artwork). */
  def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView]
  def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView]

  // ── 4b. Manufacturing PDFs (Design Studio → Multi-RIP, Backoffice-Only) ────
  def listProductionProfiles(token: SessionToken): EitherT[IO, BackofficeError, List[ProductionProfile]]
  def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[DesignSnapshot]]
  def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[ProductionOutput]]
  def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): EitherT[IO, BackofficeError, ProductionOutput]
  def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): EitherT[IO, BackofficeError, (ProductionFile, BlobContent)]

  // ── 5. Catalog Management ──────────────────────────────────────────────────
  def getCatalog(token: SessionToken): EitherT[IO, BackofficeError, ProductCatalog]
  def getRuleset(token: SessionToken): EitherT[IO, BackofficeError, CompatibilityRuleset]
  def upsertCategory(token: SessionToken, category: ProductCategory): EitherT[IO, BackofficeError, ProductCatalog]
  def deleteCategory(token: SessionToken, id: CategoryId): EitherT[IO, BackofficeError, ProductCatalog]
  def upsertMaterial(token: SessionToken, material: Material): EitherT[IO, BackofficeError, ProductCatalog]
  def deleteMaterial(token: SessionToken, id: MaterialId): EitherT[IO, BackofficeError, ProductCatalog]
  def upsertFinish(token: SessionToken, finish: Finish): EitherT[IO, BackofficeError, ProductCatalog]
  def deleteFinish(token: SessionToken, id: FinishId): EitherT[IO, BackofficeError, ProductCatalog]
  def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): EitherT[IO, BackofficeError, ProductCatalog]
  def deletePrintingMethod(token: SessionToken, id: PrintingMethodId): EitherT[IO, BackofficeError, ProductCatalog]
  def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): EitherT[IO, BackofficeError, ProductCatalog]
  def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): EitherT[IO, BackofficeError, ProductCatalog]
  def upsertRule(token: SessionToken, rule: CompatibilityRule): EitherT[IO, BackofficeError, CompatibilityRuleset]
  def deleteRule(token: SessionToken, id: RuleId): EitherT[IO, BackofficeError, CompatibilityRuleset]

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────
  def listPricelists(token: SessionToken): EitherT[IO, BackofficeError, List[Pricelist]]
  def savePricelist(token: SessionToken, pricelist: Pricelist): EitherT[IO, BackofficeError, Pricelist]
  def listAgreements(token: SessionToken): EitherT[IO, BackofficeError, List[CustomerPriceAgreement]]
  def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): EitherT[IO, BackofficeError, CustomerPriceAgreement]
  def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): EitherT[IO, BackofficeError, Unit]
  def listPromoCodes(token: SessionToken): EitherT[IO, BackofficeError, List[PromoCode]]
  def savePromoCode(token: SessionToken, promo: PromoCode): EitherT[IO, BackofficeError, PromoCode]
  def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): EitherT[IO, BackofficeError, PromoCode]
  def deletePromoCode(token: SessionToken, id: DiscountCodeId): EitherT[IO, BackofficeError, Unit]
  def listCostSheets(token: SessionToken): EitherT[IO, BackofficeError, List[ProductionCostSheet]]
  def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): EitherT[IO, BackofficeError, ProductionCostSheet]
  def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): EitherT[IO, BackofficeError, MarginSimulationResult]

  // ── 7. Customer Management ─────────────────────────────────────────────────
  def listCustomers(
      token: SessionToken,
      filter: CustomerFilter = CustomerFilter()
  ): EitherT[IO, BackofficeError, List[CustomerView]]
  def getCustomerDetail(token: SessionToken, id: CustomerId): EitherT[IO, BackofficeError, CustomerDetailView]
  def registerCustomer(token: SessionToken, cmd: RegisterCustomerCmd): EitherT[IO, BackofficeError, CustomerView]
  def approveCustomer(token: SessionToken, id: CustomerId): EitherT[IO, BackofficeError, CustomerView]
  def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView]
  def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView]
  def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): EitherT[IO, BackofficeError, CustomerView]
  def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): EitherT[IO, BackofficeError, CustomerView]
  def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): EitherT[IO, BackofficeError, CustomerView]
  def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView]

  /** Looks a company up in the public business registry (ARES) by IČO or legal-entity DIČ — any staff role. */
  def lookupCompany(token: SessionToken, query: String): EitherT[IO, BackofficeError, RegisteredCompany]

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────
  def listStaffMembers(token: SessionToken): EitherT[IO, BackofficeError, List[StaffMemberView]]
  def createStaffMember(token: SessionToken, cmd: CreateStaffCmd): EitherT[IO, BackofficeError, StaffMemberView]
  def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): EitherT[IO, BackofficeError, StaffMemberView]
  def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): EitherT[IO, BackofficeError, StaffMemberView]
  def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): EitherT[IO, BackofficeError, Unit]

  def getStoreDeliverySettings(token: SessionToken): EitherT[IO, BackofficeError, StoreDeliverySettingsView]
  def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): EitherT[IO, BackofficeError, List[ShopPickupLocation]]
  def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): EitherT[IO, BackofficeError, List[ShopPickupLocation]]
  def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): EitherT[IO, BackofficeError, List[CourierServiceOption]]
  def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): EitherT[IO, BackofficeError, List[CourierServiceOption]]
  def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): EitherT[IO, BackofficeError, Map[Currency, BankAccountConfig]]
