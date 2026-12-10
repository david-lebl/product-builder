package mpbuilder.backoffice

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import kyo.*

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

  private def asStaff[A](
      token: SessionToken,
      allowedRoles: Set[EmployeeRole]
  )(body: Principal.Employee => A < (App & Abort[BackofficeError])): A < (Async & Abort[BackofficeError]) =
    for
      emp <- CallContext.asAnonymous {
        for
          session <- identityService
            .validateSession(token)
            .mapAbort(e => BackofficeError.Unauthenticated(e.message))
          emp <- session.employee.orFail(BackofficeError.NotAnEmployeeSession)
          _   <- Effects
            .failWhen(emp.roles.intersect(allowedRoles).isEmpty)(BackofficeError.Forbidden(allowedRoles, emp.roles))
        yield emp
      }
      res <- CallContext.run(CallContext(Actor.Employee(emp.employeeId, emp.displayName)))(body(emp))
    yield res

  // ── 1. Staff Authentication ────────────────────────────────────────────────

  override def loginStaff(
      email: EmailAddress,
      rawPassword: NonEmptyString
  ): StaffAuthResult < (Async & Abort[BackofficeError]) =
    CallContext.asAnonymous {
      for
        session <- identityService
          .loginWithPassword(email, rawPassword)
          .mapAbort(BackofficeError.IdentityFailure.apply)
        emp <- session.employee match
          case Some(e) => Kyo.lift(e)
          case None    => identityService.logout(session.token) *> Abort.fail(BackofficeError.NotAnEmployeeSession)
      yield StaffAuthResult(session, emp)
    }

  override def validateStaffSession(token: SessionToken): StaffAuthResult < (Async & Abort[BackofficeError]) =
    CallContext.asAnonymous {
      for
        session <- identityService
          .validateSession(token)
          .mapAbort(e => BackofficeError.Unauthenticated(e.message))
        emp <- session.employee.orFail(BackofficeError.NotAnEmployeeSession)
      yield StaffAuthResult(session, emp)
    }

  override def logoutStaff(token: SessionToken): Unit < Async =
    CallContext.asAnonymous(identityService.logout(token))

  // ── 2. Dashboard Summary ───────────────────────────────────────────────────

  override def getDashboardSummary(token: SessionToken): BackofficeDashboardSummary < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { _ =>
      for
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
    }

  // ── 3. Order Intake & Manual Lifecycle ─────────────────────────────────────

  override def listOrders(
      token: SessionToken,
      filter: OrderFilter
  ): List[OrderView] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => orderService.listOrders(filter))

  override def getOrder(token: SessionToken, orderId: OrderId): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => orderService.getOrder(orderId).mapAbort(BackofficeError.OrderFailure.apply))

  override def acceptOrder(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, IntakeRoles)(_ =>
      orderService.acceptOrder(orderId, note.map(_.value)).mapAbort(BackofficeError.OrderFailure.apply)
    )

  override def putOrderOnHold(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, IntakeRoles)(_ =>
      orderService.putOnHold(orderId, reason).mapAbort(BackofficeError.OrderFailure.apply)
    )

  override def resumeOrderFromHold(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, IntakeRoles)(_ =>
      orderService.resumeFromHold(orderId, note.map(_.value)).mapAbort(BackofficeError.OrderFailure.apply)
    )

  override def advanceOrderStage(
      token: SessionToken,
      orderId: OrderId,
      target: OrderStatus,
      note: Option[NonEmptyString]
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, IntakeRoles)(_ =>
      orderService.advanceStage(orderId, target, note.map(_.value)).mapAbort(BackofficeError.OrderFailure.apply)
    )

  override def confirmOrderPayment(
      token: SessionToken,
      orderId: OrderId,
      note: Option[NonEmptyString]
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, IntakeRoles)(_ =>
      orderService.confirmPaymentByStaff(orderId, note.map(_.value)).mapAbort(BackofficeError.OrderFailure.apply)
    )

  override def markOrderPaymentStatus(
      token: SessionToken,
      orderId: OrderId,
      status: PaymentStatus,
      note: Option[NonEmptyString]
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      orderService.markPaymentStatus(orderId, status, note.map(_.value)).mapAbort(BackofficeError.OrderFailure.apply)
    )

  override def editOrderLine(
      token: SessionToken,
      cmd: EditOrderLineCmd
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, IntakeRoles + EmployeeRole.Prepress)(_ =>
      orderService.editOrderLine(cmd).mapAbort(BackofficeError.OrderFailure.apply)
    )

  override def cancelOrder(
      token: SessionToken,
      orderId: OrderId,
      reason: NonEmptyString
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, IntakeRoles)(_ =>
      orderService.cancelByStaff(orderId, reason).mapAbort(BackofficeError.OrderFailure.apply)
    )

  override def addOrderInternalNote(
      token: SessionToken,
      orderId: OrderId,
      text: NonEmptyString
  ): OrderView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ =>
      orderService.addInternalNote(orderId, text).mapAbort(BackofficeError.OrderFailure.apply)
    )

  // ── 4. Artwork Review ──────────────────────────────────────────────────────

  override def listOrderArtwork(
      token: SessionToken,
      orderId: OrderId
  ): List[ArtworkSubmissionView] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { _ =>
      for
        order <- orderService.getOrder(orderId).mapAbort(BackofficeError.OrderFailure.apply)
        byIdx <- Effects.traverse(order.lines.toList.zipWithIndex) { case (_, idx) =>
          artworkService.listByOwner(ArtworkOwner.OrderLineRef(orderId, idx))
        }
      yield byIdx.flatten
    }

  override def approveArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      overrideFailures: Boolean
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(emp =>
      artworkService
        .approve(artworkId, emp.employeeId, overrideFailures)
        .mapAbort(BackofficeError.ArtworkFailure.apply)
    )

  override def requestArtworkChanges(
      token: SessionToken,
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ =>
      artworkService.requestChanges(artworkId, notes).mapAbort(BackofficeError.ArtworkFailure.apply)
    )

  override def rejectArtwork(
      token: SessionToken,
      artworkId: ArtworkId,
      reason: NonEmptyString
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(emp =>
      artworkService
        .reject(artworkId, emp.employeeId, reason)
        .mapAbort(BackofficeError.ArtworkFailure.apply)
    )

  override def beginUpload(
      token: SessionToken,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      size: ByteSize
  ): UploadTicket < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(emp =>
      artworkService
        .beginUpload(BeginUploadCmd(UploadOwner.Staff(emp.employeeId), purpose, fileName, size, Uploader.Staff))
        .mapAbort(BackofficeError.ArtworkFailure.apply)
    )

  override def receiveUpload(
      token: SessionToken,
      uploadId: UploadId,
      part: PartNumber,
      body: ByteStream
  ): UploadProgress < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(emp =>
      artworkService
        .receiveUpload(uploadId, UploadOwner.Staff(emp.employeeId), part, body)
        .mapAbort(BackofficeError.ArtworkFailure.apply)
    )

  override def uploadStaffArtworkRevision(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId,
      payload: StaffArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { emp =>
      for
        order    <- orderService.getOrder(orderId).mapAbort(BackofficeError.OrderFailure.apply)
        existing <- artworkService.getById(artworkId).mapAbort(BackofficeError.ArtworkFailure.apply)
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
          .mapAbort(BackofficeError.ArtworkFailure.apply)
      yield updated
    }

  override def uploadStaffOrderLineArtwork(
      token: SessionToken,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      payload: StaffArtworkUploadPayload
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { emp =>
      for
        order <- orderService.getOrder(orderId).mapAbort(BackofficeError.OrderFailure.apply)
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
              rnd <- Random.nextInt(8999).map(_ + 1000)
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
                .mapAbort(BackofficeError.ArtworkFailure.apply)
              _ <- orderService
                .attachArtwork(orderId, lineIndex, componentKey, artId)
                .mapAbort(BackofficeError.OrderFailure.apply)
            yield view
      yield res
    }

  override def rerunArtworkPreflight(
      token: SessionToken,
      orderId: OrderId,
      artworkId: ArtworkId
  ): ArtworkSubmissionView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { _ =>
      for
        order    <- orderService.getOrder(orderId).mapAbort(BackofficeError.OrderFailure.apply)
        existing <- artworkService.getById(artworkId).mapAbort(BackofficeError.ArtworkFailure.apply)
        lineOpt = existing.owner match
          case ArtworkOwner.OrderLineRef(_, idx) => order.lines.lift(idx)
          case _                                 => None
        compOpt  = lineOpt.map(_.product.component(existing.componentKey))
        trimSize = compOpt.map(_.finishedSize).getOrElse(existing.latestRevision.extractedSpecs.trimSize)
        pageCnt  = lineOpt
          .map(_.product.expectedArtworkPages(existing.componentKey))
          .getOrElse(existing.latestRevision.extractedSpecs.pageCount)
        req = preflightRequirementFor(trimSize, pageCnt, lineOpt.map(_.product.bleed))
        updated <- artworkService.runPreflight(artworkId, req).mapAbort(BackofficeError.ArtworkFailure.apply)
      yield updated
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

  override def getCatalog(token: SessionToken): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => catalogService.getCatalog)

  override def getRuleset(token: SessionToken): CompatibilityRuleset < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => catalogService.getRuleset)

  override def upsertCategory(
      token: SessionToken,
      category: ProductCategory
  ): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.upsertCategory(category).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def deleteCategory(token: SessionToken, id: CategoryId): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.deleteCategory(id).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def upsertMaterial(
      token: SessionToken,
      material: Material
  ): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.upsertMaterial(material).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def deleteMaterial(token: SessionToken, id: MaterialId): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.deleteMaterial(id).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def upsertFinish(token: SessionToken, finish: Finish): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.upsertFinish(finish).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def deleteFinish(token: SessionToken, id: FinishId): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.deleteFinish(id).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def upsertPrintingMethod(
      token: SessionToken,
      method: PrintingMethod
  ): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.upsertPrintingMethod(method).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def deletePrintingMethod(
      token: SessionToken,
      id: PrintingMethodId
  ): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.deletePrintingMethod(id).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def upsertShowcaseListing(
      token: SessionToken,
      listing: ShowcaseListing
  ): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.upsertShowcaseListing(listing).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def deleteShowcaseListing(
      token: SessionToken,
      categoryId: CategoryId
  ): ProductCatalog < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.deleteShowcaseListing(categoryId).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def upsertRule(
      token: SessionToken,
      rule: CompatibilityRule
  ): CompatibilityRuleset < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      catalogService.upsertRule(rule).mapAbort(BackofficeError.CatalogFailure.apply)
    )

  override def deleteRule(token: SessionToken, id: RuleId): CompatibilityRuleset < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ => catalogService.deleteRule(id).mapAbort(BackofficeError.CatalogFailure.apply))

  // ── 6. Pricing, Agreements, Promos & Margin Simulation ─────────────────────

  override def listPricelists(token: SessionToken): List[Pricelist] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => pricingService.listPricelists)

  override def savePricelist(token: SessionToken, pricelist: Pricelist): Pricelist < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      pricingService.savePricelist(pricelist).mapAbort(BackofficeError.PricingFailure.apply)
    )

  override def listAgreements(token: SessionToken): List[CustomerPriceAgreement] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => pricingService.listAgreements)

  override def saveAgreement(
      token: SessionToken,
      agreement: CustomerPriceAgreement
  ): CustomerPriceAgreement < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      pricingService.saveAgreement(agreement).mapAbort(BackofficeError.PricingFailure.apply)
    )

  override def deleteAgreement(
      token: SessionToken,
      target: AgreementTarget,
      currency: Currency
  ): Unit < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ => pricingService.deleteAgreement(target, currency))

  override def listPromoCodes(token: SessionToken): List[PromoCode] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => pricingService.listPromoCodes)

  override def savePromoCode(token: SessionToken, promo: PromoCode): PromoCode < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      pricingService.savePromoCode(promo).mapAbort(BackofficeError.PricingFailure.apply)
    )

  override def setPromoCodeActive(
      token: SessionToken,
      id: DiscountCodeId,
      active: Boolean
  ): PromoCode < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      pricingService.setPromoCodeActive(id, active).mapAbort(BackofficeError.PricingFailure.apply)
    )

  override def deletePromoCode(token: SessionToken, id: DiscountCodeId): Unit < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ => pricingService.deletePromoCode(id))

  override def listCostSheets(token: SessionToken): List[ProductionCostSheet] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => pricingService.listCostSheets)

  override def saveCostSheet(
      token: SessionToken,
      sheet: ProductionCostSheet
  ): ProductionCostSheet < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      pricingService.saveCostSheet(sheet).mapAbort(BackofficeError.PricingFailure.apply)
    )

  override def simulateMargin(
      token: SessionToken,
      cmd: MarginSimulationCmd
  ): MarginSimulationResult < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { _ =>
      for
        cat    <- catalogService.getCategory(cmd.categoryId).mapAbort(BackofficeError.CatalogFailure.apply)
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
        cfgRes <- catalogService.configure(cfgCmd).mapAbort(BackofficeError.CatalogFailure.apply)
        subject = toPricingSubject(cfgRes.product, cmd.speed)
        qCmd    = PriceQuoteCmd(
          quoteId = QuoteId.unsafe(s"sim-q-${cmd.presetId.value}"),
          subject = subject,
          currency = cmd.currency,
          customerId = cmd.customerId,
          customerTier = cmd.customerTier,
          promoCode = cmd.promoCode
        )
        quote  <- pricingService.quote(qCmd).mapAbort(BackofficeError.PricingFailure.apply)
        margin <- pricingService.analyzeMargin(qCmd).mapAbort(BackofficeError.PricingFailure.apply)
        sheets = subject.components.map(_.sheetsUsed).sum
      yield MarginSimulationResult(quote, margin, sheets)
    }

  // ── 7. Customer Management ─────────────────────────────────────────────────

  override def listCustomers(
      token: SessionToken,
      filter: CustomerFilter
  ): List[CustomerView] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => customerService.listCustomers(filter))

  override def getCustomerDetail(
      token: SessionToken,
      id: CustomerId
  ): CustomerDetailView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { _ =>
      for
        customer   <- customerService.getById(id).mapAbort(BackofficeError.CustomerFailure.apply)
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
    }

  override def registerCustomer(
      token: SessionToken,
      cmd: RegisterCustomerCmd
  ): CustomerView < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      customerService.register(cmd).mapAbort(BackofficeError.CustomerFailure.apply)
    )

  override def lookupCompany(token: SessionToken, query: String): RegisteredCompany < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ =>
      CompanyRegistry.lookupQuery(companyRegistry, query).mapAbort(BackofficeError.CompanyLookupFailure.apply)
    )

  override def approveCustomer(token: SessionToken, id: CustomerId): CustomerView < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ => customerService.approve(id).mapAbort(BackofficeError.CustomerFailure.apply))

  override def suspendCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): CustomerView < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      customerService.suspend(id, reason).mapAbort(BackofficeError.CustomerFailure.apply)
    )

  override def deactivateCustomer(
      token: SessionToken,
      id: CustomerId,
      reason: NonEmptyString
  ): CustomerView < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      customerService.deactivate(id, reason).mapAbort(BackofficeError.CustomerFailure.apply)
    )

  override def changeCustomerTier(
      token: SessionToken,
      id: CustomerId,
      tier: CustomerTier
  ): CustomerView < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      customerService.changeTier(id, tier).mapAbort(BackofficeError.CustomerFailure.apply)
    )

  override def grantCustomerPaymentTerms(
      token: SessionToken,
      id: CustomerId,
      terms: PaymentTerms
  ): CustomerView < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      customerService.grantPaymentTerms(id, terms).mapAbort(BackofficeError.CustomerFailure.apply)
    )

  override def updateCustomerProfile(
      token: SessionToken,
      cmd: UpdateCustomerProfileCmd
  ): CustomerView < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      customerService.updateProfile(cmd).mapAbort(BackofficeError.CustomerFailure.apply)
    )

  override def addCustomerNote(
      token: SessionToken,
      id: CustomerId,
      text: NonEmptyString
  ): CustomerView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ =>
      customerService.addNote(id, text).mapAbort(BackofficeError.CustomerFailure.apply)
    )

  // ── 8. Staff Directory & Store Delivery / Bank Settings ────────────────────

  override def listStaffMembers(token: SessionToken): List[StaffMemberView] < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ => identityService.listStaffMembers)

  override def createStaffMember(
      token: SessionToken,
      cmd: CreateStaffCmd
  ): StaffMemberView < (Async & Abort[BackofficeError]) =
    asStaff(token, AdminOnlyRoles)(_ =>
      identityService.createStaffMember(cmd).mapAbort(BackofficeError.IdentityFailure.apply)
    )

  override def updateStaffRoles(
      token: SessionToken,
      employeeId: EmployeeId,
      roles: Set[EmployeeRole]
  ): StaffMemberView < (Async & Abort[BackofficeError]) =
    asStaff(token, AdminOnlyRoles)(_ =>
      identityService.updateStaffRoles(employeeId, roles).mapAbort(BackofficeError.IdentityFailure.apply)
    )

  override def setStaffActive(
      token: SessionToken,
      employeeId: EmployeeId,
      isActive: Boolean
  ): StaffMemberView < (Async & Abort[BackofficeError]) =
    asStaff(token, AdminOnlyRoles)(_ =>
      identityService.setStaffActive(employeeId, isActive).mapAbort(BackofficeError.IdentityFailure.apply)
    )

  override def resetStaffPassword(
      token: SessionToken,
      email: EmailAddress,
      newRawPassword: NonEmptyString
  ): Unit < (Async & Abort[BackofficeError]) =
    asStaff(token, AdminOnlyRoles)(_ =>
      identityService.resetPassword(email, newRawPassword).mapAbort(BackofficeError.IdentityFailure.apply)
    )

  override def getStoreDeliverySettings(
      token: SessionToken
  ): StoreDeliverySettingsView < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { _ =>
      for
        pickups  <- checkoutOptionsService.listAllPickupLocations
        couriers <- checkoutOptionsService.listAllCourierOptions
        banks    <- checkoutOptionsService.listBankAccounts
      yield StoreDeliverySettingsView(
        pickupLocations = pickups,
        couriersByCurrency = couriers.groupBy(_.currency),
        bankAccounts = banks
      )
    }

  override def upsertPickupLocation(
      token: SessionToken,
      loc: ShopPickupLocation
  ): List[ShopPickupLocation] < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      checkoutOptionsService.upsertPickupLocation(loc) *>
        checkoutOptionsService.listAllPickupLocations
    )

  override def deletePickupLocation(
      token: SessionToken,
      id: DeliveryOptionId
  ): List[ShopPickupLocation] < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      checkoutOptionsService.deletePickupLocation(id) *>
        checkoutOptionsService.listAllPickupLocations
    )

  override def upsertCourierOption(
      token: SessionToken,
      opt: CourierServiceOption
  ): List[CourierServiceOption] < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      checkoutOptionsService.upsertCourierOption(opt) *>
        checkoutOptionsService.listAllCourierOptions.map(_.filter(_.currency == opt.currency))
    )

  override def deleteCourierOption(
      token: SessionToken,
      currency: Currency,
      id: DeliveryOptionId
  ): List[CourierServiceOption] < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      checkoutOptionsService.deleteCourierOption(id, currency) *>
        checkoutOptionsService.listAllCourierOptions.map(_.filter(_.currency == currency))
    )

  override def upsertBankAccount(
      token: SessionToken,
      currency: Currency,
      account: BankAccountConfig
  ): Map[Currency, BankAccountConfig] < (Async & Abort[BackofficeError]) =
    asStaff(token, ManagerAdminRoles)(_ =>
      checkoutOptionsService.upsertBankAccount(currency, account) *>
        checkoutOptionsService.listBankAccounts
    )

  // ── 4b. Manufacturing PDFs (Backoffice-Only) ───────────────────────────────

  override def listProductionProfiles(
      token: SessionToken
  ): List[ProductionProfile] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ => productionService.listProfiles)

  override def listOrderDesignSnapshots(
      token: SessionToken,
      orderId: OrderId
  ): List[DesignSnapshot] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ =>
      orderService.getOrder(orderId).mapAbort(BackofficeError.OrderFailure.apply) *>
        designService.listSnapshotsByOrder(orderId)
    )

  override def listOrderProductionOutputs(
      token: SessionToken,
      orderId: OrderId
  ): List[ProductionOutput] < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ =>
      orderService.getOrder(orderId).mapAbort(BackofficeError.OrderFailure.apply) *>
        productionService.listByOrder(orderId)
    )

  override def generateProductionPdf(
      token: SessionToken,
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): ProductionOutput < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles) { emp =>
      for
        order <- orderService.getOrder(orderId).mapAbort(BackofficeError.OrderFailure.apply)
        snap  <- designService.getSnapshot(snapshotId).mapAbort(BackofficeError.DesignFailure.apply)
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
          .mapAbort(BackofficeError.DesignFailure.apply)
      yield output
    }

  override def downloadProductionFile(
      token: SessionToken,
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): (ProductionFile, BlobContent) < (Async & Abort[BackofficeError]) =
    asStaff(token, AnyStaffRoles)(_ =>
      productionService.openFile(outputId, role).mapAbort(BackofficeError.DesignFailure.apply)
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
