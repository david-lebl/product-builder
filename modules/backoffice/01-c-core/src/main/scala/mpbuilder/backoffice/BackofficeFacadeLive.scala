package mpbuilder.backoffice

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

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

  private val AnyStaffRoles: Set[EmployeeRole]     = EmployeeRole.values.toSet
  private val IntakeRoles: Set[EmployeeRole]       = Set(EmployeeRole.Operator, EmployeeRole.Manager, EmployeeRole.Admin)
  private val ManagerAdminRoles: Set[EmployeeRole] = Set(EmployeeRole.Manager, EmployeeRole.Admin)
  private val AdminOnlyRoles: Set[EmployeeRole]    = Set(EmployeeRole.Admin)

  private def authorize(
      token: SessionToken,
      allowedRoles: Set[EmployeeRole]
  ): Either[BackofficeError, Principal.Employee] =
    either {
      val session = identityService
        .validateSession(token)
        .mapError(e => BackofficeError.Unauthenticated(e.message))
        .ok
      val emp = session.employee.orFail(BackofficeError.NotAnEmployeeSession)
      Effects.failWhen(emp.roles.intersect(allowedRoles).isEmpty)(BackofficeError.Forbidden(allowedRoles, emp.roles))
      emp
    }

  // ── 1. Staff Authentication ────────────────────────────────────────────────

  override def loginStaff(
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): Either[BackofficeError, StaffAuthResult] =
    either {
      val session = identityService
        .loginWithPassword(email, rawPassword)
        .mapError(BackofficeError.IdentityFailure.apply)
        .ok
      val emp = session.employee match
        case Some(e) => e
        case None    =>
          identityService.logout(session.token)
          Effects.fail(BackofficeError.NotAnEmployeeSession)
      StaffAuthResult(session, emp)
    }

  override def validateStaffSession(token: SessionToken): Either[BackofficeError, StaffAuthResult] =
    either {
      val session = identityService
        .validateSession(token)
        .mapError(e => BackofficeError.Unauthenticated(e.message))
        .ok
      val emp = session.employee.orFail(BackofficeError.NotAnEmployeeSession)
      StaffAuthResult(session, emp)
    }

  override def logoutStaff(token: SessionToken): Unit =
    identityService.logout(token)

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────

  override def getDashboardSummary(token: SessionToken): Either[BackofficeError, BackofficeDashboardSummary] =
    authorize(token, AnyStaffRoles).map { _ =>
      val orders           = orderService.listOrders(OrderFilter())
      val customers        = customerService.listCustomers(CustomerFilter())
      val promos           = pricingService.listPromoCodes
      val catalog          = catalogService.getCatalog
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
    }

  // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────

  override def listOrders(
      token: SessionToken,
      filter: OrderFilter
  ): Either[BackofficeError, List[OrderView]] =
    authorize(token, AnyStaffRoles).map(_ => orderService.listOrders(filter))

  override def getOrder(token: SessionToken, orderId: OrderId): Either[BackofficeError, OrderView] =
    authorize(token, AnyStaffRoles).flatMap(_ =>
      orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply)
    )

  override def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): Either[BackofficeError, OrderView] =
    authorize(token, IntakeRoles).flatMap { emp =>
      orderService
        .acceptOrder(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    }

  override def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): Either[BackofficeError, OrderView] =
    authorize(token, IntakeRoles).flatMap { emp =>
      orderService
        .putOnHold(orderId, emp.employeeId, Some(emp.displayName), reason)
        .mapError(BackofficeError.OrderFailure.apply)
    }

  override def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): Either[BackofficeError, OrderView] =
    authorize(token, IntakeRoles).flatMap { emp =>
      orderService
        .resumeFromHold(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    }

  override def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString]
  ): Either[BackofficeError, OrderView] =
    authorize(token, IntakeRoles).flatMap { emp =>
      orderService
        .advanceStage(orderId, target, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    }

  override def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): Either[BackofficeError, OrderView] =
    authorize(token, IntakeRoles).flatMap { emp =>
      orderService
        .confirmPaymentByStaff(orderId, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    }

  override def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString]
  ): Either[BackofficeError, OrderView] =
    authorize(token, ManagerAdminRoles).flatMap { emp =>
      orderService
        .markPaymentStatus(orderId, status, emp.employeeId, Some(emp.displayName), note.map(_.value))
        .mapError(BackofficeError.OrderFailure.apply)
    }

  override def editOrderLine(
      token: SessionToken,
      cmd: EditOrderLineCmd
  ): Either[BackofficeError, OrderView] =
    authorize(token, IntakeRoles + EmployeeRole.Prepress).flatMap { emp =>
      orderService
        .editOrderLine(cmd, emp.employeeId, Some(emp.displayName))
        .mapError(BackofficeError.OrderFailure.apply)
    }

  override def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): Either[BackofficeError, OrderView] =
    authorize(token, IntakeRoles).flatMap { emp =>
      orderService
        .cancelByStaff(orderId, emp.employeeId, Some(emp.displayName), reason)
        .mapError(BackofficeError.OrderFailure.apply)
    }

  override def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): Either[BackofficeError, OrderView] =
    authorize(token, AnyStaffRoles).flatMap { emp =>
      orderService
        .addInternalNote(orderId, emp.employeeId, Some(emp.displayName), text)
        .mapError(BackofficeError.OrderFailure.apply)
    }

  // ── 4. Artwork Review ──────────────────────────────────────────────────────

  override def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): Either[BackofficeError, List[ArtworkSubmissionView]] =
    either {
      val _     = authorize(token, AnyStaffRoles).ok
      val order = orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply).ok
      order.lines.toList.indices.toList.flatMap { idx =>
        artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, idx))
      }
    }

  override def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean
  ): Either[BackofficeError, ArtworkSubmissionView] =
    authorize(token, AnyStaffRoles).flatMap { emp =>
      artworkService
        .approve(artworkId, emp.employeeId, overrideFailures)
        .mapError(BackofficeError.ArtworkFailure.apply)
    }

  override def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): Either[BackofficeError, ArtworkSubmissionView] =
    authorize(token, AnyStaffRoles).flatMap(_ =>
      artworkService.requestChanges(artworkId, notes).mapError(BackofficeError.ArtworkFailure.apply)
    )

  override def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): Either[BackofficeError, ArtworkSubmissionView] =
    authorize(token, AnyStaffRoles).flatMap { emp =>
      artworkService
        .reject(artworkId, emp.employeeId, reason)
        .mapError(BackofficeError.ArtworkFailure.apply)
    }

  override def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): Either[BackofficeError, UploadTicket] =
    authorize(token, AnyStaffRoles).flatMap { emp =>
      artworkService
        .beginUpload(BeginUploadCmd(UploadOwner.Staff(emp.employeeId), purpose, fileName, size, Uploader.Staff))
        .mapError(BackofficeError.ArtworkFailure.apply)
    }

  override def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): Either[BackofficeError, UploadProgress] =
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
  ): Either[BackofficeError, ArtworkSubmissionView] =
    either {
      val emp      = authorize(token, AnyStaffRoles).ok
      val order    = orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply).ok
      val existing = artworkService.getById(artworkId).mapError(BackofficeError.ArtworkFailure.apply).ok
      val lineOpt  = existing.owner match
        case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
        case _                                 => None
      val compOpt  = lineOpt.map(_.product.component(existing.componentKey))
      val trimSize = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
      val pageCnt  = payload.pageCount.getOrElse(existing.latestRevision.extractedSpecs.pageCount)
      val req      = preflightRequirementFor(trimSize, pageCnt, lineOpt.map(_.product.bleed))
      artworkService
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
        .ok
    }

  override def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): Either[BackofficeError, ArtworkSubmissionView] =
    either {
      val emp   = authorize(token, AnyStaffRoles).ok
      val order = orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply).ok
      val line  = order.lines
        .lift(lineIndex)
        .orFail(
          BackofficeError.OrderFailure(OrderError.OrderLineNotFound(orderId, OrderLineId.unsafe(s"index-$lineIndex")))
        )
      val existingList = artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, lineIndex))
      existingList.find(_.componentKey == componentKey) match
        case Some(existing) if !existing.status.isInstanceOf[ArtworkStatus.OperatorApproved] =>
          uploadStaffArtworkRevision(token, orderId, existing.id, payload).ok
        case _ =>
          val comp     = line.product.component(componentKey)
          val trimSize = comp.finishedSize
          val pageCnt  = payload.pageCount.getOrElse(line.product.expectedArtworkPages(componentKey))
          val req      = preflightRequirementFor(trimSize, pageCnt, Some(line.product.bleed))
          val now      = Effects.now
          val rnd      = scala.util.Random.nextInt(8999) + 1000
          val artId    = ArtworkId.unsafe(s"art-staff-${now.toEpochMilli}-$rnd")
          val view     = artworkService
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
            .ok
          val _ = orderService
            .attachArtwork(orderId, lineIndex, componentKey, artId)
            .mapError(BackofficeError.OrderFailure.apply)
            .ok
          view
    }

  override def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): Either[BackofficeError, ArtworkSubmissionView] =
    either {
      val _        = authorize(token, AnyStaffRoles).ok
      val order    = orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply).ok
      val existing = artworkService.getById(artworkId).mapError(BackofficeError.ArtworkFailure.apply).ok
      val lineOpt  = existing.owner match
        case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
        case _                                 => None
      val compOpt  = lineOpt.map(_.product.component(existing.componentKey))
      val trimSize = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
      val pageCnt  = lineOpt
        .map(_.product.expectedArtworkPages(existing.componentKey))
        .getOrElse(existing.latestRevision.extractedSpecs.pageCount)
      val req = preflightRequirementFor(trimSize, pageCnt, lineOpt.map(_.product.bleed))
      artworkService.runPreflight(artworkId, req).mapError(BackofficeError.ArtworkFailure.apply).ok
    }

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

  override def getCatalog(token: SessionToken): Either[BackofficeError, ProductCatalog] =
    authorize(token, AnyStaffRoles).map(_ => catalogService.getCatalog)

  override def getRuleset(token: SessionToken): Either[BackofficeError, CompatibilityRuleset] =
    authorize(token, AnyStaffRoles).map(_ => catalogService.getRuleset)

  override def upsertCategory(
      token: SessionToken,
      category: ProductCategory
  ): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.upsertCategory(category).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def deleteCategory(token: SessionToken, id: CategoryId): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.deleteCategory(id).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def upsertMaterial(
      token: SessionToken,
      material: Material
  ): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.upsertMaterial(material).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def deleteMaterial(token: SessionToken, id: MaterialId): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.deleteMaterial(id).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def upsertFinish(token: SessionToken, finish: Finish): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.upsertFinish(finish).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def deleteFinish(token: SessionToken, id: FinishId): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.deleteFinish(id).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.upsertPrintingMethod(method).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def deletePrintingMethod(
      token: SessionToken,
      id: PrintingMethodId
  ): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.deletePrintingMethod(id).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.upsertShowcaseListing(listing).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): Either[BackofficeError, ProductCatalog] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.deleteShowcaseListing(categoryId).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def upsertRule(
      token: SessionToken,
      rule: CompatibilityRule
  ): Either[BackofficeError, CompatibilityRuleset] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.upsertRule(rule).mapError(BackofficeError.CatalogFailure.apply)
    )

  override def deleteRule(token: SessionToken, id: RuleId): Either[BackofficeError, CompatibilityRuleset] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      catalogService.deleteRule(id).mapError(BackofficeError.CatalogFailure.apply)
    )

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────

  override def listPricelists(token: SessionToken): Either[BackofficeError, List[Pricelist]] =
    authorize(token, AnyStaffRoles).map(_ => pricingService.listPricelists)

  override def savePricelist(token: SessionToken, pricelist: Pricelist): Either[BackofficeError, Pricelist] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      pricingService.savePricelist(pricelist).mapError(BackofficeError.PricingFailure.apply)
    )

  override def listAgreements(token: SessionToken): Either[BackofficeError, List[CustomerPriceAgreement]] =
    authorize(token, AnyStaffRoles).map(_ => pricingService.listAgreements)

  override def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): Either[BackofficeError, CustomerPriceAgreement] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      pricingService.saveAgreement(agreement).mapError(BackofficeError.PricingFailure.apply)
    )

  override def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): Either[BackofficeError, Unit] =
    authorize(token, ManagerAdminRoles).map(_ => pricingService.deleteAgreement(target, currency))

  override def listPromoCodes(token: SessionToken): Either[BackofficeError, List[PromoCode]] =
    authorize(token, AnyStaffRoles).map(_ => pricingService.listPromoCodes)

  override def savePromoCode(token: SessionToken, promo: PromoCode): Either[BackofficeError, PromoCode] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      pricingService.savePromoCode(promo).mapError(BackofficeError.PricingFailure.apply)
    )

  override def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): Either[BackofficeError, PromoCode] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      pricingService.setPromoCodeActive(id, active).mapError(BackofficeError.PricingFailure.apply)
    )

  override def deletePromoCode(token: SessionToken, id: DiscountCodeId): Either[BackofficeError, Unit] =
    authorize(token, ManagerAdminRoles).map(_ => pricingService.deletePromoCode(id))

  override def listCostSheets(token: SessionToken): Either[BackofficeError, List[ProductionCostSheet]] =
    authorize(token, AnyStaffRoles).map(_ => pricingService.listCostSheets)

  override def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): Either[BackofficeError, ProductionCostSheet] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      pricingService.saveCostSheet(sheet).mapError(BackofficeError.PricingFailure.apply)
    )

  override def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): Either[BackofficeError, MarginSimulationResult] =
    either {
      val _      = authorize(token, AnyStaffRoles).ok
      val cat    = catalogService.getCategory(cmd.categoryId).mapError(BackofficeError.CatalogFailure.apply).ok
      val preset = cat.presets
        .find(_.id == cmd.presetId)
        .orFail(BackofficeError.PresetNotFound(cmd.categoryId, cmd.presetId))
      val specs  = preset.defaultSpecs.copy(quantity = cmd.quantity)
      val cfgCmd = ConfigureProductCmd(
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
      val cfgRes  = catalogService.configure(cfgCmd).mapError(BackofficeError.CatalogFailure.apply).ok
      val subject = toPricingSubject(cfgRes.product, cmd.speed)
      val qCmd    = PriceQuoteCmd(
        quoteId = QuoteId.unsafe(s"sim-q-${cmd.presetId.value}"),
        subject = subject,
        currency = cmd.currency,
        customerId = cmd.customerId,
        customerTier = cmd.customerTier,
        promoCode = cmd.promoCode
      )
      val quote  = pricingService.quote(qCmd).mapError(BackofficeError.PricingFailure.apply).ok
      val margin = pricingService.analyzeMargin(qCmd).mapError(BackofficeError.PricingFailure.apply).ok
      val sheets = subject.components.map(_.sheetsUsed).sum
      MarginSimulationResult(quote, margin, sheets)
    }

  // ── 7. Customer Management ─────────────────────────────────────────────────

  override def listCustomers(
      token: SessionToken,
      filter: CustomerFilter
  ): Either[BackofficeError, List[CustomerView]] =
    authorize(token, AnyStaffRoles).map(_ => customerService.listCustomers(filter))

  override def getCustomerDetail(
      token: SessionToken,
      id: CustomerId
  ): Either[BackofficeError, CustomerDetailView] =
    either {
      val _          = authorize(token, AnyStaffRoles).ok
      val customer   = customerService.getById(id).mapError(BackofficeError.CustomerFailure.apply).ok
      val orders     = orderService.listOrdersByCustomer(id)
      val agreements = pricingService.listAgreements.filter(_.target == AgreementTarget.SpecificCustomer(id))
      val allArtworks = orders
        .flatMap { ord =>
          ord.lines.toList.zipWithIndex.flatMap { case (line, idx) =>
            artworkService.listByOwner(ArtworkOwner.OrderLineRef(ord.id, idx)).map { art =>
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
        .sortBy(_.artwork.createdAt)(using Ordering[java.time.Instant].reverse)
      CustomerDetailView(customer, orders, agreements, allArtworks)
    }

  override def registerCustomer(
      token: SessionToken,
      cmd: RegisterCustomerCmd
  ): Either[BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles).flatMap(_ =>
      customerService.register(cmd).mapError(BackofficeError.CustomerFailure.apply)
    )

  override def lookupCompany(token: SessionToken, query: String): Either[BackofficeError, RegisteredCompany] =
    authorize(token, AnyStaffRoles).flatMap(_ =>
      CompanyRegistry.lookupQuery(companyRegistry, query).mapError(BackofficeError.CompanyLookupFailure.apply)
    )

  override def approveCustomer(token: SessionToken, id: CustomerId): Either[BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles).flatMap { emp =>
      customerService
        .approve(id, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .mapError(BackofficeError.CustomerFailure.apply)
    }

  override def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): Either[BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles).flatMap { emp =>
      customerService
        .suspend(id, reason, Some(emp.employeeId), Some(emp.displayName))
        .mapError(BackofficeError.CustomerFailure.apply)
    }

  override def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): Either[BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles).flatMap { emp =>
      customerService
        .deactivate(id, reason, Some(emp.employeeId), Some(emp.displayName))
        .mapError(BackofficeError.CustomerFailure.apply)
    }

  override def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): Either[BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles).flatMap { emp =>
      customerService
        .changeTier(id, tier, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .mapError(BackofficeError.CustomerFailure.apply)
    }

  override def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): Either[BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles).flatMap { emp =>
      customerService
        .grantPaymentTerms(id, terms, CustomerActor.Employee(emp.employeeId, Some(emp.displayName)))
        .mapError(BackofficeError.CustomerFailure.apply)
    }

  override def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): Either[BackofficeError, CustomerView] =
    authorize(token, ManagerAdminRoles).flatMap { emp =>
      customerService
        .updateProfile(cmd.copy(actor = CustomerActor.Employee(emp.employeeId, Some(emp.displayName))))
        .mapError(BackofficeError.CustomerFailure.apply)
    }

  override def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): Either[BackofficeError, CustomerView] =
    authorize(token, AnyStaffRoles).flatMap { emp =>
      customerService
        .addNote(id, text, Some(emp.employeeId), Some(emp.displayName))
        .mapError(BackofficeError.CustomerFailure.apply)
    }

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────

  override def listStaffMembers(token: SessionToken): Either[BackofficeError, List[StaffMemberView]] =
    authorize(token, ManagerAdminRoles).map(_ => identityService.listStaffMembers)

  override def createStaffMember(
      token: SessionToken,
      cmd: CreateStaffCmd
  ): Either[BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles).flatMap(_ =>
      identityService.createStaffMember(cmd).mapError(BackofficeError.IdentityFailure.apply)
    )

  override def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): Either[BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles).flatMap(_ =>
      identityService.updateStaffRoles(employeeId, roles).mapError(BackofficeError.IdentityFailure.apply)
    )

  override def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): Either[BackofficeError, StaffMemberView] =
    authorize(token, AdminOnlyRoles).flatMap(_ =>
      identityService.setStaffActive(employeeId, isActive).mapError(BackofficeError.IdentityFailure.apply)
    )

  override def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): Either[BackofficeError, Unit] =
    authorize(token, AdminOnlyRoles).flatMap(_ =>
      identityService.resetPassword(email, newRawPassword).mapError(BackofficeError.IdentityFailure.apply)
    )

  override def getStoreDeliverySettings(
      token: SessionToken
  ): Either[BackofficeError, StoreDeliverySettingsView] =
    authorize(token, AnyStaffRoles).map { _ =>
      val pickups  = checkoutOptionsService.listAllPickupLocations
      val couriers = checkoutOptionsService.listAllCourierOptions
      val banks    = checkoutOptionsService.listBankAccounts
      StoreDeliverySettingsView(
        pickupLocations = pickups,
        couriersByCurrency = couriers.groupBy(_.currency),
        bankAccounts = banks
      )
    }

  override def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): Either[BackofficeError, List[ShopPickupLocation]] =
    authorize(token, ManagerAdminRoles).map { _ =>
      val _ = checkoutOptionsService.upsertPickupLocation(loc)
      checkoutOptionsService.listAllPickupLocations
    }

  override def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): Either[BackofficeError, List[ShopPickupLocation]] =
    authorize(token, ManagerAdminRoles).map { _ =>
      checkoutOptionsService.deletePickupLocation(id)
      checkoutOptionsService.listAllPickupLocations
    }

  override def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): Either[BackofficeError, List[CourierServiceOption]] =
    authorize(token, ManagerAdminRoles).map { _ =>
      val _ = checkoutOptionsService.upsertCourierOption(opt)
      checkoutOptionsService.listAllCourierOptions.filter(_.currency == opt.currency)
    }

  override def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): Either[BackofficeError, List[CourierServiceOption]] =
    authorize(token, ManagerAdminRoles).map { _ =>
      checkoutOptionsService.deleteCourierOption(id, currency)
      checkoutOptionsService.listAllCourierOptions.filter(_.currency == currency)
    }

  override def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): Either[BackofficeError, Map[Currency, BankAccountConfig]] =
    authorize(token, ManagerAdminRoles).map { _ =>
      val _ = checkoutOptionsService.upsertBankAccount(currency, account)
      checkoutOptionsService.listBankAccounts
    }

  // ── 4b. Manufacturing PDFs (Backoffice-Only) ───────────────────────────────

  override def listProductionProfiles(
      token: SessionToken
  ): Either[BackofficeError, List[ProductionProfile]] =
    authorize(token, AnyStaffRoles).map(_ => productionService.listProfiles)

  override def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): Either[BackofficeError, List[DesignSnapshot]] =
    either {
      val _ = authorize(token, AnyStaffRoles).ok
      val _ = orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply).ok
      designService.listSnapshotsByOrder(orderId)
    }

  override def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): Either[BackofficeError, List[ProductionOutput]] =
    either {
      val _ = authorize(token, AnyStaffRoles).ok
      val _ = orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply).ok
      productionService.listByOrder(orderId)
    }

  override def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): Either[BackofficeError, ProductionOutput] =
    either {
      val emp   = authorize(token, AnyStaffRoles).ok
      val order = orderService.getOrder(orderId).mapError(BackofficeError.OrderFailure.apply).ok
      val snap  = designService.getSnapshot(snapshotId).mapError(BackofficeError.DesignFailure.apply).ok
      Effects.failUnless(snap.orderId == order.id)(
        BackofficeError.DesignFailure(DesignError.SnapshotNotFound(snapshotId))
      )
      val outId    = ProductionOutputId.unsafe(s"pout-${idSequence.next()}")
      val hasWhite = order.lines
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
      productionService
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
        .ok
    }

  override def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): Either[BackofficeError, (ProductionFile, BlobContent)] =
    authorize(token, AnyStaffRoles).flatMap(_ =>
      productionService.openFile(outputId, role).mapError(BackofficeError.DesignFailure.apply)
    )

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
