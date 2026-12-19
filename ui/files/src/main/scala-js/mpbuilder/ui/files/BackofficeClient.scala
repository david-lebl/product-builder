package mpbuilder.ui.files

import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

import scala.concurrent.Future
import scala.util.Try

/** Asynchronous (Scala.js) mirror of [[BackofficeFacade]].
  *
  * Every method preserves the exact name, parameter names, types, and default arguments of [[BackofficeFacade]],
  * returning `Future[A]` (for infallible operations) or `Future[Either[BackofficeError, A]]`.
  */
trait BackofficeClient:

  // ── 1. Staff Authentication ────────────────────────────────────────────────
  def loginStaff(email: EmailAddress, rawPassword: NonEmptyString): Future[Either[BackofficeError, StaffAuthResult]]
  def validateStaffSession(token: SessionToken): Future[Either[BackofficeError, StaffAuthResult]]
  def logoutStaff(token: SessionToken): Future[Unit]

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────
  def getDashboardSummary(token: SessionToken): Future[Either[BackofficeError, BackofficeDashboardSummary]]

  // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────
  def listOrders(
      token: SessionToken,
      filter: OrderFilter = OrderFilter()
  ): Future[Either[BackofficeError, List[OrderView]]]
  def getOrder(token: SessionToken, orderId: OrderId): Future[Either[BackofficeError, OrderView]]
  def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): Future[Either[BackofficeError, OrderView]]
  def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): Future[Either[BackofficeError, OrderView]]
  def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): Future[Either[BackofficeError, OrderView]]
  def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString] = None
  ): Future[Either[BackofficeError, OrderView]]
  def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString] = None
  ): Future[Either[BackofficeError, OrderView]]
  def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString] = None
  ): Future[Either[BackofficeError, OrderView]]
  def editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): Future[Either[BackofficeError, OrderView]]
  def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): Future[Either[BackofficeError, OrderView]]
  def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): Future[Either[BackofficeError, OrderView]]

  // ── 4. Artwork Review ──────────────────────────────────────────────────────
  def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): Future[Either[BackofficeError, List[ArtworkSubmissionView]]]
  def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean = false
  ): Future[Either[BackofficeError, ArtworkSubmissionView]]
  def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): Future[Either[BackofficeError, ArtworkSubmissionView]]
  def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): Future[Either[BackofficeError, ArtworkSubmissionView]]

  def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): Future[Either[BackofficeError, UploadTicket]]

  def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): Future[Either[BackofficeError, UploadProgress]]

  def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): Future[Either[BackofficeError, ArtworkSubmissionView]]

  def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): Future[Either[BackofficeError, ArtworkSubmissionView]]
  def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): Future[Either[BackofficeError, ArtworkSubmissionView]]

  // ── 4b. Manufacturing PDFs (Design Studio → Multi-RIP, Backoffice-Only) ────
  def listProductionProfiles(token: SessionToken): Future[Either[BackofficeError, List[ProductionProfile]]]
  def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): Future[Either[BackofficeError, List[DesignSnapshot]]]
  def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): Future[Either[BackofficeError, List[ProductionOutput]]]
  def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): Future[Either[BackofficeError, ProductionOutput]]
  def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): Future[Either[BackofficeError, (ProductionFile, BlobContent)]]

  // ── 5. Catalog Management ──────────────────────────────────────────────────
  def getCatalog(token: SessionToken): Future[Either[BackofficeError, ProductCatalog]]
  def getRuleset(token: SessionToken): Future[Either[BackofficeError, CompatibilityRuleset]]
  def upsertCategory(token: SessionToken, category: ProductCategory): Future[Either[BackofficeError, ProductCatalog]]
  def deleteCategory(token: SessionToken, id: CategoryId): Future[Either[BackofficeError, ProductCatalog]]
  def upsertMaterial(token: SessionToken, material: Material): Future[Either[BackofficeError, ProductCatalog]]
  def deleteMaterial(token: SessionToken, id: MaterialId): Future[Either[BackofficeError, ProductCatalog]]
  def upsertFinish(token: SessionToken, finish: Finish): Future[Either[BackofficeError, ProductCatalog]]
  def deleteFinish(token: SessionToken, id: FinishId): Future[Either[BackofficeError, ProductCatalog]]
  def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): Future[Either[BackofficeError, ProductCatalog]]
  def deletePrintingMethod(token: SessionToken, id: PrintingMethodId): Future[Either[BackofficeError, ProductCatalog]]
  def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): Future[Either[BackofficeError, ProductCatalog]]
  def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): Future[Either[BackofficeError, ProductCatalog]]
  def upsertRule(token: SessionToken, rule: CompatibilityRule): Future[Either[BackofficeError, CompatibilityRuleset]]
  def deleteRule(token: SessionToken, id: RuleId): Future[Either[BackofficeError, CompatibilityRuleset]]

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────
  def listPricelists(token: SessionToken): Future[Either[BackofficeError, List[Pricelist]]]
  def savePricelist(token: SessionToken, pricelist: Pricelist): Future[Either[BackofficeError, Pricelist]]
  def listAgreements(token: SessionToken): Future[Either[BackofficeError, List[CustomerPriceAgreement]]]
  def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): Future[Either[BackofficeError, CustomerPriceAgreement]]
  def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): Future[Either[BackofficeError, Unit]]
  def listPromoCodes(token: SessionToken): Future[Either[BackofficeError, List[PromoCode]]]
  def savePromoCode(token: SessionToken, promo: PromoCode): Future[Either[BackofficeError, PromoCode]]
  def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): Future[Either[BackofficeError, PromoCode]]
  def deletePromoCode(token: SessionToken, id: DiscountCodeId): Future[Either[BackofficeError, Unit]]
  def listCostSheets(token: SessionToken): Future[Either[BackofficeError, List[ProductionCostSheet]]]
  def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): Future[Either[BackofficeError, ProductionCostSheet]]
  def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): Future[Either[BackofficeError, MarginSimulationResult]]

  // ── 7. Customer Management ─────────────────────────────────────────────────
  def listCustomers(
      token: SessionToken,
      filter: CustomerFilter = CustomerFilter()
  ): Future[Either[BackofficeError, List[CustomerView]]]
  def getCustomerDetail(token: SessionToken, id: CustomerId): Future[Either[BackofficeError, CustomerDetailView]]
  def registerCustomer(token: SessionToken, cmd: RegisterCustomerCmd): Future[Either[BackofficeError, CustomerView]]
  def approveCustomer(token: SessionToken, id: CustomerId): Future[Either[BackofficeError, CustomerView]]
  def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): Future[Either[BackofficeError, CustomerView]]
  def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): Future[Either[BackofficeError, CustomerView]]
  def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): Future[Either[BackofficeError, CustomerView]]
  def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): Future[Either[BackofficeError, CustomerView]]
  def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): Future[Either[BackofficeError, CustomerView]]
  def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): Future[Either[BackofficeError, CustomerView]]

  def lookupCompany(token: SessionToken, query: String): Future[Either[BackofficeError, RegisteredCompany]]

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────
  def listStaffMembers(token: SessionToken): Future[Either[BackofficeError, List[StaffMemberView]]]
  def createStaffMember(token: SessionToken, cmd: CreateStaffCmd): Future[Either[BackofficeError, StaffMemberView]]
  def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): Future[Either[BackofficeError, StaffMemberView]]
  def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): Future[Either[BackofficeError, StaffMemberView]]
  def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): Future[Either[BackofficeError, Unit]]

  def getStoreDeliverySettings(token: SessionToken): Future[Either[BackofficeError, StoreDeliverySettingsView]]
  def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): Future[Either[BackofficeError, List[ShopPickupLocation]]]
  def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): Future[Either[BackofficeError, List[ShopPickupLocation]]]
  def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): Future[Either[BackofficeError, List[CourierServiceOption]]]
  def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): Future[Either[BackofficeError, List[CourierServiceOption]]]
  def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): Future[Either[BackofficeError, Map[Currency, BankAccountConfig]]]

