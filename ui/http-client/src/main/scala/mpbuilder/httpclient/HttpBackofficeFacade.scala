package mpbuilder.httpclient

import mpbuilder.api.ApiTapir.bearerValue
import mpbuilder.api.BeginUploadRequest
import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.backoffice.http.api.*
import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
import mpbuilder.backoffice.http.api.BackofficeEndpoints as E
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import zio.*

/** `BackofficeFacade` implemented over HTTP (`/api/v1/admin`) by interpreting the shared Tapir
  * [[BackofficeEndpoints]]. RBAC is enforced server-side.
  */
final class HttpBackofficeFacade(transport: HttpTransport, baseUrl: String) extends BackofficeFacade:

  private val http = new TapirCaller[BackofficeError](transport, baseUrl)

  // ── Auth ───────────────────────────────────────────────────────────────────

  override def loginStaff(
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): IO[BackofficeError, StaffAuthResult] =
    http.call(E.loginStaff, StaffLoginRequest(email = email, password = rawPassword))

  override def validateStaffSession(token: SessionToken): IO[BackofficeError, StaffAuthResult] =
    http.call(E.validateStaffSession, bearerValue(token))

  override def logoutStaff(token: SessionToken): UIO[Unit] =
    http.call(E.logoutStaff, bearerValue(token)).ignore

  // ── Dashboard ──────────────────────────────────────────────────────────────

  override def getDashboardSummary(token: SessionToken): IO[BackofficeError, BackofficeDashboardSummary] =
    http.call(E.getDashboardSummary, bearerValue(token))

  // ── Orders ─────────────────────────────────────────────────────────────────

  override def listOrders(
      token: SessionToken,
      filter: OrderFilter
  ): IO[BackofficeError, List[OrderView]] =
    http.call(E.listOrders, (bearerValue(token), filter))

  override def getOrder(token: SessionToken, orderId: OrderId): IO[BackofficeError, OrderView] =
    http.call(E.getOrder, (orderId, bearerValue(token)))

  override def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call(E.acceptOrder, (orderId, bearerValue(token), NoteRequest(note = note)))

  override def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    http.call(E.putOrderOnHold, (orderId, bearerValue(token), ReasonRequest(reason = reason)))

  override def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call(E.resumeOrderFromHold, (orderId, bearerValue(token), NoteRequest(note = note)))

  override def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call(E.advanceOrderStage, (orderId, bearerValue(token), AdvanceStageRequest(target = target, note = note)))

  override def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call(E.confirmOrderPayment, (orderId, bearerValue(token), NoteRequest(note = note)))

  override def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call(
      E.markOrderPaymentStatus,
      (orderId, bearerValue(token), PaymentStatusRequest(status = status, note = note))
    )

  override def editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): IO[BackofficeError, OrderView] =
    http.call(E.editOrderLine, (bearerValue(token), cmd))

  override def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    http.call(E.cancelOrder, (orderId, bearerValue(token), ReasonRequest(reason = reason)))

  override def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    http.call(E.addOrderInternalNote, (orderId, bearerValue(token), TextRequest(text = text)))

  // ── Artwork & Staged Uploads ───────────────────────────────────────────────

  override def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[ArtworkSubmissionView]] =
    http.call(E.listOrderArtwork, (orderId, bearerValue(token)))

  override def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call(
      E.approveArtwork,
      (artworkId, bearerValue(token), ApproveArtworkRequest(overrideFailures = overrideFailures))
    )

  override def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call(E.requestArtworkChanges, (artworkId, bearerValue(token), TextRequest(text = notes)))

  override def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call(E.rejectArtwork, (artworkId, bearerValue(token), ReasonRequest(reason = reason)))

  override def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): IO[BackofficeError, UploadTicket] =
    http
      .call(E.beginUpload, (bearerValue(token), BeginUploadRequest(purpose, fileName, size)))
      .map(StagedUploadCalls.ticketOf(_, size))

  /** Collects the part (one part's bytes at most) and `PUT`s it as a binary body. */
  override def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): IO[BackofficeError, UploadProgress] =
    StagedUploadCalls.collectPart(body).mapError(BackofficeError.ArtworkFailure(_)).flatMap { bytes =>
      http
        .call(E.receiveUpload, (uploadId, part, bearerValue(token), bytes.toArray))
        .map(_.progress)
    }

  override def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call(E.uploadStaffArtworkRevision, (orderId, artworkId, bearerValue(token), payload))

  override def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call(
      E.uploadStaffOrderLineArtwork,
      (
        orderId,
        bearerValue(token),
        StaffOrderLineArtworkRequest(lineIndex = lineIndex, componentKey = componentKey, payload = payload)
      )
    )

  override def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call(E.rerunArtworkPreflight, (orderId, artworkId, bearerValue(token)))

  // ── Catalog ────────────────────────────────────────────────────────────────

  override def getCatalog(token: SessionToken): IO[BackofficeError, ProductCatalog] =
    http.call(E.getCatalog, bearerValue(token))

  override def getRuleset(token: SessionToken): IO[BackofficeError, CompatibilityRuleset] =
    http.call(E.getRuleset, bearerValue(token))

  override def upsertCategory(
      token: SessionToken,
      category: ProductCategory
  ): IO[BackofficeError, ProductCatalog] =
    http.call(E.upsertCategory, (bearerValue(token), category))

  override def deleteCategory(token: SessionToken, id: CategoryId): IO[BackofficeError, ProductCatalog] =
    http.call(E.deleteCategory, (id, bearerValue(token)))

  override def upsertMaterial(
      token: SessionToken,
      material: Material
  ): IO[BackofficeError, ProductCatalog] =
    http.call(E.upsertMaterial, (bearerValue(token), material))

  override def deleteMaterial(token: SessionToken, id: MaterialId): IO[BackofficeError, ProductCatalog] =
    http.call(E.deleteMaterial, (id, bearerValue(token)))

  override def upsertFinish(token: SessionToken, finish: Finish): IO[BackofficeError, ProductCatalog] =
    http.call(E.upsertFinish, (bearerValue(token), finish))

  override def deleteFinish(token: SessionToken, id: FinishId): IO[BackofficeError, ProductCatalog] =
    http.call(E.deleteFinish, (id, bearerValue(token)))

  override def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): IO[BackofficeError, ProductCatalog] =
    http.call(E.upsertPrintingMethod, (bearerValue(token), method))

  override def deletePrintingMethod(
      token: SessionToken,
      id: PrintingMethodId
  ): IO[BackofficeError, ProductCatalog] =
    http.call(E.deletePrintingMethod, (id, bearerValue(token)))

  override def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): IO[BackofficeError, ProductCatalog] =
    http.call(E.upsertShowcaseListing, (bearerValue(token), listing))

  override def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): IO[BackofficeError, ProductCatalog] =
    http.call(E.deleteShowcaseListing, (categoryId, bearerValue(token)))

  override def upsertRule(
      token: SessionToken,
      rule: CompatibilityRule
  ): IO[BackofficeError, CompatibilityRuleset] =
    http.call(E.upsertRule, (bearerValue(token), rule))

  override def deleteRule(token: SessionToken, id: RuleId): IO[BackofficeError, CompatibilityRuleset] =
    http.call(E.deleteRule, (id, bearerValue(token)))

  // ── Pricing ────────────────────────────────────────────────────────────────

  override def listPricelists(token: SessionToken): IO[BackofficeError, List[Pricelist]] =
    http.call(E.listPricelists, bearerValue(token))

  override def savePricelist(token: SessionToken, pricelist: Pricelist): IO[BackofficeError, Pricelist] =
    http.call(E.savePricelist, (bearerValue(token), pricelist))

  override def listAgreements(token: SessionToken): IO[BackofficeError, List[CustomerPriceAgreement]] =
    http.call(E.listAgreements, bearerValue(token))

  override def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): IO[BackofficeError, CustomerPriceAgreement] =
    http.call(E.saveAgreement, (bearerValue(token), agreement))

  override def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): IO[BackofficeError, Unit] =
    http.call(E.deleteAgreement, (bearerValue(token), DeleteAgreementRequest(target = target, currency = currency)))

  override def listPromoCodes(token: SessionToken): IO[BackofficeError, List[PromoCode]] =
    http.call(E.listPromoCodes, bearerValue(token))

  override def savePromoCode(token: SessionToken, promo: PromoCode): IO[BackofficeError, PromoCode] =
    http.call(E.savePromoCode, (bearerValue(token), promo))

  override def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): IO[BackofficeError, PromoCode] =
    http.call(E.setPromoCodeActive, (id, bearerValue(token), ActiveRequest(active = active)))

  override def deletePromoCode(token: SessionToken, id: DiscountCodeId): IO[BackofficeError, Unit] =
    http.call(E.deletePromoCode, (id, bearerValue(token)))

  override def listCostSheets(token: SessionToken): IO[BackofficeError, List[ProductionCostSheet]] =
    http.call(E.listCostSheets, bearerValue(token))

  override def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): IO[BackofficeError, ProductionCostSheet] =
    http.call(E.saveCostSheet, (bearerValue(token), sheet))

  override def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): IO[BackofficeError, MarginSimulationResult] =
    http.call(E.simulateMargin, (bearerValue(token), cmd))

  // ── Customers ──────────────────────────────────────────────────────────────

  override def listCustomers(
      token: SessionToken,
      filter: CustomerFilter
  ): IO[BackofficeError, List[CustomerView]] =
    http.call(E.listCustomers, (bearerValue(token), filter))

  override def getCustomerDetail(
      token: SessionToken,
      id: CustomerId
  ): IO[BackofficeError, CustomerDetailView] =
    http.call(E.getCustomerDetail, (id, bearerValue(token)))

  override def registerCustomer(
      token: SessionToken,
      cmd: RegisterCustomerCmd
  ): IO[BackofficeError, CustomerView] =
    http.call(E.registerCustomer, (bearerValue(token), cmd))

  override def approveCustomer(token: SessionToken, id: CustomerId): IO[BackofficeError, CustomerView] =
    http.call(E.approveCustomer, (id, bearerValue(token)))

  override def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    http.call(E.suspendCustomer, (id, bearerValue(token), ReasonRequest(reason = reason)))

  override def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    http.call(E.deactivateCustomer, (id, bearerValue(token), ReasonRequest(reason = reason)))

  override def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): IO[BackofficeError, CustomerView] =
    http.call(E.changeCustomerTier, (id, bearerValue(token), TierRequest(tier = tier)))

  override def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): IO[BackofficeError, CustomerView] =
    http.call(E.grantCustomerPaymentTerms, (id, bearerValue(token), terms))

  override def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): IO[BackofficeError, CustomerView] =
    http.call(E.updateCustomerProfile, (bearerValue(token), cmd))

  override def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    http.call(E.addCustomerNote, (id, bearerValue(token), TextRequest(text = text)))

  override def lookupCompany(token: SessionToken, query: String): IO[BackofficeError, RegisteredCompany] =
    http.call(E.lookupCompany, (query, bearerValue(token)))

  // ── Staff ──────────────────────────────────────────────────────────────────

  override def listStaffMembers(token: SessionToken): IO[BackofficeError, List[StaffMemberView]] =
    http.call(E.listStaffMembers, bearerValue(token))

  override def createStaffMember(
      token: SessionToken,
      cmd: CreateStaffCmd
  ): IO[BackofficeError, StaffMemberView] =
    http.call(E.createStaffMember, (bearerValue(token), cmd))

  override def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): IO[BackofficeError, StaffMemberView] =
    http.call(E.updateStaffRoles, (employeeId, bearerValue(token), RolesRequest(roles = roles)))

  override def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): IO[BackofficeError, StaffMemberView] =
    http.call(E.setStaffActive, (employeeId, bearerValue(token), ActiveRequest(active = isActive)))

  override def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): IO[BackofficeError, Unit] =
    http.call(
      E.resetStaffPassword,
      (bearerValue(token), PasswordResetRequest(email = email, newPassword = newRawPassword))
    )

  // ── Settings ───────────────────────────────────────────────────────────────

  override def getStoreDeliverySettings(
      token: SessionToken
  ): IO[BackofficeError, StoreDeliverySettingsView] =
    http.call(E.getStoreDeliverySettings, bearerValue(token))

  override def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): IO[BackofficeError, List[ShopPickupLocation]] =
    http.call(E.upsertPickupLocation, (bearerValue(token), loc))

  override def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): IO[BackofficeError, List[ShopPickupLocation]] =
    http.call(E.deletePickupLocation, (id, bearerValue(token)))

  override def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): IO[BackofficeError, List[CourierServiceOption]] =
    http.call(E.upsertCourierOption, (bearerValue(token), opt))

  override def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): IO[BackofficeError, List[CourierServiceOption]] =
    http.call(E.deleteCourierOption, (currency, id, bearerValue(token)))

  override def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): IO[BackofficeError, Map[Currency, BankAccountConfig]] =
    http.call(E.upsertBankAccount, (currency, bearerValue(token), account))

  // ── Manufacturing PDFs (Backoffice-Only) ───────────────────────────────────

  override def listProductionProfiles(
      token: SessionToken
  ): IO[BackofficeError, List[ProductionProfile]] =
    http.call(E.listProductionProfiles, bearerValue(token))

  override def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[DesignSnapshot]] =
    http.call(E.listOrderDesignSnapshots, (orderId, bearerValue(token)))

  override def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[ProductionOutput]] =
    http.call(E.listOrderProductionOutputs, (orderId, bearerValue(token)))

  override def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): IO[BackofficeError, ProductionOutput] =
    http.call(
      E.generateProductionPdf,
      (orderId, bearerValue(token), GenerateProductionPdfRequest(snapshotId, profileId))
    )

  override def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): IO[BackofficeError, (ProductionFile, BlobContent)] =
    http.callBinary(E.downloadProductionFile, (outputId, role, bearerValue(token))).map {
      case (bytes, contentType, contentDisposition, _, _) =>
        val ct   = contentType.flatMap(MediaType(_).toOption).getOrElse(MediaType.Pdf)
        val name = NonEmptyString.unsafe(
          HttpTransport.fileNameOf(contentDisposition).getOrElse(s"${outputId.value}-${role.fileSlug}.pdf")
        )
        val size = ByteSize.fromBytes(bytes.length.toLong)
        val sha  = Sha256.digest(bytes)
        val key  = BlobKey.unsafe(s"production/${outputId.value}/${role.fileSlug}.pdf")
        val file = ProductionFile(role, name, key, FileFormat.Pdf, size, sha)
        val blob = BlobContent(BlobInfo(key, ct, size), BlobStorage.streamOf(bytes))
        (file, blob)
    }
