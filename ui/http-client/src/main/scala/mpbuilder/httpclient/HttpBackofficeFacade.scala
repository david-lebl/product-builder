package mpbuilder.httpclient

import cats.data.EitherT
import cats.effect.IO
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
import sttp.client4.Backend
import sttp.tapir.byteArrayBody

/** `BackofficeFacade` implemented over the shared Tapir [[BackofficeEndpoints]] (`/api/v1/admin`). RBAC is enforced
  * server-side.
  */
final class HttpBackofficeFacade(backend: Backend[IO], baseUrl: String) extends BackofficeFacade:

  private val tapir = new TapirCaller[BackofficeError](backend, baseUrl)

  private val receiveUploadEndpoint          = E.receiveUploadBase.in(byteArrayBody)
  private val downloadProductionFileEndpoint = E.downloadProductionFileBase.out(byteArrayBody)

  override def loginStaff(
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): EitherT[IO, BackofficeError, StaffAuthResult] =
    tapir.call(E.loginStaff, StaffLoginRequest(email = email, password = rawPassword))

  override def validateStaffSession(token: SessionToken): EitherT[IO, BackofficeError, StaffAuthResult] =
    tapir.call(E.validateStaffSession, Some(token))

  override def logoutStaff(token: SessionToken): IO[Unit] =
    tapir.call(E.logoutStaff, Some(token)).value.attempt.void

  override def getDashboardSummary(token: SessionToken): EitherT[IO, BackofficeError, BackofficeDashboardSummary] =
    tapir.call(E.getDashboardSummary, Some(token))

  override def listOrders(
      token: SessionToken,
      filter: OrderFilter
  ): EitherT[IO, BackofficeError, List[OrderView]] =
    tapir.call(E.listOrders, (Some(token), filter))

  override def getOrder(token: SessionToken, orderId: OrderId): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.getOrder, (orderId, Some(token)))

  override def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.acceptOrder, (orderId, Some(token), NoteRequest(note = note)))

  override def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.putOrderOnHold, (orderId, Some(token), ReasonRequest(reason = reason)))

  override def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.resumeOrderFromHold, (orderId, Some(token), NoteRequest(note = note)))

  override def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.advanceOrderStage, (orderId, Some(token), AdvanceStageRequest(target = target, note = note)))

  override def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.confirmOrderPayment, (orderId, Some(token), NoteRequest(note = note)))

  override def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.markOrderPaymentStatus, (orderId, Some(token), PaymentStatusRequest(status = status, note = note)))

  override def editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.editOrderLine, (Some(token), cmd))

  override def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.cancelOrder, (orderId, Some(token), ReasonRequest(reason = reason)))

  override def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView] =
    tapir.call(E.addOrderInternalNote, (orderId, Some(token), TextRequest(text = text)))

  override def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[ArtworkSubmissionView]] =
    tapir.call(E.listOrderArtwork, (orderId, Some(token)))

  override def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    tapir.call(E.approveArtwork, (artworkId, Some(token), ApproveArtworkRequest(overrideFailures = overrideFailures)))

  override def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    tapir.call(E.requestArtworkChanges, (artworkId, Some(token), TextRequest(text = notes)))

  override def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    tapir.call(E.rejectArtwork, (artworkId, Some(token), ReasonRequest(reason = reason)))

  override def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): EitherT[IO, BackofficeError, UploadTicket] =
    tapir
      .call(E.beginUpload, (Some(token), BeginUploadRequest(purpose, fileName, size)))
      .map(StagedUploadCalls.ticketOf(_, size))

  /** Collects the part (one part's bytes at most) and `PUT`s it as a binary body. */
  override def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): EitherT[IO, BackofficeError, UploadProgress] =
    StagedUploadCalls.collectPart(body).leftMap(BackofficeError.ArtworkFailure(_)).flatMap { bytes =>
      tapir.call(receiveUploadEndpoint, (uploadId, part, Some(token), bytes)).map(_.progress)
    }

  override def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    tapir.call(E.uploadStaffArtworkRevision, (orderId, artworkId, Some(token), payload))

  override def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    tapir.call(
      E.uploadStaffOrderLineArtwork,
      (
        orderId,
        Some(token),
        StaffOrderLineArtworkRequest(lineIndex = lineIndex, componentKey = componentKey, payload = payload)
      )
    )

  override def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    tapir.call(E.rerunArtworkPreflight, (orderId, artworkId, Some(token)))

  override def getCatalog(token: SessionToken): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.getCatalog, Some(token))

  override def getRuleset(token: SessionToken): EitherT[IO, BackofficeError, CompatibilityRuleset] =
    tapir.call(E.getRuleset, Some(token))

  override def upsertCategory(
      token: SessionToken,
      category: ProductCategory
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.upsertCategory, (Some(token), category))

  override def deleteCategory(token: SessionToken, id: CategoryId): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.deleteCategory, (id, Some(token)))

  override def upsertMaterial(
      token: SessionToken,
      material: Material
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.upsertMaterial, (Some(token), material))

  override def deleteMaterial(token: SessionToken, id: MaterialId): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.deleteMaterial, (id, Some(token)))

  override def upsertFinish(token: SessionToken, finish: Finish): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.upsertFinish, (Some(token), finish))

  override def deleteFinish(token: SessionToken, id: FinishId): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.deleteFinish, (id, Some(token)))

  override def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.upsertPrintingMethod, (Some(token), method))

  override def deletePrintingMethod(
      token: SessionToken,
      id: PrintingMethodId
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.deletePrintingMethod, (id, Some(token)))

  override def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.upsertShowcaseListing, (Some(token), listing))

  override def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    tapir.call(E.deleteShowcaseListing, (categoryId, Some(token)))

  override def upsertRule(
      token: SessionToken,
      rule: CompatibilityRule
  ): EitherT[IO, BackofficeError, CompatibilityRuleset] =
    tapir.call(E.upsertRule, (Some(token), rule))

  override def deleteRule(token: SessionToken, id: RuleId): EitherT[IO, BackofficeError, CompatibilityRuleset] =
    tapir.call(E.deleteRule, (id, Some(token)))

  override def listPricelists(token: SessionToken): EitherT[IO, BackofficeError, List[Pricelist]] =
    tapir.call(E.listPricelists, Some(token))

  override def savePricelist(token: SessionToken, pricelist: Pricelist): EitherT[IO, BackofficeError, Pricelist] =
    tapir.call(E.savePricelist, (Some(token), pricelist))

  override def listAgreements(token: SessionToken): EitherT[IO, BackofficeError, List[CustomerPriceAgreement]] =
    tapir.call(E.listAgreements, Some(token))

  override def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): EitherT[IO, BackofficeError, CustomerPriceAgreement] =
    tapir.call(E.saveAgreement, (Some(token), agreement))

  override def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): EitherT[IO, BackofficeError, Unit] =
    tapir.call(E.deleteAgreement, (Some(token), DeleteAgreementRequest(target = target, currency = currency)))

  override def listPromoCodes(token: SessionToken): EitherT[IO, BackofficeError, List[PromoCode]] =
    tapir.call(E.listPromoCodes, Some(token))

  override def savePromoCode(token: SessionToken, promo: PromoCode): EitherT[IO, BackofficeError, PromoCode] =
    tapir.call(E.savePromoCode, (Some(token), promo))

  override def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): EitherT[IO, BackofficeError, PromoCode] =
    tapir.call(E.setPromoCodeActive, (id, Some(token), ActiveRequest(active = active)))

  override def deletePromoCode(token: SessionToken, id: DiscountCodeId): EitherT[IO, BackofficeError, Unit] =
    tapir.call(E.deletePromoCode, (id, Some(token)))

  override def listCostSheets(token: SessionToken): EitherT[IO, BackofficeError, List[ProductionCostSheet]] =
    tapir.call(E.listCostSheets, Some(token))

  override def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): EitherT[IO, BackofficeError, ProductionCostSheet] =
    tapir.call(E.saveCostSheet, (Some(token), sheet))

  override def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): EitherT[IO, BackofficeError, MarginSimulationResult] =
    tapir.call(E.simulateMargin, (Some(token), cmd))

  override def listCustomers(
      token: SessionToken,
      filter: CustomerFilter
  ): EitherT[IO, BackofficeError, List[CustomerView]] =
    tapir.call(E.listCustomers, (Some(token), filter))

  override def getCustomerDetail(
      token: SessionToken,
      id: CustomerId
  ): EitherT[IO, BackofficeError, CustomerDetailView] =
    tapir.call(E.getCustomerDetail, (id, Some(token)))

  override def registerCustomer(
      token: SessionToken,
      cmd: RegisterCustomerCmd
  ): EitherT[IO, BackofficeError, CustomerView] =
    tapir.call(E.registerCustomer, (Some(token), cmd))

  override def approveCustomer(token: SessionToken, id: CustomerId): EitherT[IO, BackofficeError, CustomerView] =
    tapir.call(E.approveCustomer, (id, Some(token)))

  override def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView] =
    tapir.call(E.suspendCustomer, (id, Some(token), ReasonRequest(reason = reason)))

  override def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView] =
    tapir.call(E.deactivateCustomer, (id, Some(token), ReasonRequest(reason = reason)))

  override def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): EitherT[IO, BackofficeError, CustomerView] =
    tapir.call(E.changeCustomerTier, (id, Some(token), TierRequest(tier = tier)))

  override def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): EitherT[IO, BackofficeError, CustomerView] =
    tapir.call(E.grantCustomerPaymentTerms, (id, Some(token), terms))

  override def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): EitherT[IO, BackofficeError, CustomerView] =
    tapir.call(E.updateCustomerProfile, (Some(token), cmd))

  override def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView] =
    tapir.call(E.addCustomerNote, (id, Some(token), TextRequest(text = text)))

  override def lookupCompany(token: SessionToken, query: String): EitherT[IO, BackofficeError, RegisteredCompany] =
    tapir.call(E.lookupCompany, (query, Some(token)))

  override def listStaffMembers(token: SessionToken): EitherT[IO, BackofficeError, List[StaffMemberView]] =
    tapir.call(E.listStaffMembers, Some(token))

  override def createStaffMember(
      token: SessionToken,
      cmd: CreateStaffCmd
  ): EitherT[IO, BackofficeError, StaffMemberView] =
    tapir.call(E.createStaffMember, (Some(token), cmd))

  override def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): EitherT[IO, BackofficeError, StaffMemberView] =
    tapir.call(E.updateStaffRoles, (employeeId, Some(token), RolesRequest(roles = roles)))

  override def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): EitherT[IO, BackofficeError, StaffMemberView] =
    tapir.call(E.setStaffActive, (employeeId, Some(token), ActiveRequest(active = isActive)))

  override def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): EitherT[IO, BackofficeError, Unit] =
    tapir.call(E.resetStaffPassword, (Some(token), PasswordResetRequest(email = email, newPassword = newRawPassword)))

  override def getStoreDeliverySettings(
      token: SessionToken
  ): EitherT[IO, BackofficeError, StoreDeliverySettingsView] =
    tapir.call(E.getStoreDeliverySettings, Some(token))

  override def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): EitherT[IO, BackofficeError, List[ShopPickupLocation]] =
    tapir.call(E.upsertPickupLocation, (Some(token), loc))

  override def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): EitherT[IO, BackofficeError, List[ShopPickupLocation]] =
    tapir.call(E.deletePickupLocation, (id, Some(token)))

  override def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): EitherT[IO, BackofficeError, List[CourierServiceOption]] =
    tapir.call(E.upsertCourierOption, (Some(token), opt))

  override def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): EitherT[IO, BackofficeError, List[CourierServiceOption]] =
    tapir.call(E.deleteCourierOption, (currency, id, Some(token)))

  override def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): EitherT[IO, BackofficeError, Map[Currency, BankAccountConfig]] =
    tapir.call(E.upsertBankAccount, (currency, Some(token), account))

  // ── 4b. Manufacturing PDFs (Backoffice-Only) ───────────────────────────────

  override def listProductionProfiles(
      token: SessionToken
  ): EitherT[IO, BackofficeError, List[ProductionProfile]] =
    tapir.call(E.listProductionProfiles, Some(token))

  override def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[DesignSnapshot]] =
    tapir.call(E.listOrderDesignSnapshots, (orderId, Some(token)))

  override def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[ProductionOutput]] =
    tapir.call(E.listOrderProductionOutputs, (orderId, Some(token)))

  override def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): EitherT[IO, BackofficeError, ProductionOutput] =
    tapir.call(E.generateProductionPdf, (orderId, Some(token), GenerateProductionPdfRequest(snapshotId, profileId)))

  override def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): EitherT[IO, BackofficeError, (ProductionFile, BlobContent)] =
    tapir.call(downloadProductionFileEndpoint, (outputId, role, Some(token))).map { case (respHeaders, bytes) =>
      val ct =
        TapirCaller.headerValue(respHeaders, "Content-Type").flatMap(MediaType(_).toOption).getOrElse(MediaType.Pdf)
      val name =
        NonEmptyString.unsafe(TapirCaller.fileNameOf(respHeaders).getOrElse(s"${outputId.value}-${role.fileSlug}.pdf"))
      val size = ByteSize.fromBytes(bytes.length.toLong)
      val sha  = Sha256.digest(bytes)
      val key  = BlobKey.unsafe(s"production/${outputId.value}/${role.fileSlug}.pdf")
      val file = ProductionFile(role, name, key, FileFormat.Pdf, size, sha)
      val blob = BlobContent(BlobInfo(key, ct, size), BlobStorage.streamOf(bytes))
      (file, blob)
    }