object BackofficeClient:

  /** Wraps a synchronous [[BackofficeFacade]] (e.g. the in-memory showcase) in [[BackofficeClient]]. */
  def fromSync(facade: BackofficeFacade): BackofficeClient =
    new BackofficeClient:
      private inline def sync[A](inline body: A): Future[A] = Future.fromTry(Try(body))

      override def loginStaff(
          email: EmailAddress,
          rawPassword: NonEmptyString
      ): Future[Either[BackofficeError, StaffAuthResult]] =
        sync(facade.loginStaff(email, rawPassword))
      override def validateStaffSession(token: SessionToken): Future[Either[BackofficeError, StaffAuthResult]] =
        sync(facade.validateStaffSession(token))
      override def logoutStaff(token: SessionToken): Future[Unit] =
        sync(facade.logoutStaff(token))

      override def getDashboardSummary(
          token: SessionToken
      ): Future[Either[BackofficeError, BackofficeDashboardSummary]] =
        sync(facade.getDashboardSummary(token))

      override def listOrders(
          token: SessionToken,
          filter: OrderFilter
      ): Future[Either[BackofficeError, List[OrderView]]] =
        sync(facade.listOrders(token, filter))
      override def getOrder(token: SessionToken, orderId: OrderId): Future[Either[BackofficeError, OrderView]] =
        sync(facade.getOrder(token, orderId))
      override def acceptOrder(
          token: SessionToken,
          orderId: OrderId,
          note: Option[NonEmptyString]
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.acceptOrder(token, orderId, note))
      override def putOrderOnHold(
          token: SessionToken,
          orderId: OrderId,
          reason: NonEmptyString
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.putOrderOnHold(token, orderId, reason))
      override def resumeOrderFromHold(
          token: SessionToken,
          orderId: OrderId,
          note: Option[NonEmptyString]
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.resumeOrderFromHold(token, orderId, note))
      override def advanceOrderStage(
          token: SessionToken,
          orderId: OrderId,
          target: OrderStatus,
          note: Option[NonEmptyString]
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.advanceOrderStage(token, orderId, target, note))
      override def confirmOrderPayment(
          token: SessionToken,
          orderId: OrderId,
          note: Option[NonEmptyString]
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.confirmOrderPayment(token, orderId, note))
      override def markOrderPaymentStatus(
          token: SessionToken,
          orderId: OrderId,
          status: PaymentStatus,
          note: Option[NonEmptyString]
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.markOrderPaymentStatus(token, orderId, status, note))
      override def editOrderLine(
          token: SessionToken,
          cmd: EditOrderLineCmd
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.editOrderLine(token, cmd))
      override def cancelOrder(
          token: SessionToken,
          orderId: OrderId,
          reason: NonEmptyString
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.cancelOrder(token, orderId, reason))
      override def addOrderInternalNote(
          token: SessionToken,
          orderId: OrderId,
          text: NonEmptyString
      ): Future[Either[BackofficeError, OrderView]] =
        sync(facade.addOrderInternalNote(token, orderId, text))

      override def listOrderArtwork(
          token: SessionToken,
          orderId: OrderId
      ): Future[Either[BackofficeError, List[ArtworkSubmissionView]]] =
        sync(facade.listOrderArtwork(token, orderId))
      override def approveArtwork(
          token: SessionToken,
          artworkId: ArtworkId,
          overrideFailures: Boolean
      ): Future[Either[BackofficeError, ArtworkSubmissionView]] =
        sync(facade.approveArtwork(token, artworkId, overrideFailures))
      override def requestArtworkChanges(
          token: SessionToken,
          artworkId: ArtworkId,
          notes: NonEmptyString
      ): Future[Either[BackofficeError, ArtworkSubmissionView]] =
        sync(facade.requestArtworkChanges(token, artworkId, notes))
      override def rejectArtwork(
          token: SessionToken,
          artworkId: ArtworkId,
          reason: NonEmptyString
      ): Future[Either[BackofficeError, ArtworkSubmissionView]] =
        sync(facade.rejectArtwork(token, artworkId, reason))

      override def beginUpload(
          token: SessionToken,
          purpose: UploadPurpose,
          fileName: NonEmptyString,
          size: ByteSize
      ): Future[Either[BackofficeError, UploadTicket]] =
        sync(facade.beginUpload(token, purpose, fileName, size))
      override def receiveUpload(
          token: SessionToken,
          uploadId: UploadId,
          part: PartNumber,
          body: ByteStream
      ): Future[Either[BackofficeError, UploadProgress]] =
        sync(facade.receiveUpload(token, uploadId, part, body))
      override def uploadStaffArtworkRevision(
          token: SessionToken,
          orderId: OrderId,
          artworkId: ArtworkId,
          payload: StaffArtworkUploadPayload
      ): Future[Either[BackofficeError, ArtworkSubmissionView]] =
        sync(facade.uploadStaffArtworkRevision(token, orderId, artworkId, payload))
      override def uploadStaffOrderLineArtwork(
          token: SessionToken,
          orderId: OrderId,
          lineIndex: Int,
          componentKey: ComponentKey,
          payload: StaffArtworkUploadPayload
      ): Future[Either[BackofficeError, ArtworkSubmissionView]] =
        sync(facade.uploadStaffOrderLineArtwork(token, orderId, lineIndex, componentKey, payload))
      override def rerunArtworkPreflight(
          token: SessionToken,
          orderId: OrderId,
          artworkId: ArtworkId
      ): Future[Either[BackofficeError, ArtworkSubmissionView]] =
        sync(facade.rerunArtworkPreflight(token, orderId, artworkId))

      override def listProductionProfiles(
          token: SessionToken
      ): Future[Either[BackofficeError, List[ProductionProfile]]] =
        sync(facade.listProductionProfiles(token))
      override def listOrderDesignSnapshots(
          token: SessionToken,
          orderId: OrderId
      ): Future[Either[BackofficeError, List[DesignSnapshot]]] =
        sync(facade.listOrderDesignSnapshots(token, orderId))
      override def listOrderProductionOutputs(
          token: SessionToken,
          orderId: OrderId
      ): Future[Either[BackofficeError, List[ProductionOutput]]] =
        sync(facade.listOrderProductionOutputs(token, orderId))
      override def generateProductionPdf(
          token: SessionToken,
          orderId: OrderId,
          snapshotId: DesignSnapshotId,
          profileId: ProductionProfileId
      ): Future[Either[BackofficeError, ProductionOutput]] =
        sync(facade.generateProductionPdf(token, orderId, snapshotId, profileId))
      override def downloadProductionFile(
          token: SessionToken,
          outputId: ProductionOutputId,
          role: ProductionFileRole
      ): Future[Either[BackofficeError, (ProductionFile, BlobContent)]] =
        sync(facade.downloadProductionFile(token, outputId, role))

      override def getCatalog(token: SessionToken): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.getCatalog(token))
      override def getRuleset(token: SessionToken): Future[Either[BackofficeError, CompatibilityRuleset]] =
        sync(facade.getRuleset(token))
      override def upsertCategory(
          token: SessionToken,
          category: ProductCategory
      ): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.upsertCategory(token, category))
      override def deleteCategory(token: SessionToken, id: CategoryId): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.deleteCategory(token, id))
      override def upsertMaterial(
          token: SessionToken,
          material: Material
      ): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.upsertMaterial(token, material))
      override def deleteMaterial(token: SessionToken, id: MaterialId): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.deleteMaterial(token, id))
      override def upsertFinish(token: SessionToken, finish: Finish): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.upsertFinish(token, finish))
      override def deleteFinish(token: SessionToken, id: FinishId): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.deleteFinish(token, id))
      override def upsertPrintingMethod(
          token: SessionToken,
          method: PrintingMethod
      ): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.upsertPrintingMethod(token, method))
      override def deletePrintingMethod(
          token: SessionToken,
          id: PrintingMethodId
      ): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.deletePrintingMethod(token, id))
      override def upsertShowcaseListing(
          token: SessionToken,
          listing: ShowcaseListing
      ): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.upsertShowcaseListing(token, listing))
      override def deleteShowcaseListing(
          token: SessionToken,
          categoryId: CategoryId
      ): Future[Either[BackofficeError, ProductCatalog]] =
        sync(facade.deleteShowcaseListing(token, categoryId))
      override def upsertRule(
          token: SessionToken,
          rule: CompatibilityRule
      ): Future[Either[BackofficeError, CompatibilityRuleset]] =
        sync(facade.upsertRule(token, rule))
      override def deleteRule(
          token: SessionToken,
          id: RuleId
      ): Future[Either[BackofficeError, CompatibilityRuleset]] =
        sync(facade.deleteRule(token, id))

      override def listPricelists(token: SessionToken): Future[Either[BackofficeError, List[Pricelist]]] =
        sync(facade.listPricelists(token))
      override def savePricelist(
          token: SessionToken,
          pricelist: Pricelist
      ): Future[Either[BackofficeError, Pricelist]] =
        sync(facade.savePricelist(token, pricelist))
      override def listAgreements(
          token: SessionToken
      ): Future[Either[BackofficeError, List[CustomerPriceAgreement]]] =
        sync(facade.listAgreements(token))
      override def saveAgreement(
          token: SessionToken,
          agreement: CustomerPriceAgreement
      ): Future[Either[BackofficeError, CustomerPriceAgreement]] =
        sync(facade.saveAgreement(token, agreement))
      override def deleteAgreement(
          token: SessionToken,
          target: AgreementTarget,
          currency: Currency
      ): Future[Either[BackofficeError, Unit]] =
        sync(facade.deleteAgreement(token, target, currency))
      override def listPromoCodes(token: SessionToken): Future[Either[BackofficeError, List[PromoCode]]] =
        sync(facade.listPromoCodes(token))
      override def savePromoCode(token: SessionToken, promo: PromoCode): Future[Either[BackofficeError, PromoCode]] =
        sync(facade.savePromoCode(token, promo))
      override def setPromoCodeActive(
          token: SessionToken,
          id: DiscountCodeId,
          active: Boolean
      ): Future[Either[BackofficeError, PromoCode]] =
        sync(facade.setPromoCodeActive(token, id, active))
      override def deletePromoCode(token: SessionToken, id: DiscountCodeId): Future[Either[BackofficeError, Unit]] =
        sync(facade.deletePromoCode(token, id))
      override def listCostSheets(token: SessionToken): Future[Either[BackofficeError, List[ProductionCostSheet]]] =
        sync(facade.listCostSheets(token))
      override def saveCostSheet(
          token: SessionToken,
          sheet: ProductionCostSheet
      ): Future[Either[BackofficeError, ProductionCostSheet]] =
        sync(facade.saveCostSheet(token, sheet))
      override def simulateMargin(
          token: SessionToken,
          cmd: MarginSimulationCmd
      ): Future[Either[BackofficeError, MarginSimulationResult]] =
        sync(facade.simulateMargin(token, cmd))

      override def listCustomers(
          token: SessionToken,
          filter: CustomerFilter
      ): Future[Either[BackofficeError, List[CustomerView]]] =
        sync(facade.listCustomers(token, filter))
      override def getCustomerDetail(
          token: SessionToken,
          id: CustomerId
      ): Future[Either[BackofficeError, CustomerDetailView]] =
        sync(facade.getCustomerDetail(token, id))
      override def registerCustomer(
          token: SessionToken,
          cmd: RegisterCustomerCmd
      ): Future[Either[BackofficeError, CustomerView]] =
        sync(facade.registerCustomer(token, cmd))
      override def approveCustomer(token: SessionToken, id: CustomerId): Future[Either[BackofficeError, CustomerView]] =
        sync(facade.approveCustomer(token, id))
      override def suspendCustomer(
          token: SessionToken,
          id: CustomerId,
          reason: NonEmptyString
      ): Future[Either[BackofficeError, CustomerView]] =
        sync(facade.suspendCustomer(token, id, reason))
      override def deactivateCustomer(
          token: SessionToken,
          id: CustomerId,
          reason: NonEmptyString
      ): Future[Either[BackofficeError, CustomerView]] =
        sync(facade.deactivateCustomer(token, id, reason))
      override def changeCustomerTier(
          token: SessionToken,
          id: CustomerId,
          tier: CustomerTier
      ): Future[Either[BackofficeError, CustomerView]] =
        sync(facade.changeCustomerTier(token, id, tier))
      override def grantCustomerPaymentTerms(
          token: SessionToken,
          id: CustomerId,
          terms: PaymentTerms
      ): Future[Either[BackofficeError, CustomerView]] =
        sync(facade.grantCustomerPaymentTerms(token, id, terms))
      override def updateCustomerProfile(
          token: SessionToken,
          cmd: UpdateCustomerProfileCmd
      ): Future[Either[BackofficeError, CustomerView]] =
        sync(facade.updateCustomerProfile(token, cmd))
      override def addCustomerNote(
          token: SessionToken,
          id: CustomerId,
          text: NonEmptyString
      ): Future[Either[BackofficeError, CustomerView]] =
        sync(facade.addCustomerNote(token, id, text))

      override def lookupCompany(
          token: SessionToken,
          query: String
      ): Future[Either[BackofficeError, RegisteredCompany]] =
        sync(facade.lookupCompany(token, query))

      override def listStaffMembers(token: SessionToken): Future[Either[BackofficeError, List[StaffMemberView]]] =
        sync(facade.listStaffMembers(token))
      override def createStaffMember(
          token: SessionToken,
          cmd: CreateStaffCmd
      ): Future[Either[BackofficeError, StaffMemberView]] =
        sync(facade.createStaffMember(token, cmd))
      override def updateStaffRoles(
          token: SessionToken,
          employeeId: EmployeeId,
          roles: Set[EmployeeRole]
      ): Future[Either[BackofficeError, StaffMemberView]] =
        sync(facade.updateStaffRoles(token, employeeId, roles))
      override def setStaffActive(
          token: SessionToken,
          employeeId: EmployeeId,
          isActive: Boolean
      ): Future[Either[BackofficeError, StaffMemberView]] =
        sync(facade.setStaffActive(token, employeeId, isActive))
      override def resetStaffPassword(
          token: SessionToken,
          email: EmailAddress,
          newRawPassword: NonEmptyString
      ): Future[Either[BackofficeError, Unit]] =
        sync(facade.resetStaffPassword(token, email, newRawPassword))

      override def getStoreDeliverySettings(
          token: SessionToken
      ): Future[Either[BackofficeError, StoreDeliverySettingsView]] =
        sync(facade.getStoreDeliverySettings(token))
      override def upsertPickupLocation(
          token: SessionToken,
          loc: ShopPickupLocation
      ): Future[Either[BackofficeError, List[ShopPickupLocation]]] =
        sync(facade.upsertPickupLocation(token, loc))
      override def deletePickupLocation(
          token: SessionToken,
          id: DeliveryOptionId
      ): Future[Either[BackofficeError, List[ShopPickupLocation]]] =
        sync(facade.deletePickupLocation(token, id))
      override def upsertCourierOption(
          token: SessionToken,
          opt: CourierServiceOption
      ): Future[Either[BackofficeError, List[CourierServiceOption]]] =
        sync(facade.upsertCourierOption(token, opt))
      override def deleteCourierOption(
          token: SessionToken,
          currency: Currency,
          id: DeliveryOptionId
      ): Future[Either[BackofficeError, List[CourierServiceOption]]] =
        sync(facade.deleteCourierOption(token, currency, id))
      override def upsertBankAccount(
          token: SessionToken,
          currency: Currency,
          account: BankAccountConfig
      ): Future[Either[BackofficeError, Map[Currency, BankAccountConfig]]] =
        sync(facade.upsertBankAccount(token, currency, account))
