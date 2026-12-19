package mpbuilder.admin.state

import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.files.*
import mpbuilder.ui.kit.components.ToastState
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.shared.components.ArtworkComponents
import mpbuilder.ui.shared.files.*

import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

enum AdminRoute:
  case Dashboard
  case Orders
  case OrderDetail(orderId: OrderId)
  case Catalog
  case Pricing
  case Customers
  case StaffAndSettings

object AdminRoute:
  def toHash(route: AdminRoute, prefix: String = "#/admin"): String =
    val base = prefix.stripSuffix("/")
    route match
      case Dashboard            => s"$base/dashboard"
      case Orders               => s"$base/orders"
      case OrderDetail(orderId) => s"$base/orders/${orderId.value}"
      case Catalog              => s"$base/catalog"
      case Pricing              => s"$base/pricing"
      case Customers            => s"$base/customers"
      case StaffAndSettings     => s"$base/settings"

  /** Parses both prefixed (`#/admin/orders/ord-1`) and standalone (`#/orders/ord-1`) hashes. */
  def fromHash(hash: String, requireAdminPrefix: Boolean = false): Option[AdminRoute] =
    val clean                      = hash.stripPrefix("#").stripPrefix("/")
    val segments                   = clean.split("/").toList.filter(_.nonEmpty)
    val rest: Option[List[String]] =
      if requireAdminPrefix then
        segments match
          case "admin" :: tail => Some(tail)
          case _               => None
      else
        segments match
          case "admin" :: tail => Some(tail)
          case other           => Some(other)

    rest.flatMap {
      case Nil | List("dashboard") => Some(Dashboard)
      case List("orders")          => Some(Orders)
      case List("orders", orderId) => Some(OrderDetail(OrderId.unsafe(orderId)))
      case List("catalog")         => Some(Catalog)
      case List("pricing")         => Some(Pricing)
      case List("customers")       => Some(Customers)
      case List("settings")        => Some(StaffAndSettings)
      case _                       => None
    }

/** An order-detail drop zone: a prepress fix (new revision) of an order artwork, or the missing artwork of an order
  * line's component. Carries what claiming the upload needs.
  */
enum StaffArtworkSlot derives CanEqual:
  case Revision(orderId: OrderId, artworkId: ArtworkId, expectedTrim: Dimension2D)
  case Line(orderId: OrderId, lineIndex: Int, componentKey: ComponentKey, expectedTrim: Dimension2D)

