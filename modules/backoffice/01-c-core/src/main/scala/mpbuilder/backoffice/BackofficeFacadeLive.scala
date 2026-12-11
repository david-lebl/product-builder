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

/** The backoffice BFF implementation over the bounded contexts' public inbound ports, enforcing staff RBAC (see [[BackofficeFacade]]). */
final class BackofficeFacadeLive(
    catalogService: CatalogService,
    pricingService: PricingService,
    customerService: CustomerService,
    identityService: IdentityService,
    orderService: OrderService,
    checkoutOptionsService: CheckoutOptionsService,
    artworkService: ArtworkService,
    designService: DesignService,
    productionService: DesignProductionService,
    idSequence: IdSequence,
    companyRegistry: CompanyRegistry
) extends BackofficeFacade:

  private val AnyStaffRoles: Set[EmployeeRole] = EmployeeRole.values.toSet
  private val IntakeRoles: Set[EmployeeRole]   = Set(EmployeeRole.Operator, EmployeeRole.Manager, EmployeeRole.Admin)
  private val ManagerAdminRoles: Set[EmployeeRole] = Set(EmployeeRole.Manager, EmployeeRole.Admin)
  private val AdminOnlyRoles: Set[EmployeeRole]    = Set(EmployeeRole.Admin)

  private def authorize(
      token: SessionToken,
      allowedRoles: Set[EmployeeRole]
  ): EitherT[IO, BackofficeError, Principal.Employee] =
    for
      session <- identityService
        .validateSession(token)
        .leftMap(e => BackofficeError.Unauthenticated(e.message))
      emp <- session.employee.orFail(BackofficeError.NotAnEmployeeSession)
      _   <- Effects
        .failWhen(emp.roles.intersect(allowedRoles).isEmpty)(BackofficeError.Forbidden(allowedRoles, emp.roles))
    yield emp

  // ── 1. Staff Authentication ────────────────────────────────────────────────

  override def loginStaff(
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): EitherT[IO, BackofficeError, StaffAuthResult] =
    for
      session <- identityService
        .loginWithPassword(email, rawPassword)
        .leftMap(BackofficeError.IdentityFailure.apply)
      emp <- session.employee match
        case Some(e) => Effects.pure(e)
        case None => identityService.logout(session.token).liftE *> Effects.fail(BackofficeError.NotAnEmployeeSession)
    yield StaffAuthResult(session, emp)

  override def validateStaffSession(token: SessionToken): EitherT[IO, BackofficeError, StaffAuthResult] =
    for
      session <- identityService
        .validateSession(token)
        .leftMap(e => BackofficeError.Unauthenticated(e.message))
      emp <- session.employee.orFail(BackofficeError.NotAnEmployeeSession)
    yield StaffAuthResult(session, emp)

  override def logoutStaff(token: SessionToken): IO[Unit] =
    identityService.logout(token)

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────

  override def getDashboardSummary(token: SessionToken): EitherT[IO, BackofficeError, BackofficeDashboardSummary] =
    for
      _         <- authorize(token, AnyStaffRoles)
      orders    <- orderService.listOrders(OrderFilter()).liftE
      customers <- customerService.listCustomers(CustomerFilter()).liftE
      promos    <- pricingService.listPromoCodes.liftE
      catalog   <- catalogService.getCatalog.liftE
    yield
      val pendingCustomers = customers.filter(_.status == CustomerStatus.PendingApproval)
      BackofficeDashboardSummary(
        totalOrders = orders.size,
        ordersAwaitingIntake = orders.count(o =>
          o.status == OrderStatus.Placed ||
            o.status == OrderStatus.AwaitingPayment ||
            o.status == OrderStatus.Confirmed
        ),
        ordersAwaitingPayment = orders.count(_.status == OrderStatus.AwaitingPayment),
        ordersAccepted = orders.count(_.status == OrderStatus.Accepted),
        ordersInProduction = orders.count(_.status == OrderStatus.InProduction),
        ordersReadyForDispatch = orders.count(_.status == OrderStatus.ReadyForDispatch),
        ordersOnHold = orders.count(_.status.isInstanceOf[OrderStatus.OnHold]),
        ordersCompleted = orders.count(_.status == OrderStatus.Completed),
        pendingB2BCustomers = pendingCustomers.size,
        totalCustomers = customers.size,
        activePromoCodes = promos.count(_.isActive),
        catalogCategoryCount = catalog.categories.size,
        catalogMaterialCount = catalog.materials.size,
        recentOrders = orders.take(10),
        pendingCustomers = pendingCustomers
      )

  // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────

  override def listOrders(
      token: SessionToken,
      filter: OrderFilter
  ): EitherT[IO, BackofficeError, List[OrderView]] =
    authorize(token, AnyStaffRoles) *> orderService.listOrders(filter).liftE

  override def getOrder(token: SessionToken, orderId: OrderId): EitherT[IO, BackofficeError, OrderView] =
    authorize(token, AnyStaffRoles) *>
      orderService.getOrder(orderId).leftMap(BackofficeError.OrderFailure.apply)

  override def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .acceptOrder(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  override def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .putOnHold(orderId, emp.employeeId, Some(emp.displayName), reason)
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  override def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .resumeFromHold(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  override def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .advanceStage(orderId, target, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  override def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .confirmPaymentByStaff(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  override def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString]
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- orderService
        .markPaymentStatus(orderId, status, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  override def editOrderLine(
      token: SessionToken,
      cmd: EditOrderLineCmd
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles + EmployeeRole.Prepress)
      res <- orderService
        .editOrderLine(cmd, emp.employeeId, Some(emp.displayName))
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  override def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .cancelByStaff(orderId, emp.employeeId, Some(emp.displayName), reason)
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  override def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): EitherT[IO, BackofficeError, OrderView] =
    for
      emp <- authorize(token, AnyStaffRoles)
      res <- orderService
        .addInternalNote(orderId, emp.employeeId, Some(emp.displayName), text)
        .leftMap(BackofficeError.OrderFailure.apply)
    yield res

  // ── 4. Artwork Review ──────────────────────────────────────────────────────

  override def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[ArtworkSubmissionView]] =
    for
      _     <- authorize(token, AnyStaffRoles)
      order <- orderService.getOrder(orderId).leftMap(BackofficeError.OrderFailure.apply)
      byIdx <- order.lines.toList.zipWithIndex.traverse { case (_, idx) =>
        artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, idx))
      }.liftE
    yield byIdx.flatten

  override def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    for
      emp <- authorize(token, AnyStaffRoles)
      res <- artworkService
        .approve(artworkId, emp.employeeId, overrideFailures)
        .leftMap(BackofficeError.ArtworkFailure.apply)
    yield res

  override def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    authorize(token, AnyStaffRoles) *>
      artworkService.requestChanges(artworkId, notes).leftMap(BackofficeError.ArtworkFailure.apply)

  override def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    for
      emp <- authorize(token, AnyStaffRoles)
      res <- artworkService
        .reject(artworkId, emp.employeeId, reason)
        .leftMap(BackofficeError.ArtworkFailure.apply)
    yield res

  override def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): EitherT[IO, BackofficeError, UploadTicket] =
    for
      emp    <- authorize(token, AnyStaffRoles)
      ticket <- artworkService
        .beginUpload(BeginUploadCmd(UploadOwner.Staff(emp.employeeId), purpose, fileName, size, Uploader.Staff))
        .leftMap(BackofficeError.ArtworkFailure.apply)
    yield ticket

  override def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): EitherT[IO, BackofficeError, UploadProgress] =
    authorize(token, AnyStaffRoles).flatMap { emp =>
      artworkService
        .receiveUpload(uploadId, UploadOwner.Staff(emp.employeeId), part, body)
        .leftMap(BackofficeError.ArtworkFailure.apply)
    }

  override def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    for
      emp      <- authorize(token, AnyStaffRoles)
      order    <- orderService.getOrder(orderId).leftMap(BackofficeError.OrderFailure.apply)
      existing <- artworkService.getById(artworkId).leftMap(BackofficeError.ArtworkFailure.apply)
      lineOpt = existing.owner match
        case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
        case _                                 => None
      compOpt  = lineOpt.map(_.product.component(existing.componentKey))
      trimSize = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
      pageCnt  = payload.pageCount.getOrElse(existing.latestRevision.extractedSpecs.pageCount)
      req      = preflightRequirementFor(trimSize, pageCnt, lineOpt.map(_.product.bleed))
      updated <- artworkService
        .uploadRevision(
          UploadRevisionCmd(
            artworkId,
            payload.file,
            payload.extractedSpecs(trimSize, pageCnt),
            Some(req),
            Uploader.Staff,
            UploadOwner.Staff(emp.employeeId)
          )
        )
        .leftMap(BackofficeError.ArtworkFailure.apply)
    yield updated

  override def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    for
      emp   <- authorize(token, AnyStaffRoles)
      order <- orderService.getOrder(orderId).leftMap(BackofficeError.OrderFailure.apply)
      line  <- order.lines
        .lift(lineIndex)
        .orFail(
          BackofficeError.OrderFailure(OrderError.OrderLineNotFound(orderId, OrderLineId.unsafe(s"index-$lineIndex")))
        )
      existingList <- artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, lineIndex)).liftE
      existingOpt = existingList.find(_.componentKey == componentKey)
      res <- existingOpt match
        case Some(existing) if !existing.status.isInstanceOf[ArtworkStatus.OperatorApproved] =>
          uploadStaffArtworkRevision(token, orderId, existing.id, payload)
        case _ =>
          val comp     = line.product.component(componentKey)
          val trimSize = comp.finishedSize
          val pageCnt  = payload.pageCount.getOrElse(line.product.expectedArtworkPages(componentKey))
          val req      = preflightRequirementFor(trimSize, pageCnt, Some(line.product.bleed))
          for
            now <- Effects.now.liftE
            rnd <- IO(scala.util.Random.nextInt(8999) + 1000).liftE
            artId = ArtworkId.unsafe(s"art-staff-${now.toEpochMilli}-$rnd")
            view <- artworkService
              .upload(
                UploadArtworkCmd(
                  artworkId = artId,
                  owner = ArtworkOwner.OrderLineRef(orderId, lineIndex),
                  componentKey = componentKey,
                  file = payload.file,
                  extractedSpecs = payload.extractedSpecs(trimSize, pageCnt),
                  requirement = Some(req),
                  uploader = Uploader.Staff,
                  uploadedBy = UploadOwner.Staff(emp.employeeId)
                )
              )
              .leftMap(BackofficeError.ArtworkFailure.apply)
            _ <- orderService
              .attachArtwork(orderId, lineIndex, componentKey, artId)
              .leftMap(BackofficeError.OrderFailure.apply)
          yield view
    yield res

  override def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): EitherT[IO, BackofficeError, ArtworkSubmissionView] =
    for
      _        <- authorize(token, AnyStaffRoles)
      order    <- orderService.getOrder(orderId).leftMap(BackofficeError.OrderFailure.apply)
      existing <- artworkService.getById(artworkId).leftMap(BackofficeError.ArtworkFailure.apply)
      lineOpt = existing.owner match
        case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
        case _                                 => None
      compOpt  = lineOpt.map(_.product.component(existing.componentKey))
      trimSize = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
      pageCnt  = lineOpt
        .map(_.product.expectedArtworkPages(existing.componentKey))
        .getOrElse(existing.latestRevision.extractedSpecs.pageCount)
      req = preflightRequirementFor(trimSize, pageCnt, lineOpt.map(_.product.bleed))
      updated <- artworkService.runPreflight(artworkId, req).leftMap(BackofficeError.ArtworkFailure.apply)
    yield updated

  /** Preflight requirement for an order-line artwork; the bleed is the ordered one (3 mm when the artwork has no line). */
  private def preflightRequirementFor(
      trimSize: Dimension2D,
      pageCount: Int,
      orderedBleed: Option[NonNegativeMm]
  ): PreflightRequirement =
    val isLargeFormat = trimSize.width.value >= BigDecimal(400) || trimSize.height.value >= BigDecimal(400)
    PreflightRequirement(
      expectedTrimSize = trimSize,
      requiredBleed = orderedBleed.getOrElse(NonNegativeMm.unsafe(3)),
      minResolutionDpi = if isLargeFormat then 150 else 300,
      expectedPageCount = Some(pageCount)
    )

  // ── 5. Catalog Management ──────────────────────────────────────────────────

  override def getCatalog(token: SessionToken): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, AnyStaffRoles) *> catalogService.getCatalog.liftE

  override def getRuleset(token: SessionToken): EitherT[IO, BackofficeError, CompatibilityRuleset] =
    authorize(token, AnyStaffRoles) *> catalogService.getRuleset.liftE

  override def upsertCategory(
      token: SessionToken,
      category: ProductCategory
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertCategory(category).leftMap(BackofficeError.CatalogFailure.apply)

  override def deleteCategory(token: SessionToken, id: CategoryId): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteCategory(id).leftMap(BackofficeError.CatalogFailure.apply)

  override def upsertMaterial(
      token: SessionToken,
      material: Material
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertMaterial(material).leftMap(BackofficeError.CatalogFailure.apply)

  override def deleteMaterial(token: SessionToken, id: MaterialId): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteMaterial(id).leftMap(BackofficeError.CatalogFailure.apply)

  override def upsertFinish(token: SessionToken, finish: Finish): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertFinish(finish).leftMap(BackofficeError.CatalogFailure.apply)

  override def deleteFinish(token: SessionToken, id: FinishId): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteFinish(id).leftMap(BackofficeError.CatalogFailure.apply)

  override def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertPrintingMethod(method).leftMap(BackofficeError.CatalogFailure.apply)

  override def deletePrintingMethod(
      token: SessionToken,
      id: PrintingMethodId
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deletePrintingMethod(id).leftMap(BackofficeError.CatalogFailure.apply)

  override def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertShowcaseListing(listing).leftMap(BackofficeError.CatalogFailure.apply)

  override def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): EitherT[IO, BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteShowcaseListing(categoryId).leftMap(BackofficeError.CatalogFailure.apply)

  override def upsertRule(
      token: SessionToken,
      rule: CompatibilityRule
  ): EitherT[IO, BackofficeError, CompatibilityRuleset] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertRule(rule).leftMap(BackofficeError.CatalogFailure.apply)

  override def deleteRule(token: SessionToken, id: RuleId): EitherT[IO, BackofficeError, CompatibilityRuleset] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteRule(id).leftMap(BackofficeError.CatalogFailure.apply)

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────

  override def listPricelists(token: SessionToken): EitherT[IO, BackofficeError, List[Pricelist]] =
    authorize(token, AnyStaffRoles) *> pricingService.listPricelists.liftE

  override def savePricelist(token: SessionToken, pricelist: Pricelist): EitherT[IO, BackofficeError, Pricelist] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.savePricelist(pricelist).leftMap(BackofficeError.PricingFailure.apply)

  override def listAgreements(token: SessionToken): EitherT[IO, BackofficeError, List[CustomerPriceAgreement]] =
    authorize(token, AnyStaffRoles) *> pricingService.listAgreements.liftE

  override def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): EitherT[IO, BackofficeError, CustomerPriceAgreement] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.saveAgreement(agreement).leftMap(BackofficeError.PricingFailure.apply)

  override def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): EitherT[IO, BackofficeError, Unit] =
    authorize(token, ManagerAdminRoles) *> pricingService.deleteAgreement(target, currency).liftE

  override def listPromoCodes(token: SessionToken): EitherT[IO, BackofficeError, List[PromoCode]] =
    authorize(token, AnyStaffRoles) *> pricingService.listPromoCodes.liftE

  override def savePromoCode(token: SessionToken, promo: PromoCode): EitherT[IO, BackofficeError, PromoCode] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.savePromoCode(promo).leftMap(BackofficeError.PricingFailure.apply)

  override def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): EitherT[IO, BackofficeError, PromoCode] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.setPromoCodeActive(id, active).leftMap(BackofficeError.PricingFailure.apply)

  override def deletePromoCode(token: SessionToken, id: DiscountCodeId): EitherT[IO, BackofficeError, Unit] =
    authorize(token, ManagerAdminRoles) *> pricingService.deletePromoCode(id).liftE

  override def listCostSheets(token: SessionToken): EitherT[IO, BackofficeError, List[ProductionCostSheet]] =
    authorize(token, AnyStaffRoles) *> pricingService.listCostSheets.liftE

  override def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): EitherT[IO, BackofficeError, ProductionCostSheet] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.saveCostSheet(sheet).leftMap(BackofficeError.PricingFailure.apply)

  override def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): EitherT[IO, BackofficeError, MarginSimulationResult] =
    for
      _      <- authorize(token, AnyStaffRoles)
      cat    <- catalogService.getCategory(cmd.categoryId).leftMap(BackofficeError.CatalogFailure.apply)
      preset <- (cat.presets
        .find(_.id == cmd.presetId))
        .orFail(BackofficeError.PresetNotFound(cmd.categoryId, cmd.presetId))
      specs  = preset.defaultSpecs.copy(quantity = cmd.quantity)
      cfgCmd = ConfigureProductCmd(
        configurationId = ConfigurationId.unsafe(s"sim-${cmd.presetId.value}-${cmd.quantity.value}"),
        categoryId = cmd.categoryId,
        components = preset.components.map { cp =>
          ComponentSelection(
            key = cp.key,
            materialId = cp.materialId,
            printingMethodId = cp.printingMethodId,
            inkConfiguration = cp.inkConfiguration,
            finishes = cp.finishes
          )
        },
        specs = specs
      )
      cfgRes <- catalogService.configure(cfgCmd).leftMap(BackofficeError.CatalogFailure.apply)
      subject = toPricingSubject(cfgRes.product, cmd.speed)
      qCmd    = PriceQuoteCmd(
        quoteId = QuoteId.unsafe(s"sim-q-${cmd.presetId.value}"),
        subject = subject,
        currency = cmd.currency,
        customerId = cmd.customerId,
        customerTier = cmd.customerTier,
        promoCode = cmd.promoCode
      )
      quote  <- pricingService.quote(qCmd).leftMap(BackofficeError.PricingFailure.apply)
      margin <- pricingService.analyzeMargin(qCmd).leftMap(BackofficeError.PricingFailure.apply)
      sheets = subject.components.map(_.sheetsUsed).sum
    yield MarginSimulationResult(quote, margin, sheets)

  // ── 7. Customer Management ─────────────────────────────────────────────────

  override def listCustomers(
      token: SessionToken,
      filter: CustomerFilter
  ): EitherT[IO, BackofficeError, List[CustomerView]] =
    authorize(token, AnyStaffRoles) *> customerService.listCustomers(filter).liftE

  override def getCustomerDetail(
      token: SessionToken,
      id: CustomerId
  ): EitherT[IO, BackofficeError, CustomerDetailView] =
    for
      _          <- authorize(token, AnyStaffRoles)
      customer   <- customerService.getById(id).leftMap(BackofficeError.CustomerFailure.apply)
      orders     <- orderService.listOrdersByCustomer(id).liftE
      agreements <- pricingService.listAgreements
        .map(_.filter(_.target == AgreementTarget.SpecificCustomer(id)))
        .liftE
      artLists <- orders.traverse { ord =>
        ord.lines.toList.zipWithIndex
          .traverse { case (line, idx) =>
            artworkService.listByOwner(ArtworkOwner.OrderLineRef(ord.id, idx)).map { arts =>
              arts.map { art =>
                CustomerArtworkEntry(
                  artwork = art,
                  orderId = ord.id,
                  orderNumber = ord.orderNumber,
                  orderStatus = ord.status,
                  lineIndex = idx,
                  productName = line.product.categoryName
                )
              }
            }
          }
          .map(_.flatten)
      }.liftE
      allArtworks = artLists.flatten.sortBy(_.artwork.createdAt)(using Ordering[java.time.Instant].reverse)
    yield CustomerDetailView(customer, orders, agreements, allArtworks)

  override def registerCustomer(
      token: SessionToken,
      cmd: RegisterCustomerCmd
  ): EitherT[IO, BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles) *>
      customerService.register(cmd).leftMap(BackofficeError.CustomerFailure.apply)

  override def lookupCompany(token: SessionToken, query: String): EitherT[IO, BackofficeError, RegisteredCompany] =
    authorize(token, AnyStaffRoles) *>
      CompanyRegistry.lookupQuery(companyRegistry, query).leftMap(BackofficeError.CompanyLookupFailure.apply)

  override def approveCustomer(token: SessionToken, id: CustomerId): EitherT[IO, BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .approve(id, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .leftMap(BackofficeError.CustomerFailure.apply)
    yield res

  override def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .suspend(id, reason, Some(emp.employeeId), Some(emp.displayName))
        .leftMap(BackofficeError.CustomerFailure.apply)
    yield res

  override def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .deactivate(id, reason, Some(emp.employeeId), Some(emp.displayName))
        .leftMap(BackofficeError.CustomerFailure.apply)
    yield res

  override def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): EitherT[IO, BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .changeTier(id, tier, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .leftMap(BackofficeError.CustomerFailure.apply)
    yield res

  override def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): EitherT[IO, BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .grantPaymentTerms(id, terms, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .leftMap(BackofficeError.CustomerFailure.apply)
    yield res

  override def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): EitherT[IO, BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .updateProfile(cmd.copy(actor = CustomerActor.Employee(emp.employeeId, Some(emp.displayName))))
        .leftMap(BackofficeError.CustomerFailure.apply)
    yield res

  override def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): EitherT[IO, BackofficeError, CustomerView] =
    for
      emp <- authorize(token, AnyStaffRoles)
      res <- customerService
        .addNote(id, text, Some(emp.employeeId), Some(emp.displayName))
        .leftMap(BackofficeError.CustomerFailure.apply)
    yield res

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────

  override def listStaffMembers(token: SessionToken): EitherT[IO, BackofficeError, List[StaffMemberView]] =
    authorize(token, ManagerAdminRoles) *> identityService.listStaffMembers.liftE

  override def createStaffMember(
      token: SessionToken,
      cmd: CreateStaffCmd
  ): EitherT[IO, BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles) *>
      identityService.createStaffMember(cmd).leftMap(BackofficeError.IdentityFailure.apply)

  override def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): EitherT[IO, BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles) *>
      identityService.updateStaffRoles(employeeId, roles).leftMap(BackofficeError.IdentityFailure.apply)

  override def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): EitherT[IO, BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles) *>
      identityService.setStaffActive(employeeId, isActive).leftMap(BackofficeError.IdentityFailure.apply)

  override def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): EitherT[IO, BackofficeError, Unit] =
    authorize(token, AdminOnlyRoles) *>
      identityService.resetPassword(email, newRawPassword).leftMap(BackofficeError.IdentityFailure.apply)

  override def getStoreDeliverySettings(
      token: SessionToken
  ): EitherT[IO, BackofficeError, StoreDeliverySettingsView] =
    for
      _        <- authorize(token, AnyStaffRoles)
      pickups  <- checkoutOptionsService.listAllPickupLocations.liftE
      couriers <- checkoutOptionsService.listAllCourierOptions.liftE
      banks    <- checkoutOptionsService.listBankAccounts.liftE
    yield StoreDeliverySettingsView(
      pickupLocations = pickups,
      couriersByCurrency = couriers.groupBy(_.currency),
      bankAccounts = banks
    )

  override def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): EitherT[IO, BackofficeError, List[ShopPickupLocation]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.upsertPickupLocation(loc).liftE *>
      checkoutOptionsService.listAllPickupLocations.liftE

  override def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): EitherT[IO, BackofficeError, List[ShopPickupLocation]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.deletePickupLocation(id).liftE *>
      checkoutOptionsService.listAllPickupLocations.liftE

  override def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): EitherT[IO, BackofficeError, List[CourierServiceOption]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.upsertCourierOption(opt).liftE *>
      checkoutOptionsService.listAllCourierOptions.map(_.filter(_.currency == opt.currency)).liftE

  override def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): EitherT[IO, BackofficeError, List[CourierServiceOption]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.deleteCourierOption(id, currency).liftE *>
      checkoutOptionsService.listAllCourierOptions.map(_.filter(_.currency == currency)).liftE

  override def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): EitherT[IO, BackofficeError, Map[Currency, BankAccountConfig]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.upsertBankAccount(currency, account).liftE *>
      checkoutOptionsService.listBankAccounts.liftE

  // ── 4b. Manufacturing PDFs (Backoffice-Only) ───────────────────────────────

  override def listProductionProfiles(
      token: SessionToken
  ): EitherT[IO, BackofficeError, List[ProductionProfile]] =
    authorize(token, AnyStaffRoles).as(productionService.listProfiles)

  override def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[DesignSnapshot]] =
    authorize(token, AnyStaffRoles) *>
      orderService.getOrder(orderId).leftMap(BackofficeError.OrderFailure.apply) *>
      designService.listSnapshotsByOrder(orderId).liftE

  override def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): EitherT[IO, BackofficeError, List[ProductionOutput]] =
    authorize(token, AnyStaffRoles) *>
      orderService.getOrder(orderId).leftMap(BackofficeError.OrderFailure.apply) *>
      productionService.listByOrder(orderId).liftE

  override def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): EitherT[IO, BackofficeError, ProductionOutput] =
    for
      emp   <- authorize(token, AnyStaffRoles)
      order <- orderService.getOrder(orderId).leftMap(BackofficeError.OrderFailure.apply)
      snap  <- designService.getSnapshot(snapshotId).leftMap(BackofficeError.DesignFailure.apply)
      _     <- Effects.failUnless(snap.orderId == order.id)(
        BackofficeError.DesignFailure(DesignError.SnapshotNotFound(snapshotId))
      )
      outId <- idSequence.next.map(n => ProductionOutputId.unsafe(s"pout-$n")).liftE
      hasWhite = order.lines
        .lift(snap.lineIndex)
        .exists(
          _.product
            .component(snap.componentKey)
            .ink
            .exists(i =>
              i.front.specialInks.contains(SideInkSnapshot.SpecialInk.White) ||
                i.back.specialInks.contains(SideInkSnapshot.SpecialInk.White)
            )
        )
      output <- productionService
        .generate(
          GenerateProductionPdfCmd(
            outputId = outId,
            snapshotId = snap.id,
            profileId = profileId,
            requestedBy = Some(emp.employeeId),
            includeWhiteUnderprint = hasWhite
          )
        )
        .leftMap(BackofficeError.DesignFailure.apply)
    yield output

  override def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): EitherT[IO, BackofficeError, (ProductionFile, BlobContent)] =
    authorize(token, AnyStaffRoles) *>
      productionService.openFile(outputId, role).leftMap(BackofficeError.DesignFailure.apply)

  // ── Internal pure translator for Margin Simulation ─────────────────────────

  private def toPricingSubject(product: ConfiguredProduct, speed: ManufacturingSpeed): PricingSubject =
    val pricingComponents = product.components.map { comp =>
      val (stockFormatId, sheetsUsed, cutsPerSheet) = comp.geometry.imposition match
        case ImpositionResult.SheetImposition(fmtId, _, _, sheets, cuts, _) => (Some(fmtId), sheets, cuts)
        case ImpositionResult.RollImposition(fmtId, _, _, _, _)             => (Some(fmtId), 0, 0)
        case ImpositionResult.DiscreteUnit(_)                               => (None, 0, 0)

      val pricingFinishes = comp.finishes.map { sf =>
        val (discreteParam, linearMeters) = sf.params match
          case Some(FinishParams.Scoring(cnt))       => (Some(cnt), None)
          case Some(FinishParams.Grommets(sp))       => (Some(sp), None)
          case Some(FinishParams.Perforation(p))     => (Some(p), None)
          case Some(FinishParams.RoundCorners(c, _)) => (Some(c), None)
          case Some(FinishParams.LinearLength(m))    => (None, Some(m))
          case _                                     => (None, None)

        PricingFinish(
          finishId = sf.id,
          finishTypeKey = sf.finishType.toString,
          sideMultiplier = sf.sideMultiplier,
          discreteParam = discreteParam,
          linearMeters = linearMeters
        )
      }

      PricingComponent(
        key = comp.key,
        materialId = comp.material.id,
        stockFormatId = stockFormatId,
        printingMethodId = comp.print.map(_.printingMethod.id),
        printingProcessKey = comp.print.map(_.printingMethod.processType.toString),
        inkKey = comp.print.map(p => InkBillingKey(p.ink.front.notation, p.ink.back.notation)),
        unitsPerProduct = comp.geometry.unitsPerProduct,
        totalFlatUnits = comp.geometry.totalFlatUnits,
        sheetsUsed = sheetsUsed,
        guillotineCutsPerSheet = cutsPerSheet,
        areaPerUnitSqM = comp.geometry.areaPerUnitSqM,
        perimeterPerUnitM = comp.geometry.perimeterPerUnitM,
        finishes = pricingFinishes
      )
    }

    PricingSubject(
      categoryId = product.categoryId,
      quantity = product.specs.quantity,
      versionCount = product.specs.versionCount,
      components = pricingComponents,
      foldKey = product.specs.dimensions.foldTypeOpt.map(_.toString),
      bindingKey = product.specs.binding.map(_.method.toString),
      speed = speed
    )

object BackofficeFacadeLive:
  def make(
      catalog: CatalogService,
      pricing: PricingService,
      customers: CustomerService,
      identity: IdentityService,
      orders: OrderService,
      checkoutOptions: CheckoutOptionsService,
      artwork: ArtworkService,
      designs: DesignService,
      production: DesignProductionService,
      idSequence: IdSequence,
      companyRegistry: CompanyRegistry
  ): BackofficeFacade =
    new BackofficeFacadeLive(
      catalog,
      pricing,
      customers,
      identity,
      orders,
      checkoutOptions,
      artwork,
      designs,
      production,
      idSequence,
      companyRegistry
    )
