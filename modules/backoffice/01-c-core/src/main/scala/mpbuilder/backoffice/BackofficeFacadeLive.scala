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
  ): IO[BackofficeError, Principal.Employee] =
    for
      session <- identityService
        .validateSession(token)
        .mapError(e => BackofficeError.Unauthenticated(e.message))
      emp <- session.employee.orFail(BackofficeError.NotAnEmployeeSession)
      _   <- Effects
        .failWhen(emp.roles.intersect(allowedRoles).isEmpty)(BackofficeError.Forbidden(allowedRoles, emp.roles))
    yield emp

  // ── 1. Staff Authentication ────────────────────────────────────────────────

  override def loginStaff(
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): IO[BackofficeError, StaffAuthResult] =
    for
      session <- identityService
        .loginWithPassword(email, rawPassword)
        .mapError(BackofficeError.IdentityFailure.apply)
      emp <- session.employee match
        case Some(e) => ZIO.succeed(e)
        case None    => identityService.logout(session.token) *> ZIO.fail(BackofficeError.NotAnEmployeeSession)
    yield StaffAuthResult(session, emp)

  override def validateStaffSession(token: SessionToken): IO[BackofficeError, StaffAuthResult] =
    for
      session <- identityService
        .validateSession(token)
        .mapError(e => BackofficeError.Unauthenticated(e.message))
      emp <- session.employee.orFail(BackofficeError.NotAnEmployeeSession)
    yield StaffAuthResult(session, emp)

  override def logoutStaff(token: SessionToken): UIO[Unit] =
    identityService.logout(token)

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────

  override def getDashboardSummary(token: SessionToken): IO[BackofficeError, BackofficeDashboardSummary] =
    for
      _         <- authorize(token, AnyStaffRoles)
      orders    <- orderService.listOrders(OrderFilter())
      customers <- customerService.listCustomers(CustomerFilter())
      promos    <- pricingService.listPromoCodes
      catalog   <- catalogService.getCatalog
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
  ): IO[BackofficeError, List[OrderView]] =
    authorize(token, AnyStaffRoles) *> orderService.listOrders(filter)

  override def getOrder(token: SessionToken, orderId: OrderId): IO[BackofficeError, OrderView] =
    authorize(token, AnyStaffRoles) *>
      orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply)

  override def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .acceptOrder(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  override def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .putOnHold(orderId, emp.employeeId, Some(emp.displayName), reason)
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  override def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .resumeFromHold(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  override def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .advanceStage(orderId, target, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  override def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .confirmPaymentByStaff(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  override def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString]
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- orderService
        .markPaymentStatus(orderId, status, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  override def editOrderLine(
      token: SessionToken,
      cmd: EditOrderLineCmd
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles + EmployeeRole.Prepress)
      res <- orderService
        .editOrderLine(cmd, emp.employeeId, Some(emp.displayName))
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  override def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, IntakeRoles)
      res <- orderService
        .cancelByStaff(orderId, emp.employeeId, Some(emp.displayName), reason)
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  override def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): IO[BackofficeError, OrderView] =
    for
      emp <- authorize(token, AnyStaffRoles)
      res <- orderService
        .addInternalNote(orderId, emp.employeeId, Some(emp.displayName), text)
        .mapError(BackofficeError.OrderFailure.apply)
    yield res

  // ── 4. Artwork Review ──────────────────────────────────────────────────────

  override def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[ArtworkSubmissionView]] =
    for
      _     <- authorize(token, AnyStaffRoles)
      order <- orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply)
      byIdx <- Effects.traverse(order.lines.toList.zipWithIndex) { case (_, idx) =>
        artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, idx))
      }
    yield byIdx.flatten

  override def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean
  ): IO[BackofficeError, ArtworkSubmissionView] =
    for
      emp <- authorize(token, AnyStaffRoles)
      res <- artworkService
        .approve(artworkId, emp.employeeId, overrideFailures)
        .mapError(BackofficeError.ArtworkFailure.apply)
    yield res

  override def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): IO[BackofficeError, ArtworkSubmissionView] =
    authorize(token, AnyStaffRoles) *>
      artworkService.requestChanges(artworkId, notes).mapError(BackofficeError.ArtworkFailure.apply)

  override def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): IO[BackofficeError, ArtworkSubmissionView] =
    for
      emp <- authorize(token, AnyStaffRoles)
      res <- artworkService
        .reject(artworkId, emp.employeeId, reason)
        .mapError(BackofficeError.ArtworkFailure.apply)
    yield res

  override def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): IO[BackofficeError, UploadTicket] =
    for
      emp    <- authorize(token, AnyStaffRoles)
      ticket <- artworkService
        .beginUpload(BeginUploadCmd(UploadOwner.Staff(emp.employeeId), purpose, fileName, size, Uploader.Staff))
        .mapError(BackofficeError.ArtworkFailure.apply)
    yield ticket

  override def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): IO[BackofficeError, UploadProgress] =
    authorize(token, AnyStaffRoles).flatMap { emp =>
      artworkService
        .receiveUpload(uploadId, UploadOwner.Staff(emp.employeeId), part, body)
        .mapError(BackofficeError.ArtworkFailure.apply)
    }

  override def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): IO[BackofficeError, ArtworkSubmissionView] =
    for
      emp      <- authorize(token, AnyStaffRoles)
      order    <- orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply)
      existing <- artworkService.getById(artworkId).mapError(BackofficeError.ArtworkFailure.apply)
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
        .mapError(BackofficeError.ArtworkFailure.apply)
    yield updated

  override def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): IO[BackofficeError, ArtworkSubmissionView] =
    for
      emp   <- authorize(token, AnyStaffRoles)
      order <- orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply)
      line  <- order.lines
        .lift(lineIndex)
        .orFail(
          BackofficeError.OrderFailure(OrderError.OrderLineNotFound(orderId, OrderLineId.unsafe(s"index-$lineIndex")))
        )
      existingList <- artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, lineIndex))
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
            now <- Effects.now
            rnd <- Random.nextIntBounded(8999).map(_ + 1000)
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
              .mapError(BackofficeError.ArtworkFailure.apply)
            _ <- orderService
              .attachArtwork(orderId, lineIndex, componentKey, artId)
              .mapError(BackofficeError.OrderFailure.apply)
          yield view
    yield res

  override def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): IO[BackofficeError, ArtworkSubmissionView] =
    for
      _        <- authorize(token, AnyStaffRoles)
      order    <- orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply)
      existing <- artworkService.getById(artworkId).mapError(BackofficeError.ArtworkFailure.apply)
      lineOpt = existing.owner match
        case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
        case _                                 => None
      compOpt  = lineOpt.map(_.product.component(existing.componentKey))
      trimSize = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
      pageCnt  = lineOpt
        .map(_.product.expectedArtworkPages(existing.componentKey))
        .getOrElse(existing.latestRevision.extractedSpecs.pageCount)
      req = preflightRequirementFor(trimSize, pageCnt, lineOpt.map(_.product.bleed))
      updated <- artworkService.runPreflight(artworkId, req).mapError(BackofficeError.ArtworkFailure.apply)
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

  override def getCatalog(token: SessionToken): IO[BackofficeError, ProductCatalog] =
    authorize(token, AnyStaffRoles) *> catalogService.getCatalog

  override def getRuleset(token: SessionToken): IO[BackofficeError, CompatibilityRuleset] =
    authorize(token, AnyStaffRoles) *> catalogService.getRuleset

  override def upsertCategory(
      token: SessionToken,
      category: ProductCategory
  ): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertCategory(category).mapError(BackofficeError.CatalogFailure.apply)

  override def deleteCategory(token: SessionToken, id: CategoryId): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteCategory(id).mapError(BackofficeError.CatalogFailure.apply)

  override def upsertMaterial(
      token: SessionToken,
      material: Material
  ): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertMaterial(material).mapError(BackofficeError.CatalogFailure.apply)

  override def deleteMaterial(token: SessionToken, id: MaterialId): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteMaterial(id).mapError(BackofficeError.CatalogFailure.apply)

  override def upsertFinish(token: SessionToken, finish: Finish): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertFinish(finish).mapError(BackofficeError.CatalogFailure.apply)

  override def deleteFinish(token: SessionToken, id: FinishId): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteFinish(id).mapError(BackofficeError.CatalogFailure.apply)

  override def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertPrintingMethod(method).mapError(BackofficeError.CatalogFailure.apply)

  override def deletePrintingMethod(
      token: SessionToken,
      id: PrintingMethodId
  ): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deletePrintingMethod(id).mapError(BackofficeError.CatalogFailure.apply)

  override def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertShowcaseListing(listing).mapError(BackofficeError.CatalogFailure.apply)

  override def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): IO[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteShowcaseListing(categoryId).mapError(BackofficeError.CatalogFailure.apply)

  override def upsertRule(
      token: SessionToken,
      rule: CompatibilityRule
  ): IO[BackofficeError, CompatibilityRuleset] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.upsertRule(rule).mapError(BackofficeError.CatalogFailure.apply)

  override def deleteRule(token: SessionToken, id: RuleId): IO[BackofficeError, CompatibilityRuleset] =
    authorize(token, ManagerAdminRoles) *>
      catalogService.deleteRule(id).mapError(BackofficeError.CatalogFailure.apply)

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────

  override def listPricelists(token: SessionToken): IO[BackofficeError, List[Pricelist]] =
    authorize(token, AnyStaffRoles) *> pricingService.listPricelists

  override def savePricelist(token: SessionToken, pricelist: Pricelist): IO[BackofficeError, Pricelist] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.savePricelist(pricelist).mapError(BackofficeError.PricingFailure.apply)

  override def listAgreements(token: SessionToken): IO[BackofficeError, List[CustomerPriceAgreement]] =
    authorize(token, AnyStaffRoles) *> pricingService.listAgreements

  override def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): IO[BackofficeError, CustomerPriceAgreement] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.saveAgreement(agreement).mapError(BackofficeError.PricingFailure.apply)

  override def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): IO[BackofficeError, Unit] =
    authorize(token, ManagerAdminRoles) *> pricingService.deleteAgreement(target, currency)

  override def listPromoCodes(token: SessionToken): IO[BackofficeError, List[PromoCode]] =
    authorize(token, AnyStaffRoles) *> pricingService.listPromoCodes

  override def savePromoCode(token: SessionToken, promo: PromoCode): IO[BackofficeError, PromoCode] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.savePromoCode(promo).mapError(BackofficeError.PricingFailure.apply)

  override def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): IO[BackofficeError, PromoCode] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.setPromoCodeActive(id, active).mapError(BackofficeError.PricingFailure.apply)

  override def deletePromoCode(token: SessionToken, id: DiscountCodeId): IO[BackofficeError, Unit] =
    authorize(token, ManagerAdminRoles) *> pricingService.deletePromoCode(id)

  override def listCostSheets(token: SessionToken): IO[BackofficeError, List[ProductionCostSheet]] =
    authorize(token, AnyStaffRoles) *> pricingService.listCostSheets

  override def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): IO[BackofficeError, ProductionCostSheet] =
    authorize(token, ManagerAdminRoles) *>
      pricingService.saveCostSheet(sheet).mapError(BackofficeError.PricingFailure.apply)

  override def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): IO[BackofficeError, MarginSimulationResult] =
    for
      _      <- authorize(token, AnyStaffRoles)
      cat    <- catalogService.getCategory(cmd.categoryId).mapError(BackofficeError.CatalogFailure.apply)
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
      cfgRes <- catalogService.configure(cfgCmd).mapError(BackofficeError.CatalogFailure.apply)
      subject = toPricingSubject(cfgRes.product, cmd.speed)
      qCmd    = PriceQuoteCmd(
        quoteId = QuoteId.unsafe(s"sim-q-${cmd.presetId.value}"),
        subject = subject,
        currency = cmd.currency,
        customerId = cmd.customerId,
        customerTier = cmd.customerTier,
        promoCode = cmd.promoCode
      )
      quote  <- pricingService.quote(qCmd).mapError(BackofficeError.PricingFailure.apply)
      margin <- pricingService.analyzeMargin(qCmd).mapError(BackofficeError.PricingFailure.apply)
      sheets = subject.components.map(_.sheetsUsed).sum
    yield MarginSimulationResult(quote, margin, sheets)

  // ── 7. Customer Management ─────────────────────────────────────────────────

  override def listCustomers(
      token: SessionToken,
      filter: CustomerFilter
  ): IO[BackofficeError, List[CustomerView]] =
    authorize(token, AnyStaffRoles) *> customerService.listCustomers(filter)

  override def getCustomerDetail(
      token: SessionToken,
      id: CustomerId
  ): IO[BackofficeError, CustomerDetailView] =
    for
      _          <- authorize(token, AnyStaffRoles)
      customer   <- customerService.getById(id).mapError(BackofficeError.CustomerFailure.apply)
      orders     <- orderService.listOrdersByCustomer(id)
      agreements <- pricingService.listAgreements.map(
        _.filter(_.target == AgreementTarget.SpecificCustomer(id))
      )
      artLists <- Effects.traverse(orders) { ord =>
        Effects
          .traverse(ord.lines.toList.zipWithIndex) { case (line, idx) =>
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
      }
      allArtworks = artLists.flatten.sortBy(_.artwork.createdAt)(using Ordering[java.time.Instant].reverse)
    yield CustomerDetailView(customer, orders, agreements, allArtworks)

  override def registerCustomer(
      token: SessionToken,
      cmd: RegisterCustomerCmd
  ): IO[BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles) *>
      customerService.register(cmd).mapError(BackofficeError.CustomerFailure.apply)

  override def lookupCompany(token: SessionToken, query: String): IO[BackofficeError, RegisteredCompany] =
    authorize(token, AnyStaffRoles) *>
      CompanyRegistry.lookupQuery(companyRegistry, query).mapError(BackofficeError.CompanyLookupFailure.apply)

  override def approveCustomer(token: SessionToken, id: CustomerId): IO[BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .approve(id, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .mapError(BackofficeError.CustomerFailure.apply)
    yield res

  override def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .suspend(id, reason, Some(emp.employeeId), Some(emp.displayName))
        .mapError(BackofficeError.CustomerFailure.apply)
    yield res

  override def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .deactivate(id, reason, Some(emp.employeeId), Some(emp.displayName))
        .mapError(BackofficeError.CustomerFailure.apply)
    yield res

  override def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): IO[BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .changeTier(id, tier, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .mapError(BackofficeError.CustomerFailure.apply)
    yield res

  override def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): IO[BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .grantPaymentTerms(id, terms, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .mapError(BackofficeError.CustomerFailure.apply)
    yield res

  override def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): IO[BackofficeError, CustomerView] =
    for
      emp <- authorize(token, ManagerAdminRoles)
      res <- customerService
        .updateProfile(cmd.copy(actor = CustomerActor.Employee(emp.employeeId, Some(emp.displayName))))
        .mapError(BackofficeError.CustomerFailure.apply)
    yield res

  override def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): IO[BackofficeError, CustomerView] =
    for
      emp <- authorize(token, AnyStaffRoles)
      res <- customerService
        .addNote(id, text, Some(emp.employeeId), Some(emp.displayName))
        .mapError(BackofficeError.CustomerFailure.apply)
    yield res

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────

  override def listStaffMembers(token: SessionToken): IO[BackofficeError, List[StaffMemberView]] =
    authorize(token, ManagerAdminRoles) *> identityService.listStaffMembers

  override def createStaffMember(
      token: SessionToken,
      cmd: CreateStaffCmd
  ): IO[BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles) *>
      identityService.createStaffMember(cmd).mapError(BackofficeError.IdentityFailure.apply)

  override def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): IO[BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles) *>
      identityService.updateStaffRoles(employeeId, roles).mapError(BackofficeError.IdentityFailure.apply)

  override def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): IO[BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles) *>
      identityService.setStaffActive(employeeId, isActive).mapError(BackofficeError.IdentityFailure.apply)

  override def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): IO[BackofficeError, Unit] =
    authorize(token, AdminOnlyRoles) *>
      identityService.resetPassword(email, newRawPassword).mapError(BackofficeError.IdentityFailure.apply)

  override def getStoreDeliverySettings(
      token: SessionToken
  ): IO[BackofficeError, StoreDeliverySettingsView] =
    for
      _        <- authorize(token, AnyStaffRoles)
      pickups  <- checkoutOptionsService.listAllPickupLocations
      couriers <- checkoutOptionsService.listAllCourierOptions
      banks    <- checkoutOptionsService.listBankAccounts
    yield StoreDeliverySettingsView(
      pickupLocations = pickups,
      couriersByCurrency = couriers.groupBy(_.currency),
      bankAccounts = banks
    )

  override def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): IO[BackofficeError, List[ShopPickupLocation]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.upsertPickupLocation(loc) *>
      checkoutOptionsService.listAllPickupLocations

  override def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): IO[BackofficeError, List[ShopPickupLocation]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.deletePickupLocation(id) *>
      checkoutOptionsService.listAllPickupLocations

  override def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): IO[BackofficeError, List[CourierServiceOption]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.upsertCourierOption(opt) *>
      checkoutOptionsService.listAllCourierOptions.map(_.filter(_.currency == opt.currency))

  override def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): IO[BackofficeError, List[CourierServiceOption]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.deleteCourierOption(id, currency) *>
      checkoutOptionsService.listAllCourierOptions.map(_.filter(_.currency == currency))

  override def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): IO[BackofficeError, Map[Currency, BankAccountConfig]] =
    authorize(token, ManagerAdminRoles) *>
      checkoutOptionsService.upsertBankAccount(currency, account) *>
      checkoutOptionsService.listBankAccounts

  // ── 4b. Manufacturing PDFs (Backoffice-Only) ───────────────────────────────

  override def listProductionProfiles(
      token: SessionToken
  ): IO[BackofficeError, List[ProductionProfile]] =
    authorize(token, AnyStaffRoles).as(productionService.listProfiles)

  override def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[DesignSnapshot]] =
    authorize(token, AnyStaffRoles) *>
      orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply) *>
      designService.listSnapshotsByOrder(orderId)

  override def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): IO[BackofficeError, List[ProductionOutput]] =
    authorize(token, AnyStaffRoles) *>
      orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply) *>
      productionService.listByOrder(orderId)

  override def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): IO[BackofficeError, ProductionOutput] =
    for
      emp   <- authorize(token, AnyStaffRoles)
      order <- orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply)
      snap  <- designService.getSnapshot(snapshotId).mapError(BackofficeError.DesignFailure.apply)
      _     <- Effects.failUnless(snap.orderId == order.id)(
        BackofficeError.DesignFailure(DesignError.SnapshotNotFound(snapshotId))
      )
      outId <- idSequence.next.map(n => ProductionOutputId.unsafe(s"pout-$n"))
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
        .mapError(BackofficeError.DesignFailure.apply)
    yield output

  override def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): IO[BackofficeError, (ProductionFile, BlobContent)] =
    authorize(token, AnyStaffRoles) *>
      productionService.openFile(outputId, role).mapError(BackofficeError.DesignFailure.apply)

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