/** Reactive Backoffice coordinator holding staff auth, routing, order intake, catalog, pricing, customers, staff & store settings. */
final class BackofficeState(
    val client: BackofficeClient,
    val i18n: AppI18n[Language],
    val route: VarRef[AdminRoute],
    val auth: VarRef[Option[StaffAuthResult]],
    val dashboard: VarRef[Option[BackofficeDashboardSummary]],
    val orders: VarRef[List[OrderView]],
    val orderStatusFilter: VarRef[Option[OrderStatusKind]],
    val orderSearch: VarRef[String],
    val selectedOrder: VarRef[Option[OrderView]],
    val selectedOrderArtwork: VarRef[List[ArtworkSubmissionView]],
    val productionProfiles: VarRef[List[ProductionProfile]],
    val selectedOrderSnapshots: VarRef[List[DesignSnapshot]],
    val selectedOrderProductionOutputs: VarRef[List[ProductionOutput]],
    val generatingProductionFor: VarRef[Option[DesignSnapshotId]],
    val artworkPreview: ArtworkComponents.PreviewModal.Handle,
    val catalog: VarRef[Option[ProductCatalog]],
    val ruleset: VarRef[Option[CompatibilityRuleset]],
    val pricelists: VarRef[List[Pricelist]],
    val agreements: VarRef[List[CustomerPriceAgreement]],
    val promoCodes: VarRef[List[PromoCode]],
    val costSheets: VarRef[List[ProductionCostSheet]],
    val customers: VarRef[List[CustomerView]],
    val customerStatusFilter: VarRef[Option[CustomerStatus]],
    val customerSearch: VarRef[String],
    val selectedCustomer: VarRef[Option[CustomerDetailView]],
    val staffMembers: VarRef[List[StaffMemberView]],
    val deliverySettings: VarRef[Option[StoreDeliverySettingsView]],
    val pricingFocusTab: VarRef[String],
    val pricingFocusCustomerId: VarRef[Option[CustomerId]],
    val mobileNavOpen: VarRef[Boolean],
    val toast: ToastState,
    val errorBanner: VarRef[Option[String]],
    val busy: VarRef[Boolean],
    val onRouteChange: AdminRoute => Unit,
    val onLanguagePersist: Language => Unit,
    val onDataMutated: () => Any,
    /** Persists or clears the staff session token (browser glue: `localStorage`) so a reload stays signed in. */
    val onSessionPersist: Option[SessionToken] => Unit,
    /** Triggers a browser download from authenticated binary bytes (manufacturing PDFs). */
    val onDownloadBytes: (String, String, Array[Byte]) => Unit,
    val theme: mpbuilder.ui.kit.theme.ThemeController,
    /** Background loads (staff uploads); handlers never await them. */
    val loaders: Loaders,
    /** Download links of stored artwork files. */
    val blobLinks: BlobLinks,
    /** The order detail's staff artwork uploads (one slot at a time). */
    val staffUploads: FileUploads[StaffArtworkSlot, StaffArtworkSlot]
)(using val ec: ExecutionContext):

  /** Waits until background loads (uploads) have finished (tests). */
  def settled: Future[Unit] = loaders.settled

  // ── Role Helpers ───────────────────────────────────────────────────────────

  def currentRoles(authOpt: Option[StaffAuthResult]): Set[EmployeeRole] =
    authOpt.map(_.employee.roles).getOrElse(Set.empty)

  def canIntake(authOpt: Option[StaffAuthResult]): Boolean =
    val r = currentRoles(authOpt)
    r.contains(EmployeeRole.Operator) || r.contains(EmployeeRole.Manager) || r.contains(EmployeeRole.Admin)

  def canManage(authOpt: Option[StaffAuthResult]): Boolean =
    val r = currentRoles(authOpt)
    r.contains(EmployeeRole.Manager) || r.contains(EmployeeRole.Admin)

  def isAdmin(authOpt: Option[StaffAuthResult]): Boolean =
    currentRoles(authOpt).contains(EmployeeRole.Admin)

  // ── Internal Auth-Scoped Call Helper ───────────────────────────────────────

  private def withToken[A](f: SessionToken => Future[Either[BackofficeError, A]]): Future[Option[A]] =
    auth.get match
      case None            => Future.successful(None)
      case Some(staffAuth) =>
        f(staffAuth.session.token)
          .map {
            case Right(v)                                                                                => Some(v)
            case Left(err @ (BackofficeError.Unauthenticated(_) | BackofficeError.NotAnEmployeeSession)) =>
              auth.set(None)
              onSessionPersist(None)
              errorBanner.set(Some(err.message))
              None
            case Left(err) =>
              errorBanner.set(Some(err.message))
              None
          }
          .recover { case NonFatal(e) =>
            errorBanner.set(Some(Option(e.getMessage).getOrElse(e.toString)))
            None
          }

  /** Company registry (ARES) lookup for the customer forms; errors stay in the form (no error banner). */
  def lookupCompany(query: String): Future[Either[CompanyLookupError, RegisteredCompany]] =
    auth.get match
      case None            => Future.successful(Left(CompanyLookupError.RegistryUnavailable("not signed in")))
      case Some(staffAuth) =>
        client
          .lookupCompany(staffAuth.session.token, query)
          .map(_.left.map {
            case BackofficeError.CompanyLookupFailure(err) => err
            case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
          })
          .recover { case NonFatal(e) =>
            Left(CompanyLookupError.RegistryUnavailable(Option(e.getMessage).getOrElse(e.toString)))
          }

  def showToast(msg: String): Unit = toast.show(msg)
  def dismissToast: Unit           = toast.dismiss
  def dismissError: Unit           = errorBanner.set(None)

  // ── Language ───────────────────────────────────────────────────────────────

  def setLanguage(lang: Language): Unit =
    i18n.setLanguage(lang)
    onLanguagePersist(lang)

  // ── Authentication ─────────────────────────────────────────────────────────

  def login(emailRaw: String, passwordRaw: String): Future[Either[String, StaffAuthResult]] =
    errorBanner.set(None)
    busy.set(true)
    val validated = (EmailAddress(emailRaw.trim).toEither, NonEmptyString(passwordRaw).toEither) match
      case (Left(e), _)           => Left(e.mkString(", "))
      case (_, Left(e))           => Left(e.mkString(", "))
      case (Right(em), Right(pw)) => Right((em, pw))
    val fut: Future[Either[String, StaffAuthResult]] = validated match
      case Left(msg)       => Future.successful(Left(msg))
      case Right((em, pw)) =>
        client
          .loginStaff(em, pw)
          .flatMap {
            case Right(staffAuth) =>
              auth.set(Some(staffAuth))
              onSessionPersist(Some(staffAuth.session.token))
              refreshCurrentRoute.map { _ =>
                showToast(i18n.now("adm-toast-signed-in", Map("name" -> staffAuth.employee.displayName.value)))
                Right(staffAuth)
              }
            case Left(err) =>
              Future.successful(Left(err.message))
          }
          .recover { case NonFatal(e) =>
            Left(Option(e.getMessage).getOrElse(e.toString))
          }
    fut.map { res =>
      busy.set(false)
      res
    }

  def logout: Future[Unit] =
    val logoutCall = auth.get match
      case Some(sa) => client.logoutStaff(sa.session.token).recover { case NonFatal(_) => () }
      case None     => Future.unit
    logoutCall.map { _ =>
      auth.set(None)
      onSessionPersist(None)
      dashboard.set(None)
      orders.set(Nil)
      selectedOrder.set(None)
      selectedOrderArtwork.set(Nil)
      customers.set(Nil)
      selectedCustomer.set(None)
      staffMembers.set(Nil)
      errorBanner.set(None)
      showToast(i18n.now("adm-toast-signed-out"))
    }

  // ── Routing & Data Loading ─────────────────────────────────────────────────

  def navigate(next: AdminRoute, syncHash: Boolean = true): Future[Unit] =
    val prev = route.get
    // Leaving a page interrupts its running upload (nothing is claimed).
    if prev != next then staffUploads.cancelAll
    mobileNavOpen.set(false)
    errorBanner.set(None)
    route.set(next)
    if syncHash then onRouteChange(next)
    refreshRoute(next)

  def refreshCurrentRoute: Future[Unit] =
    refreshRoute(route.get)

  def refreshRoute(r: AdminRoute): Future[Unit] =
    auth.get match
      case None    => Future.unit
      case Some(_) =>
        r match
          case AdminRoute.Dashboard            => refreshDashboard
          case AdminRoute.Orders               => refreshOrders
          case AdminRoute.OrderDetail(orderId) => refreshOrderDetail(orderId)
          case AdminRoute.Catalog              => refreshCatalog
          case AdminRoute.Pricing              => refreshPricing
          case AdminRoute.Customers            => refreshCustomers
          case AdminRoute.StaffAndSettings     => refreshStaffAndSettings

  def refreshDashboard: Future[Unit] =
    withToken(t => client.getDashboardSummary(t)).map {
      case Some(d) => dashboard.set(Some(d))
      case None    => ()
    }

  def refreshOrders: Future[Unit] =
    withToken(tok => client.listOrders(tok, OrderFilter())).map {
      case Some(list) => orders.set(list)
      case None       => ()
    }

  def refreshOrderDetail(orderId: OrderId): Future[Unit] =
    for
      ordOpt  <- withToken(tok => client.getOrder(tok, orderId))
      artOpt  <- withToken(tok => client.listOrderArtwork(tok, orderId))
      snapOpt <- withToken(tok => client.listOrderDesignSnapshots(tok, orderId))
      outOpt  <- withToken(tok => client.listOrderProductionOutputs(tok, orderId))
      _       <-
        if productionProfiles.get.isEmpty then
          withToken(t => client.listProductionProfiles(t)).map(_.foreach(productionProfiles.set))
        else Future.unit
    yield
      selectedOrder.set(ordOpt)
      selectedOrderArtwork.set(artOpt.getOrElse(Nil))
      selectedOrderSnapshots.set(snapOpt.getOrElse(Nil))
      selectedOrderProductionOutputs.set(outOpt.getOrElse(Nil))

  def refreshCatalog: Future[Unit] =
    for
      catOpt   <- withToken(t => client.getCatalog(t))
      rulesOpt <- withToken(t => client.getRuleset(t))
    yield
      catOpt.foreach(c => catalog.set(Some(c)))
      rulesOpt.foreach(r => ruleset.set(Some(r)))

  def refreshPricing: Future[Unit] =
    for
      catOpt  <- withToken(t => client.getCatalog(t))
      plOpt   <- withToken(t => client.listPricelists(t))
      agrOpt  <- withToken(t => client.listAgreements(t))
      prOpt   <- withToken(t => client.listPromoCodes(t))
      csOpt   <- withToken(t => client.listCostSheets(t))
      custOpt <- withToken(tok => client.listCustomers(tok, CustomerFilter()))
    yield
      catOpt.foreach(c => catalog.set(Some(c)))
      plOpt.foreach(pricelists.set)
      agrOpt.foreach(agreements.set)
      prOpt.foreach(promoCodes.set)
      csOpt.foreach(costSheets.set)
      custOpt.foreach(customers.set)

  def refreshCustomers: Future[Unit] =
    for
      res    <- withToken(tok => client.listCustomers(tok, CustomerFilter()))
      agrOpt <- withToken(t => client.listAgreements(t))
      ordOpt <- withToken(tok => client.listOrders(tok, OrderFilter()))
      _ = res.foreach(customers.set)
      _ = agrOpt.foreach(agreements.set)
      _ = ordOpt.foreach(orders.set)
      _ <- selectedCustomer.get match
        case Some(d) => selectCustomer(d.customer.id)
        case None    => Future.unit
    yield ()

  def openCustomerPricing(customerId: CustomerId): Future[Unit] =
    pricingFocusTab.set("agreements")
    pricingFocusCustomerId.set(Some(customerId))
    navigate(AdminRoute.Pricing)

  def selectCustomer(id: CustomerId): Future[Unit] =
    withToken(tok => client.getCustomerDetail(tok, id)).map {
      case Some(d) => selectedCustomer.set(Some(d))
      case None    => ()
    }

  def refreshStaffAndSettings: Future[Unit] =
    val staffFut =
      if canManage(auth.get) then withToken(t => client.listStaffMembers(t)).map(_.foreach(staffMembers.set))
      else
        staffMembers.set(Nil)
        Future.unit
    for
      _    <- staffFut
      dOpt <- withToken(t => client.getStoreDeliverySettings(t))
    yield dOpt.foreach(d => deliverySettings.set(Some(d)))

  // ── Order Intake Mutations ─────────────────────────────────────────────────

  private def applyOrderUpdate(resOpt: Option[OrderView]): Future[Unit] =
    resOpt match
      case None          => Future.unit
      case Some(updated) =>
        selectedOrder.set(Some(updated))
        for
          _ <- refreshOrders
          _ <- refreshDashboard
        yield
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-order-updated"))

  def acceptOrder(orderId: OrderId, noteRaw: String = ""): Future[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.acceptOrder(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def confirmOrderPayment(orderId: OrderId, noteRaw: String = ""): Future[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.confirmOrderPayment(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def markOrderPaymentStatus(orderId: OrderId, status: PaymentStatus, noteRaw: String = ""): Future[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.markOrderPaymentStatus(tok, orderId, status, noteOpt)).flatMap(applyOrderUpdate)

  def editOrderLine(cmd: EditOrderLineCmd): Future[Unit] =
    withToken(tok => client.editOrderLine(tok, cmd)).flatMap(applyOrderUpdate)

  def putOrderOnHold(orderId: OrderId, reasonRaw: String): Future[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_) =>
        errorBanner.set(Some("Please enter a reason to put this order on hold."))
        Future.unit
      case Right(reason) =>
        withToken(tok => client.putOrderOnHold(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def resumeOrderFromHold(orderId: OrderId, noteRaw: String = ""): Future[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.resumeOrderFromHold(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def advanceOrderStage(orderId: OrderId, target: OrderStatus, noteRaw: String = ""): Future[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.advanceOrderStage(tok, orderId, target, noteOpt)).flatMap(applyOrderUpdate)

  def cancelOrder(orderId: OrderId, reasonRaw: String): Future[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_) =>
        errorBanner.set(Some("Please enter a cancellation reason."))
        Future.unit
      case Right(reason) =>
        withToken(tok => client.cancelOrder(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def addOrderNote(orderId: OrderId, textRaw: String): Future[Unit] =
    NonEmptyString(textRaw.trim).toEither match
      case Left(_) =>
        errorBanner.set(Some("Note text must not be empty."))
        Future.unit
      case Right(text) =>
        withToken(tok => client.addOrderInternalNote(tok, orderId, text)).flatMap(applyOrderUpdate)

  def approveArtwork(orderId: OrderId, artworkId: ArtworkId, overrideFailures: Boolean): Future[Unit] =
    withToken(tok => client.approveArtwork(tok, artworkId, overrideFailures)).flatMap {
      case Some(_) =>
        refreshOrderDetail(orderId).map(_ => showToast(i18n.now("adm-toast-saved")))
      case None => Future.unit
    }

  def requestArtworkChanges(orderId: OrderId, artworkId: ArtworkId, notesRaw: String): Future[Unit] =
    NonEmptyString(notesRaw.trim).toEither match
      case Left(_) =>
        errorBanner.set(Some("Please describe the required artwork changes."))
        Future.unit
      case Right(notes) =>
        withToken(tok => client.requestArtworkChanges(tok, artworkId, notes)).flatMap {
          case Some(_) =>
            refreshOrderDetail(orderId).map(_ => showToast(i18n.now("adm-toast-saved")))
          case None => Future.unit
        }

  def rejectArtwork(orderId: OrderId, artworkId: ArtworkId, reasonRaw: String): Future[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_) =>
        errorBanner.set(Some("Please provide a rejection reason."))
        Future.unit
      case Right(reason) =>
        withToken(tok => client.rejectArtwork(tok, artworkId, reason)).flatMap {
          case Some(_) =>
            refreshOrderDetail(orderId).map(_ => showToast(i18n.now("adm-toast-saved")))
          case None => Future.unit
        }

  private def staffToken: Future[Either[UploadIssue, SessionToken]] =
    Future.successful(auth.get.map(_.session.token).toRight(UploadIssue.SignInRequired))

  /** Claims a finished staff upload for its slot, then refreshes the order. */
  private def claimStaffUpload(
      job: UploadJob[StaffArtworkSlot],
      upload: UploadId
  ): Future[Either[UploadIssue, Unit]] =
    def payload(trim: Dimension2D): StaffArtworkUploadPayload =
      val inferred = ArtworkComponents.toUploadPayload(job.file, upload, trim, None)
      StaffArtworkUploadPayload(
        file = inferred.file,
        resolutionDpi = inferred.resolutionDpi,
        bleedMm = inferred.bleedMm,
        colorSpace = inferred.colorSpace,
        pageCount = inferred.pageCount,
        fontsEmbedded = inferred.fontsEmbedded
      )
    staffToken.flatMap {
      case Left(issue)  => Future.successful(Left(issue))
      case Right(token) =>
        val (orderId, claimFut) = job.target match
          case StaffArtworkSlot.Revision(orderId, artworkId, trim) =>
            orderId -> client.uploadStaffArtworkRevision(token, orderId, artworkId, payload(trim))
          case StaffArtworkSlot.Line(orderId, lineIndex, key, trim) =>
            orderId -> client.uploadStaffOrderLineArtwork(token, orderId, lineIndex, key, payload(trim))
        claimFut.flatMap {
          case Left(err) => Future.successful(Left(UploadIssue.fromBackoffice(err)))
          case Right(_)  =>
            refreshOrderDetail(orderId).map { _ =>
              showToast(i18n.now("adm-od-artwork-uploaded-toast"))
              Right(())
            }
        }
    }

  def rerunArtworkPreflight(orderId: OrderId, artworkId: ArtworkId): Future[Unit] =
    withToken(tok => client.rerunArtworkPreflight(tok, orderId, artworkId)).flatMap {
      case Some(_) =>
        refreshOrderDetail(orderId).map(_ => showToast(i18n.now("adm-od-artwork-preflight-toast")))
      case None => Future.unit
    }

  def notifyLinkCopied(url: String): Unit =
    showToast(i18n.now("adm-od-artwork-link-copied"))

  // ── Manufacturing PDFs (Backoffice-Only) ───────────────────────────────────

  def generateProductionPdf(
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): Future[Unit] =
    generatingProductionFor.set(Some(snapshotId))
    withToken(tok => client.generateProductionPdf(tok, orderId, snapshotId, profileId)).flatMap { res =>
      generatingProductionFor.set(None)
      res match
        case Some(_) =>
          refreshOrderDetail(orderId).map(_ => showToast(i18n.now("adm-od-pdf-generated-toast")))
        case None => Future.unit
    }

  def downloadProductionPdf(outputId: ProductionOutputId, role: ProductionFileRole): Future[Unit] =
    withToken(tok => client.downloadProductionFile(tok, outputId, role)).map {
      case None                  => ()
      case Some((file, content)) =>
        BlobStorage.collect(content.body) match
          case Right(bytes) =>
            onDownloadBytes(file.fileName.value, content.info.contentType.value, bytes)
          case Left(err) =>
            errorBanner.set(Some(err.message))
    }

  // ── Catalog Mutations ──────────────────────────────────────────────────────

  private def applyCatalogUpdate(resOpt: Option[ProductCatalog], deleted: Boolean = false): Unit =
    resOpt.foreach { updated =>
      catalog.set(Some(updated))
      UiRuntime.run(onDataMutated())
      showToast(i18n.now(if deleted then "adm-toast-deleted" else "adm-toast-saved"))
    }

  def upsertCategory(cat: ProductCategory): Future[Unit] =
    withToken(tok => client.upsertCategory(tok, cat)).map(applyCatalogUpdate(_))

  def deleteCategory(id: CategoryId): Future[Unit] =
    withToken(tok => client.deleteCategory(tok, id)).map(applyCatalogUpdate(_, deleted = true))

  def upsertMaterial(m: Material): Future[Unit] =
    withToken(tok => client.upsertMaterial(tok, m)).map(applyCatalogUpdate(_))

  def deleteMaterial(id: MaterialId): Future[Unit] =
    withToken(tok => client.deleteMaterial(tok, id)).map(applyCatalogUpdate(_, deleted = true))

  def upsertFinish(f: Finish): Future[Unit] =
    withToken(tok => client.upsertFinish(tok, f)).map(applyCatalogUpdate(_))

  def deleteFinish(id: FinishId): Future[Unit] =
    withToken(tok => client.deleteFinish(tok, id)).map(applyCatalogUpdate(_, deleted = true))

  def upsertPrintingMethod(pm: PrintingMethod): Future[Unit] =
    withToken(tok => client.upsertPrintingMethod(tok, pm)).map(applyCatalogUpdate(_))

  def deletePrintingMethod(id: PrintingMethodId): Future[Unit] =
    withToken(tok => client.deletePrintingMethod(tok, id)).map(applyCatalogUpdate(_, deleted = true))

  def upsertShowcaseListing(sl: ShowcaseListing): Future[Unit] =
    withToken(tok => client.upsertShowcaseListing(tok, sl)).map(applyCatalogUpdate(_))

  def deleteShowcaseListing(catId: CategoryId): Future[Unit] =
    withToken(tok => client.deleteShowcaseListing(tok, catId)).map(applyCatalogUpdate(_, deleted = true))

  def upsertRule(rule: CompatibilityRule): Future[Unit] =
    withToken(tok => client.upsertRule(tok, rule)).map {
      case Some(rs) =>
        ruleset.set(Some(rs))
        UiRuntime.run(onDataMutated())
        showToast(i18n.now("adm-toast-saved"))
      case None => ()
    }

  def deleteRule(id: RuleId): Future[Unit] =
    withToken(tok => client.deleteRule(tok, id)).map {
      case Some(rs) =>
        ruleset.set(Some(rs))
        UiRuntime.run(onDataMutated())
        showToast(i18n.now("adm-toast-deleted"))
      case None => ()
    }

  // ── Pricing Mutations & Simulation ─────────────────────────────────────────

  def simulateMargin(cmd: MarginSimulationCmd): Future[Option[MarginSimulationResult]] =
    withToken(tok => client.simulateMargin(tok, cmd))

  def savePromoCode(promo: PromoCode): Future[Unit] =
    withToken(tok => client.savePromoCode(tok, promo)).flatMap {
      case Some(_) =>
        refreshPricing.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-saved"))
        }
      case None => Future.unit
    }

  def togglePromoActive(id: DiscountCodeId, active: Boolean): Future[Unit] =
    withToken(tok => client.setPromoCodeActive(tok, id, active)).flatMap {
      case Some(_) =>
        refreshPricing.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-saved"))
        }
      case None => Future.unit
    }

  def deletePromoCode(id: DiscountCodeId): Future[Unit] =
    withToken(tok => client.deletePromoCode(tok, id)).flatMap {
      case Some(_) =>
        refreshPricing.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-deleted"))
        }
      case None => Future.unit
    }

  def saveAgreement(agr: CustomerPriceAgreement): Future[Unit] =
    withToken(tok => client.saveAgreement(tok, agr)).flatMap {
      case Some(_) =>
        refreshPricing.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-saved"))
        }
      case None => Future.unit
    }

  /** Saves `agr`; when it replaces an agreement with a different target/currency (re-targeted in the
    * editor), the previous one is deleted afterwards. Returns whether the save succeeded.
    */
  def replaceAgreement(previous: Option[(AgreementTarget, Currency)], agr: CustomerPriceAgreement): Future[Boolean] =
    withToken(tok => client.saveAgreement(tok, agr)).flatMap {
      case Some(_) =>
        val stale      = previous.filter((t, c) => t != agr.target || c != agr.currency)
        val deletePrev = stale match
          case Some((t, c)) => withToken(tok => client.deleteAgreement(tok, t, c)).map(_ => ())
          case None         => Future.unit
        for
          _ <- deletePrev
          _ <- refreshPricing
        yield
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-saved"))
          true
      case None => Future.successful(false)
    }

  def deleteAgreement(target: AgreementTarget, currency: Currency): Future[Unit] =
    withToken(tok => client.deleteAgreement(tok, target, currency)).flatMap {
      case Some(_) =>
        refreshPricing.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-deleted"))
        }
      case None => Future.unit
    }

  def savePricelist(pl: Pricelist): Future[Unit] =
    withToken(tok => client.savePricelist(tok, pl)).flatMap {
      case Some(_) =>
        refreshPricing.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-saved"))
        }
      case None => Future.unit
    }

  def saveCostSheet(sheet: ProductionCostSheet): Future[Unit] =
    withToken(tok => client.saveCostSheet(tok, sheet)).flatMap {
      case Some(_) =>
        refreshPricing.map(_ => showToast(i18n.now("adm-toast-saved")))
      case None => Future.unit
    }

  // ── Customer Mutations ─────────────────────────────────────────────────────

  private def afterCustomerMutation(id: CustomerId): Future[Unit] =
    for
      _ <- refreshCustomers
      _ <- selectCustomer(id)
      _ <- refreshDashboard
    yield
      UiRuntime.run(onDataMutated())
      showToast(i18n.now("adm-toast-saved"))

  /** Runs a customer mutation; on success refreshes lists + detail and returns `true` (editors close only then). */
  private def customerMutation(id: CustomerId)(
      f: SessionToken => Future[Either[BackofficeError, CustomerView]]
  ): Future[Boolean] =
    withToken(f).flatMap {
      case Some(_) => afterCustomerMutation(id).map(_ => true)
      case None    => Future.successful(false)
    }

  private def withReason(reasonRaw: String, missingMsg: String)(f: NonEmptyString => Future[Boolean]): Future[Boolean] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_) =>
        errorBanner.set(Some(missingMsg))
        Future.successful(false)
      case Right(reason) => f(reason)

  /** Registers a customer and returns its id on success (so the view can open the new record). */
  def registerCustomer(cmd: RegisterCustomerCmd): Future[Option[CustomerId]] =
    withToken(tok => client.registerCustomer(tok, cmd)).flatMap {
      case Some(c) => afterCustomerMutation(c.id).map(_ => Some(c.id))
      case None    => Future.successful(None)
    }

  def approveCustomer(id: CustomerId): Future[Boolean] =
    customerMutation(id)(tok => client.approveCustomer(tok, id))

  def suspendCustomer(id: CustomerId, reasonRaw: String): Future[Boolean] =
    withReason(reasonRaw, "Please enter a suspension reason.")(reason =>
      customerMutation(id)(tok => client.suspendCustomer(tok, id, reason))
    )

  def deactivateCustomer(id: CustomerId, reasonRaw: String): Future[Boolean] =
    withReason(reasonRaw, "Please enter a deactivation reason.")(reason =>
      customerMutation(id)(tok => client.deactivateCustomer(tok, id, reason))
    )

  def changeCustomerTier(id: CustomerId, tier: CustomerTier): Future[Boolean] =
    customerMutation(id)(tok => client.changeCustomerTier(tok, id, tier))

  def grantCustomerPaymentTerms(id: CustomerId, terms: PaymentTerms): Future[Boolean] =
    customerMutation(id)(tok => client.grantCustomerPaymentTerms(tok, id, terms))

  def addCustomerNote(id: CustomerId, textRaw: String): Future[Boolean] =
    withReason(textRaw, "Note text must not be empty.")(text =>
      customerMutation(id)(tok => client.addCustomerNote(tok, id, text))
    )

  def updateCustomerProfile(cmd: UpdateCustomerProfileCmd): Future[Boolean] =
    customerMutation(cmd.id)(tok => client.updateCustomerProfile(tok, cmd))

  /** Opens a customer's detail in the Customers screen (e.g. from the dashboard approvals queue). */
  def openCustomer(id: CustomerId): Future[Unit] =
    selectCustomer(id).flatMap(_ => navigate(AdminRoute.Customers))

  // ── Staff & Store Settings Mutations ───────────────────────────────────────

  def createStaffMember(cmd: CreateStaffCmd): Future[Unit] =
    withToken(tok => client.createStaffMember(tok, cmd)).flatMap {
      case Some(_) =>
        refreshStaffAndSettings.map(_ => showToast(i18n.now("adm-toast-saved")))
      case None => Future.unit
    }

  def updateStaffRoles(id: EmployeeId, roles: Set[EmployeeRole]): Future[Unit] =
    if roles.isEmpty then
      errorBanner.set(Some("A staff member must have at least one role."))
      Future.unit
    else
      withToken(tok => client.updateStaffRoles(tok, id, roles)).flatMap {
        case Some(_) =>
          refreshStaffAndSettings.map(_ => showToast(i18n.now("adm-toast-saved")))
        case None => Future.unit
      }

  def setStaffActive(id: EmployeeId, active: Boolean): Future[Unit] =
    withToken(tok => client.setStaffActive(tok, id, active)).flatMap {
      case Some(_) =>
        refreshStaffAndSettings.map(_ => showToast(i18n.now("adm-toast-saved")))
      case None => Future.unit
    }

  def upsertPickupLocation(loc: ShopPickupLocation): Future[Unit] =
    withToken(tok => client.upsertPickupLocation(tok, loc)).flatMap {
      case Some(_) =>
        refreshStaffAndSettings.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-saved"))
        }
      case None => Future.unit
    }

  def deletePickupLocation(id: DeliveryOptionId): Future[Unit] =
    withToken(tok => client.deletePickupLocation(tok, id)).flatMap {
      case Some(_) =>
        refreshStaffAndSettings.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-deleted"))
        }
      case None => Future.unit
    }

  def upsertCourierOption(opt: CourierServiceOption): Future[Unit] =
    withToken(tok => client.upsertCourierOption(tok, opt)).flatMap {
      case Some(_) =>
        refreshStaffAndSettings.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-saved"))
        }
      case None => Future.unit
    }

  def deleteCourierOption(currency: Currency, id: DeliveryOptionId): Future[Unit] =
    withToken(tok => client.deleteCourierOption(tok, currency, id)).flatMap {
      case Some(_) =>
        refreshStaffAndSettings.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-deleted"))
        }
      case None => Future.unit
    }

  def upsertBankAccount(currency: Currency, account: BankAccountConfig): Future[Unit] =
    withToken(tok => client.upsertBankAccount(tok, currency, account)).flatMap {
      case Some(_) =>
        refreshStaffAndSettings.map { _ =>
          UiRuntime.run(onDataMutated())
          showToast(i18n.now("adm-toast-saved"))
        }
      case None => Future.unit
    }

