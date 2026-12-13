package mpbuilder.httpclient

import zio.*
import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.api.{BeginUploadRequest, UploadInstruction, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.backoffice.http.api.*
import mpbuilder.backoffice.http.api.BackofficeApi.{path, seg}
import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
import mpbuilder.json.DomainCodecs.given
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** `BackofficeFacade` implemented over HTTP (`/api/v1/admin`). RBAC is enforced server-side. */
final class HttpBackofficeFacade(transport: HttpTransport, baseUrl: String) extends BackofficeFacade:

  private val http = new ApiCaller[BackofficeError](transport, baseUrl)
  import http.json

  override def loginStaff(
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): IO[BackofficeError, StaffAuthResult] =
    http.call[StaffAuthResult](
      "POST",
      path("auth", "login"),
      None,
      json(StaffLoginRequest(email = email, password = rawPassword))
    )

  override def validateStaffSession(token: SessionToken): IO[BackofficeError, StaffAuthResult] =
    http.call[StaffAuthResult]("GET", path("auth", "session"), Some(token), None)

  override def logoutStaff(token: SessionToken): UIO[Unit] =
    http.callUnit("POST", path("auth", "logout"), Some(token), None).ignore

  override def getDashboardSummary(token: SessionToken): IO[BackofficeError, BackofficeDashboardSummary] =
    http.call[BackofficeDashboardSummary]("GET", path("dashboard"), Some(token), None)

  override def listOrders(
      token: SessionToken,
      filter: OrderFilter
  ): IO[BackofficeError, List[OrderView]] =
    http.call[List[OrderView]]("POST", path("orders", "search"), Some(token), json(filter))

  override def getOrder(token: SessionToken, orderId: OrderId): IO[BackofficeError, OrderView] =
    http.call[OrderView]("GET", path("orders", seg(orderId.value)), Some(token), None)

  override def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call[OrderView](
      "POST",
      path("orders", seg(orderId.value), "accept"),
      Some(token),
      json(NoteRequest(note = note))
    )

  override def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    http.call[OrderView](
      "POST",
      path("orders", seg(orderId.value), "hold"),
      Some(token),
      json(ReasonRequest(reason = reason))
    )

  override def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call[OrderView](
      "POST",
      path("orders", seg(orderId.value), "resume"),
      Some(token),
      json(NoteRequest(note = note))
    )

  override def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call[OrderView](
      "POST",
      path("orders", seg(orderId.value), "advance"),
      Some(token),
      json(AdvanceStageRequest(target = target, note = note))
    )

  override def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call[OrderView](
      "POST",
      path("orders", seg(orderId.value), "payment", "confirm"),
      Some(token),
      json(NoteRequest(note = note))
    )

  override def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    http.call[OrderView](
      "POST",
      path("orders", seg(orderId.value), "payment", "status"),
      Some(token),
      json(PaymentStatusRequest(status = status, note = note))
    )

  override def editOrderLine(token: SessionToken, cmd: EditOrderLineCmd): IO[BackofficeError, OrderView] =
    http.call[OrderView]("POST", path("orders", "line-edits"), Some(token), json(cmd))

  override def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    http.call[OrderView](
      "POST",
      path("orders", seg(orderId.value), "cancel"),
      Some(token),
      json(ReasonRequest(reason = reason))
    )

  override def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    http
      .call[OrderView]("POST", path("orders", seg(orderId.value), "notes"), Some(token), json(TextRequest(text = text)))

  override def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[ArtworkSubmissionView]] =
    http.call[List[ArtworkSubmissionView]]("GET", path("orders", seg(orderId.value), "artwork"), Some(token), None)

  override def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call[ArtworkSubmissionView](
      "POST",
      path("artwork", seg(artworkId.value), "approve"),
      Some(token),
      json(ApproveArtworkRequest(overrideFailures = overrideFailures))
    )

  override def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call[ArtworkSubmissionView](
      "POST",
      path("artwork", seg(artworkId.value), "request-changes"),
      Some(token),
      json(TextRequest(text = notes))
    )

  override def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call[ArtworkSubmissionView](
      "POST",
      path("artwork", seg(artworkId.value), "reject"),
      Some(token),
      json(ReasonRequest(reason = reason))
    )

  override def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): IO[BackofficeError, UploadTicket] =
    http
      .call[UploadInstruction]("POST", path("uploads"), Some(token), json(BeginUploadRequest(purpose, fileName, size)))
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
        .call[UploadReceipt](
          "PUT",
          BackofficeApi.uploadPart(uploadId, part),
          Some(token),
          Some(RequestBody.Bytes(bytes))
        )
        .map(_.progress)
    }

  override def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call[ArtworkSubmissionView](
      "POST",
      path("orders", seg(orderId.value), "artwork", seg(artworkId.value), "revisions"),
      Some(token),
      json(payload)
    )

  override def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call[ArtworkSubmissionView](
      "POST",
      path("orders", seg(orderId.value), "artwork"),
      Some(token),
      json(StaffOrderLineArtworkRequest(lineIndex = lineIndex, componentKey = componentKey, payload = payload))
    )

  override def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): IO[BackofficeError, ArtworkSubmissionView] =
    http.call[ArtworkSubmissionView](
      "POST",
      path("orders", seg(orderId.value), "artwork", seg(artworkId.value), "preflight"),
      Some(token),
      None
    )

  override def getCatalog(token: SessionToken): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("GET", path("catalog"), Some(token), None)

  override def getRuleset(token: SessionToken): IO[BackofficeError, CompatibilityRuleset] =
    http.call[CompatibilityRuleset]("GET", path("catalog", "ruleset"), Some(token), None)

  override def upsertCategory(
      token: SessionToken,
      category: ProductCategory
  ): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("PUT", path("catalog", "categories"), Some(token), json(category))

  override def deleteCategory(token: SessionToken, id: CategoryId): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("DELETE", path("catalog", "categories", seg(id.value)), Some(token), None)

  override def upsertMaterial(
      token: SessionToken,
      material: Material
  ): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("PUT", path("catalog", "materials"), Some(token), json(material))

  override def deleteMaterial(token: SessionToken, id: MaterialId): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("DELETE", path("catalog", "materials", seg(id.value)), Some(token), None)

  override def upsertFinish(token: SessionToken, finish: Finish): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("PUT", path("catalog", "finishes"), Some(token), json(finish))

  override def deleteFinish(token: SessionToken, id: FinishId): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("DELETE", path("catalog", "finishes", seg(id.value)), Some(token), None)

  override def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("PUT", path("catalog", "printing-methods"), Some(token), json(method))

  override def deletePrintingMethod(
      token: SessionToken,
      id: PrintingMethodId
  ): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("DELETE", path("catalog", "printing-methods", seg(id.value)), Some(token), None)

  override def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("PUT", path("catalog", "showcases"), Some(token), json(listing))

  override def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): IO[BackofficeError, ProductCatalog] =
    http.call[ProductCatalog]("DELETE", path("catalog", "showcases", seg(categoryId.value)), Some(token), None)

  override def upsertRule(
      token: SessionToken,
      rule: CompatibilityRule
  ): IO[BackofficeError, CompatibilityRuleset] =
    http.call[CompatibilityRuleset]("PUT", path("catalog", "rules"), Some(token), json(rule))

  override def deleteRule(token: SessionToken, id: RuleId): IO[BackofficeError, CompatibilityRuleset] =
    http.call[CompatibilityRuleset]("DELETE", path("catalog", "rules", seg(id.value)), Some(token), None)

  override def listPricelists(token: SessionToken): IO[BackofficeError, List[Pricelist]] =
    http.call[List[Pricelist]]("GET", path("pricing", "pricelists"), Some(token), None)

  override def savePricelist(token: SessionToken, pricelist: Pricelist): IO[BackofficeError, Pricelist] =
    http.call[Pricelist]("PUT", path("pricing", "pricelists"), Some(token), json(pricelist))

  override def listAgreements(token: SessionToken): IO[BackofficeError, List[CustomerPriceAgreement]] =
    http.call[List[CustomerPriceAgreement]]("GET", path("pricing", "agreements"), Some(token), None)

  override def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): IO[BackofficeError, CustomerPriceAgreement] =
    http.call[CustomerPriceAgreement]("PUT", path("pricing", "agreements"), Some(token), json(agreement))

  override def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): IO[BackofficeError, Unit] =
    http.callUnit(
      "POST",
      path("pricing", "agreements", "delete"),
      Some(token),
      json(DeleteAgreementRequest(target = target, currency = currency))
    )

  override def listPromoCodes(token: SessionToken): IO[BackofficeError, List[PromoCode]] =
    http.call[List[PromoCode]]("GET", path("pricing", "promo-codes"), Some(token), None)

  override def savePromoCode(token: SessionToken, promo: PromoCode): IO[BackofficeError, PromoCode] =
    http.call[PromoCode]("PUT", path("pricing", "promo-codes"), Some(token), json(promo))

  override def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): IO[BackofficeError, PromoCode] =
    http.call[PromoCode](
      "POST",
      path("pricing", "promo-codes", seg(id.value), "active"),
      Some(token),
      json(ActiveRequest(active = active))
    )

  override def deletePromoCode(token: SessionToken, id: DiscountCodeId): IO[BackofficeError, Unit] =
    http.callUnit("DELETE", path("pricing", "promo-codes", seg(id.value)), Some(token), None)

  override def listCostSheets(token: SessionToken): IO[BackofficeError, List[ProductionCostSheet]] =
    http.call[List[ProductionCostSheet]]("GET", path("pricing", "cost-sheets"), Some(token), None)

  override def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): IO[BackofficeError, ProductionCostSheet] =
    http.call[ProductionCostSheet]("PUT", path("pricing", "cost-sheets"), Some(token), json(sheet))

  override def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): IO[BackofficeError, MarginSimulationResult] =
    http.call[MarginSimulationResult]("POST", path("pricing", "margin-simulation"), Some(token), json(cmd))

  override def listCustomers(
      token: SessionToken,
      filter: CustomerFilter
  ): IO[BackofficeError, List[CustomerView]] =
    http.call[List[CustomerView]]("POST", path("customers", "search"), Some(token), json(filter))

  override def getCustomerDetail(
      token: SessionToken,
      id: CustomerId
  ): IO[BackofficeError, CustomerDetailView] =
    http.call[CustomerDetailView]("GET", path("customers", seg(id.value)), Some(token), None)

  override def registerCustomer(
      token: SessionToken,
      cmd: RegisterCustomerCmd
  ): IO[BackofficeError, CustomerView] =
    http.call[CustomerView]("POST", path("customers"), Some(token), json(cmd))

  override def approveCustomer(token: SessionToken, id: CustomerId): IO[BackofficeError, CustomerView] =
    http.call[CustomerView]("POST", path("customers", seg(id.value), "approve"), Some(token), None)

  override def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    http.call[CustomerView](
      "POST",
      path("customers", seg(id.value), "suspend"),
      Some(token),
      json(ReasonRequest(reason = reason))
    )

  override def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    http.call[CustomerView](
      "POST",
      path("customers", seg(id.value), "deactivate"),
      Some(token),
      json(ReasonRequest(reason = reason))
    )

  override def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): IO[BackofficeError, CustomerView] =
    http
      .call[CustomerView]("POST", path("customers", seg(id.value), "tier"), Some(token), json(TierRequest(tier = tier)))

  override def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): IO[BackofficeError, CustomerView] =
    http.call[CustomerView]("POST", path("customers", seg(id.value), "payment-terms"), Some(token), json(terms))

  override def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): IO[BackofficeError, CustomerView] =
    http.call[CustomerView]("PUT", path("customers", "profile"), Some(token), json(cmd))

  override def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    http.call[CustomerView](
      "POST",
      path("customers", seg(id.value), "notes"),
      Some(token),
      json(TextRequest(text = text))
    )

  override def lookupCompany(token: SessionToken, query: String): IO[BackofficeError, RegisteredCompany] =
    http.call[RegisteredCompany]("GET", path("company-registry", seg(query)), Some(token), None)

  override def listStaffMembers(token: SessionToken): IO[BackofficeError, List[StaffMemberView]] =
    http.call[List[StaffMemberView]]("GET", path("staff"), Some(token), None)

  override def createStaffMember(
      token: SessionToken,
      cmd: CreateStaffCmd
  ): IO[BackofficeError, StaffMemberView] =
    http.call[StaffMemberView]("POST", path("staff"), Some(token), json(cmd))

  override def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): IO[BackofficeError, StaffMemberView] =
    http.call[StaffMemberView](
      "PUT",
      path("staff", seg(employeeId.value), "roles"),
      Some(token),
      json(RolesRequest(roles = roles))
    )

  override def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): IO[BackofficeError, StaffMemberView] =
    http.call[StaffMemberView](
      "POST",
      path("staff", seg(employeeId.value), "active"),
      Some(token),
      json(ActiveRequest(active = isActive))
    )

  override def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): IO[BackofficeError, Unit] =
    http.callUnit(
      "POST",
      path("staff", "password-reset"),
      Some(token),
      json(PasswordResetRequest(email = email, newPassword = newRawPassword))
    )

  override def getStoreDeliverySettings(
      token: SessionToken
  ): IO[BackofficeError, StoreDeliverySettingsView] =
    http.call[StoreDeliverySettingsView]("GET", path("settings", "delivery"), Some(token), None)

  override def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): IO[BackofficeError, List[ShopPickupLocation]] =
    http.call[List[ShopPickupLocation]]("PUT", path("settings", "pickup-locations"), Some(token), json(loc))

  override def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): IO[BackofficeError, List[ShopPickupLocation]] =
    http
      .call[List[ShopPickupLocation]]("DELETE", path("settings", "pickup-locations", seg(id.value)), Some(token), None)

  override def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): IO[BackofficeError, List[CourierServiceOption]] =
    http.call[List[CourierServiceOption]]("PUT", path("settings", "couriers"), Some(token), json(opt))

  override def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): IO[BackofficeError, List[CourierServiceOption]] =
    http.call[List[CourierServiceOption]](
      "DELETE",
      path("settings", "couriers", seg(currency.toString), seg(id.value)),
      Some(token),
      None
    )

  override def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): IO[BackofficeError, Map[Currency, BankAccountConfig]] =
    http.call[Map[Currency, BankAccountConfig]](
      "PUT",
      path("settings", "bank-accounts", seg(currency.toString)),
      Some(token),
      json(account)
    )

  // ── 4b. Manufacturing PDFs (Backoffice-Only) ───────────────────────────────

  override def listProductionProfiles(
      token: SessionToken
  ): IO[BackofficeError, List[ProductionProfile]] =
    http.call[List[ProductionProfile]]("GET", path("production-profiles"), Some(token))

  override def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[DesignSnapshot]] =
    http.call[List[DesignSnapshot]]("GET", path("orders", seg(orderId.value), "design-snapshots"), Some(token))

  override def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[ProductionOutput]] =
    http.call[List[ProductionOutput]]("GET", path("orders", seg(orderId.value), "production-outputs"), Some(token))

  override def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): IO[BackofficeError, ProductionOutput] =
    http.call[ProductionOutput](
      "POST",
      path("orders", seg(orderId.value), "production-outputs"),
      Some(token),
      json(GenerateProductionPdfRequest(snapshotId, profileId))
    )

  override def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): IO[BackofficeError, (ProductionFile, BlobContent)] =
    http.callBytes(BackofficeApi.productionFileDownload(outputId, role), Some(token)).map { resp =>
      val ct   = resp.contentType.flatMap(MediaType(_).toOption).getOrElse(MediaType.Pdf)
      val name = NonEmptyString.unsafe(resp.fileNameOpt.getOrElse(s"${outputId.value}-${role.fileSlug}.pdf"))
      val size = ByteSize.fromBytes(resp.bytes.length.toLong)
      val sha  = Sha256.digest(resp.bytes)
      val key  = BlobKey.unsafe(s"production/${outputId.value}/${role.fileSlug}.pdf")
      val file = ProductionFile(role, name, key, FileFormat.Pdf, size, sha)
      val blob = BlobContent(BlobInfo(key, ct, size), BlobStorage.streamOf(resp.bytes))
      (file, blob)
    }