object BackofficeState:

  def init(
      client: BackofficeClient,
      i18n: AppI18n[Language],
      initialRoute: AdminRoute = AdminRoute.Dashboard,
      onRouteChange: AdminRoute => Unit = _ => (),
      onLanguagePersist: Language => Unit = _ => (),
      onDataMutated: () => Any = () => (),
      theme: Option[mpbuilder.ui.kit.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise cleared and the login gate is shown. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: Option[SessionToken] => Unit = _ => (),
      onDownloadBytes: (String, String, Array[Byte]) => Unit = (_, _, _) => (),
      /** Load the initial route's data for a resumed session now. The unified SPA passes `false` when it boots
        * into the storefront: staff data then loads on the first `navigate` into `#/admin` instead of delaying
        * the storefront's first paint.
        */
      loadRouteData: Boolean = true
  )(
      /** Sends picked files to the backoffice (in-process for the static demo, HTTP against the API server). */
      uploads: UploadTransport,
      blobLinks: BlobLinks
  )(using UiScope, ExecutionContext): Future[BackofficeState] =
    val themeCtl = theme.getOrElse(mpbuilder.ui.kit.theme.ThemeController.make())
    resumeSession(client, savedSession).flatMap { resumedAuth =>
      (savedSession, resumedAuth) match
        case (Some(_), None) => onSessionPersist(None)
        case (_, Some(sa))   => onSessionPersist(Some(sa.session.token))
        case (None, None)    => ()
      val loaders  = Loaders.make()
      val staffUps = FileUploads.make[StaffArtworkSlot, StaffArtworkSlot](identity)
      val state    = new BackofficeState(
        client = client,
        i18n = i18n,
        route = VarRef(initialRoute),
        auth = VarRef(resumedAuth),
        dashboard = VarRef(None),
        orders = VarRef(Nil),
        orderStatusFilter = VarRef(None),
        orderSearch = VarRef(""),
        selectedOrder = VarRef(None),
        selectedOrderArtwork = VarRef(Nil),
        productionProfiles = VarRef(Nil),
        selectedOrderSnapshots = VarRef(Nil),
        selectedOrderProductionOutputs = VarRef(Nil),
        generatingProductionFor = VarRef(None),
        artworkPreview = ArtworkComponents.PreviewModal.Handle.make(blobLinks),
        catalog = VarRef(None),
        ruleset = VarRef(None),
        pricelists = VarRef(Nil),
        agreements = VarRef(Nil),
        promoCodes = VarRef(Nil),
        costSheets = VarRef(Nil),
        customers = VarRef(Nil),
        customerStatusFilter = VarRef(None),
        customerSearch = VarRef(""),
        selectedCustomer = VarRef(None),
        staffMembers = VarRef(Nil),
        deliverySettings = VarRef(None),
        pricingFocusTab = VarRef("simulator"),
        pricingFocusCustomerId = VarRef(None),
        mobileNavOpen = VarRef(false),
        toast = ToastState.init(),
        errorBanner = VarRef(None),
        busy = VarRef(false),
        onRouteChange = onRouteChange,
        onLanguagePersist = onLanguagePersist,
        onDataMutated = onDataMutated,
        onSessionPersist = onSessionPersist,
        onDownloadBytes = onDownloadBytes,
        theme = themeCtl,
        loaders = loaders,
        blobLinks = blobLinks,
        staffUploads = staffUps
      )
      staffUps.run(loaders, uploads)(state.staffToken)((job, id) => state.claimStaffUpload(job, id))
      val initLoad = resumedAuth match
        case Some(_) if loadRouteData => state.refreshCurrentRoute
        case _                        => Future.unit
      initLoad.map(_ => state)
    }

  private def resumeSession(client: BackofficeClient, saved: Option[SessionToken])(using
      ExecutionContext
  ): Future[Option[StaffAuthResult]] =
    saved match
      case None        => Future.successful(None)
      case Some(token) =>
        client
          .validateStaffSession(token)
          .map(_.toOption)
          .recover { case NonFatal(_) => None }
