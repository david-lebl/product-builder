package mpbuilder.admin.state

import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.{TableSort, TableState, ToastState}
import mpbuilder.ui.shared.components.ArtworkComponents
import mpbuilder.ui.files.*
import mpbuilder.ui.shared.files.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders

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

/** Shows a failure on the form field it is about, and leaves the other failures to the page's banner. */
type FieldErrors = PartialFunction[BackofficeError, UIO[Unit]]
object FieldErrors:
  val none: FieldErrors = PartialFunction.empty

/** Reactive Backoffice coordinator holding staff auth, routing, order intake, catalog, pricing, customers, staff & store settings. */
final class BackofficeState(
    val client: BackofficeFacade,
    val i18n: AppI18n[Language],
    val route: VarRef[AdminRoute],
    val auth: VarRef[Option[StaffAuthResult]],
    val dashboard: VarRef[Option[BackofficeDashboardSummary]],
    val orders: VarRef[List[OrderView]],
    /** Search, filters and open row of the order queue; here, because other pages open the queue filtered. */
    val ordersTable: VarRef[TableState[OrderId]],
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
    /** Like [[ordersTable]], for the customer list. */
    val customersTable: VarRef[TableState[CustomerId]],
    val selectedCustomer: VarRef[Option[CustomerDetailView]],
    val staffMembers: VarRef[List[StaffMemberView]],
    val deliverySettings: VarRef[Option[StoreDeliverySettingsView]],
    val pricingFocusTab: VarRef[String],
    val pricingFocusCustomerId: VarRef[Option[CustomerId]],
    val mobileNavOpen: VarRef[Boolean],
    val toast: ToastState,
    val errorBanner: VarRef[Option[String]],
    val busy: VarRef[Boolean],
    val onRouteChange: AdminRoute => UIO[Unit],
    val onLanguagePersist: Language => UIO[Unit],
    val onDataMutated: () => UIO[Unit],
    /** Persists or clears the staff session token (browser glue: `localStorage`) so a reload stays signed in. */
    val onSessionPersist: Option[SessionToken] => UIO[Unit],
    /** Triggers a browser download from authenticated binary bytes (manufacturing PDFs). */
    val onDownloadBytes: (String, String, Array[Byte]) => UIO[Unit],
    val theme: mpbuilder.ui.kit.theme.ThemeController,
    /** Background loads (staff uploads); handlers never await them. */
    val loaders: Loaders,
    /** Download links of stored artwork files. */
    val blobLinks: BlobLinks,
    /** The order detail's staff artwork uploads (one slot at a time). */
    val staffUploads: FileUploads[StaffArtworkSlot, StaffArtworkSlot]
):

  /** Waits until background loads (uploads) have finished (tests). */
  def settled: UIO[Unit] = loaders.settled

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

  /** An error that `onError` does not put on a field goes to the page's banner. */
  private def withToken[A](
      f: SessionToken => IO[BackofficeError, A],
      onError: FieldErrors = FieldErrors.none
  ): UIO[Option[A]] =
    auth.get.flatMap {
      case None            => ZIO.none
      case Some(staffAuth) =>
        (f(staffAuth.session.token)).either.flatMap {
          case Right(v)                                                                                => ZIO.some(v)
          case Left(err @ (BackofficeError.Unauthenticated(_) | BackofficeError.NotAnEmployeeSession)) =>
            ((auth.set(None) *> onSessionPersist(None)) *> errorBanner.set(Some(err.message))).as(None)
          case Left(err) =>
            onError.applyOrElse(err, e => errorBanner.set(Some(e.message))).as(None)
        }
    }

  /** Company registry (ARES) lookup for the customer forms; errors stay in the form (no error banner). */
  def lookupCompany(query: String): IO[CompanyLookupError, RegisteredCompany] =
    auth.get.flatMap {
      case None            => ZIO.fail(CompanyLookupError.RegistryUnavailable("not signed in"))
      case Some(staffAuth) =>
        client.lookupCompany(staffAuth.session.token, query).mapError {
          case BackofficeError.CompanyLookupFailure(err) => err
          case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
        }
    }

  def showToast(msg: String): UIO[Unit] = toast.show(msg)
  def dismissToast: UIO[Unit]           = toast.dismissAll
  def dismissError: UIO[Unit]           = errorBanner.set(None)

  // ── Language ───────────────────────────────────────────────────────────────

  def setLanguage(lang: Language): UIO[Unit] =
    for
      _ <- i18n.setLanguage(lang)
      _ <- onLanguagePersist(lang)
    yield ()

  // ── Authentication ─────────────────────────────────────────────────────────

  def login(email: EmailAddress, password: NonEmptyString): IO[BackofficeError, StaffAuthResult] =
    errorBanner.set(None) *>
      client.loginStaff(email, password).tap { staffAuth =>
        for
          _   <- auth.set(Some(staffAuth))
          _   <- onSessionPersist(Some(staffAuth.session.token))
          _   <- refreshCurrentRoute
          msg <- i18n.now("adm-toast-signed-in", Map("name" -> staffAuth.employee.displayName.value))
          _   <- showToast(msg)
        yield ()
      }

  def logout: UIO[Unit] =
    for
      curr <- auth.get
      _    <- curr match
        case Some(sa) => client.logoutStaff(sa.session.token)
        case None     => ZIO.unit
      _   <- auth.set(None)
      _   <- onSessionPersist(None)
      _   <- dashboard.set(None)
      _   <- orders.set(Nil)
      _   <- selectedOrder.set(None)
      _   <- selectedOrderArtwork.set(Nil)
      _   <- customers.set(Nil)
      _   <- selectedCustomer.set(None)
      _   <- staffMembers.set(Nil)
      _   <- errorBanner.set(None)
      msg <- i18n.now("adm-toast-signed-out")
      _   <- showToast(msg)
    yield ()

  // ── Routing & Data Loading ─────────────────────────────────────────────────

  def navigate(next: AdminRoute, syncHash: Boolean = true): UIO[Unit] =
    for
      prev <- route.get
      // Leaving a page interrupts its running upload (nothing is claimed).
      _ <- if prev != next then staffUploads.cancelAll else ZIO.unit
      _ <- mobileNavOpen.set(false)
      _ <- errorBanner.set(None)
      _ <- route.set(next)
      _ <- if syncHash then onRouteChange(next) else ZIO.unit
      _ <- refreshRoute(next)
    yield ()

  def refreshCurrentRoute: UIO[Unit] =
    route.get.flatMap(refreshRoute)

  def refreshRoute(r: AdminRoute): UIO[Unit] =
    auth.get.flatMap {
      case None    => ZIO.unit
      case Some(_) =>
        r match
          case AdminRoute.Dashboard            => refreshDashboard
          case AdminRoute.Orders               => refreshOrders
          case AdminRoute.OrderDetail(orderId) => refreshOrderDetail(orderId)
          case AdminRoute.Catalog              => refreshCatalog
          case AdminRoute.Pricing              => refreshPricing
          case AdminRoute.Customers            => refreshCustomers
          case AdminRoute.StaffAndSettings     => refreshStaffAndSettings
    }

  def refreshDashboard: UIO[Unit] =
    for
      res <- withToken(t => client.getDashboardSummary(t))
      _   <- res match
        case Some(d) => dashboard.set(Some(d))
        case None    => ZIO.unit
    yield ()

  def refreshOrders: UIO[Unit] =
    for
      res <- withToken(tok => client.listOrders(tok, OrderFilter()))
      _   <- res match
        case Some(list) => orders.set(list)
        case None       => ZIO.unit
    yield ()

  def refreshOrderDetail(orderId: OrderId): UIO[Unit] =
    for
      ordOpt   <- withToken(tok => client.getOrder(tok, orderId))
      artOpt   <- withToken(tok => client.listOrderArtwork(tok, orderId))
      snapOpt  <- withToken(tok => client.listOrderDesignSnapshots(tok, orderId))
      outOpt   <- withToken(tok => client.listOrderProductionOutputs(tok, orderId))
      curProfs <- productionProfiles.get
      _        <-
        if curProfs.isEmpty then
          withToken(t => client.listProductionProfiles(t)).map(_.foreach(p => productionProfiles.set(p)))
        else ZIO.unit
      _ <- selectedOrder.set(ordOpt)
      _ <- selectedOrderArtwork.set(artOpt.getOrElse(Nil))
      _ <- selectedOrderSnapshots.set(snapOpt.getOrElse(Nil))
      _ <- selectedOrderProductionOutputs.set(outOpt.getOrElse(Nil))
    yield ()

  def refreshCatalog: UIO[Unit] =
    for
      catOpt   <- withToken(t => client.getCatalog(t))
      rulesOpt <- withToken(t => client.getRuleset(t))
      _        <- catOpt.map(c => catalog.set(Some(c))).getOrElse(ZIO.unit)
      _        <- rulesOpt.map(r => ruleset.set(Some(r))).getOrElse(ZIO.unit)
    yield ()

  def refreshPricing: UIO[Unit] =
    for
      catOpt  <- withToken(t => client.getCatalog(t))
      plOpt   <- withToken(t => client.listPricelists(t))
      agrOpt  <- withToken(t => client.listAgreements(t))
      prOpt   <- withToken(t => client.listPromoCodes(t))
      csOpt   <- withToken(t => client.listCostSheets(t))
      custOpt <- withToken(tok => client.listCustomers(tok, CustomerFilter()))
      _       <- catOpt.map(c => catalog.set(Some(c))).getOrElse(ZIO.unit)
      _       <- plOpt.map(pricelists.set).getOrElse(ZIO.unit)
      _       <- agrOpt.map(agreements.set).getOrElse(ZIO.unit)
      _       <- prOpt.map(promoCodes.set).getOrElse(ZIO.unit)
      _       <- csOpt.map(costSheets.set).getOrElse(ZIO.unit)
      _       <- custOpt.map(customers.set).getOrElse(ZIO.unit)
    yield ()

  def refreshCustomers: UIO[Unit] =
    for
      res    <- withToken(tok => client.listCustomers(tok, CustomerFilter()))
      agrOpt <- withToken(t => client.listAgreements(t))
      ordOpt <- withToken(tok => client.listOrders(tok, OrderFilter()))
      _      <- res.map(customers.set).getOrElse(ZIO.unit)
      _      <- agrOpt.map(agreements.set).getOrElse(ZIO.unit)
      _      <- ordOpt.map(orders.set).getOrElse(ZIO.unit)
      sel    <- selectedCustomer.get
      _      <- sel match
        case Some(d) => selectCustomer(d.customer.id)
        case None    => ZIO.unit
    yield ()

  /** Opens the order queue with only the orders in one of `statuses`; without any, all of them. */
  def openOrders(statuses: OrderStatusKind*): UIO[Unit] =
    ordersTable.update(BackofficeState.onlyStatuses(_, statuses.map(_.toString))) *> navigate(AdminRoute.Orders)

  /** Opens the customer list with only the customers in one of `statuses`; without any, all of them. */
  def openCustomers(statuses: CustomerStatus*): UIO[Unit] =
    customersTable.update(BackofficeState.onlyStatuses(_, statuses.map(_.toString))) *> navigate(AdminRoute.Customers)

  def openCustomerPricing(customerId: CustomerId): UIO[Unit] =
    for
      _ <- pricingFocusTab.set("agreements")
      _ <- pricingFocusCustomerId.set(Some(customerId))
      _ <- navigate(AdminRoute.Pricing)
    yield ()

  def selectCustomer(id: CustomerId): UIO[Unit] =
    for
      res <- withToken(tok => client.getCustomerDetail(tok, id))
      _   <- res.map(d => selectedCustomer.set(Some(d))).getOrElse(ZIO.unit)
    yield ()

  def refreshStaffAndSettings: UIO[Unit] =
    for
      curr <- auth.get
      _    <-
        if canManage(curr) then
          for
            sOpt <- withToken(t => client.listStaffMembers(t))
            _    <- sOpt.map(staffMembers.set).getOrElse(ZIO.unit)
          yield ()
        else staffMembers.set(Nil)
      dOpt <- withToken(t => client.getStoreDeliverySettings(t))
      _    <- dOpt.map(d => deliverySettings.set(Some(d))).getOrElse(ZIO.unit)
    yield ()

  // ── Order Intake Mutations ─────────────────────────────────────────────────

  private def applyOrderUpdate(resOpt: Option[OrderView]): UIO[Unit] =
    resOpt match
      case None          => ZIO.unit
      case Some(updated) =>
        for
          _   <- selectedOrder.set(Some(updated))
          _   <- refreshOrders
          _   <- refreshDashboard
          _   <- onDataMutated()
          msg <- i18n.now("adm-toast-order-updated")
          _   <- showToast(msg)
        yield ()

  def acceptOrder(orderId: OrderId, noteRaw: String = ""): UIO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.acceptOrder(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def confirmOrderPayment(orderId: OrderId, noteRaw: String = ""): UIO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.confirmOrderPayment(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def markOrderPaymentStatus(orderId: OrderId, status: PaymentStatus, noteRaw: String = ""): UIO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.markOrderPaymentStatus(tok, orderId, status, noteOpt)).flatMap(applyOrderUpdate)

  def editOrderLine(cmd: EditOrderLineCmd): UIO[Boolean] =
    withToken(tok => client.editOrderLine(tok, cmd)).flatMap(res => applyOrderUpdate(res).as(res.isDefined))

  def putOrderOnHold(orderId: OrderId, reasonRaw: String): UIO[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some("Please enter a reason to put this order on hold."))
      case Right(reason) =>
        withToken(tok => client.putOrderOnHold(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def resumeOrderFromHold(orderId: OrderId, noteRaw: String = ""): UIO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.resumeOrderFromHold(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def advanceOrderStage(orderId: OrderId, target: OrderStatus, noteRaw: String = ""): UIO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.advanceOrderStage(tok, orderId, target, noteOpt)).flatMap(applyOrderUpdate)

  def cancelOrder(orderId: OrderId, reasonRaw: String): UIO[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some("Please enter a cancellation reason."))
      case Right(reason) =>
        withToken(tok => client.cancelOrder(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def addOrderNote(orderId: OrderId, text: NonEmptyString): UIO[Boolean] =
    withToken(tok => client.addOrderInternalNote(tok, orderId, text)).flatMap(res =>
      applyOrderUpdate(res).as(res.isDefined)
    )

  def approveArtwork(orderId: OrderId, artworkId: ArtworkId, overrideFailures: Boolean): UIO[Unit] =
    for
      res <- withToken(tok => client.approveArtwork(tok, artworkId, overrideFailures))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshOrderDetail(orderId)
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def requestArtworkChanges(orderId: OrderId, artworkId: ArtworkId, notesRaw: String): UIO[Unit] =
    NonEmptyString(notesRaw.trim).toEither match
      case Left(_)      => errorBanner.set(Some("Please describe the required artwork changes."))
      case Right(notes) =>
        for
          res <- withToken(tok => client.requestArtworkChanges(tok, artworkId, notes))
          _   <- res match
            case Some(_) =>
              for
                _   <- refreshOrderDetail(orderId)
                msg <- i18n.now("adm-toast-saved")
                _   <- showToast(msg)
              yield ()
            case None => ZIO.unit
        yield ()

  def rejectArtwork(orderId: OrderId, artworkId: ArtworkId, reasonRaw: String): UIO[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some("Please provide a rejection reason."))
      case Right(reason) =>
        for
          res <- withToken(tok => client.rejectArtwork(tok, artworkId, reason))
          _   <- res match
            case Some(_) =>
              for
                _   <- refreshOrderDetail(orderId)
                msg <- i18n.now("adm-toast-saved")
                _   <- showToast(msg)
              yield ()
            case None => ZIO.unit
        yield ()

  private def staffToken: IO[UploadIssue, SessionToken] =
    auth.get.map(_.map(_.session.token)).someOrFail(UploadIssue.SignInRequired)

  /** Claims a finished staff upload for its slot, then refreshes the order. */
  private def claimStaffUpload(
      job: UploadJob[StaffArtworkSlot],
      upload: UploadId
  ): IO[UploadIssue, Unit] =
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
    for
      token   <- staffToken
      orderId <- job.target match
        case StaffArtworkSlot.Revision(orderId, artworkId, trim) =>
          client
            .uploadStaffArtworkRevision(token, orderId, artworkId, payload(trim))
            .mapError(UploadIssue.fromBackoffice)
            .as(orderId)
        case StaffArtworkSlot.Line(orderId, lineIndex, key, trim) =>
          client
            .uploadStaffOrderLineArtwork(token, orderId, lineIndex, key, payload(trim))
            .mapError(UploadIssue.fromBackoffice)
            .as(orderId)
      _   <- refreshOrderDetail(orderId)
      msg <- i18n.now("adm-od-artwork-uploaded-toast")
      _   <- showToast(msg)
    yield ()

  def rerunArtworkPreflight(orderId: OrderId, artworkId: ArtworkId): UIO[Unit] =
    for
      res <- withToken(tok => client.rerunArtworkPreflight(tok, orderId, artworkId))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshOrderDetail(orderId)
            msg <- i18n.now("adm-od-artwork-preflight-toast")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def notifyLinkCopied(url: String): UIO[Unit] =
    i18n.now("adm-od-artwork-link-copied").flatMap(showToast)

  // ── Manufacturing PDFs (Backoffice-Only) ───────────────────────────────────

  def generateProductionPdf(
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): UIO[Unit] =
    for
      _   <- generatingProductionFor.set(Some(snapshotId))
      res <- withToken(tok => client.generateProductionPdf(tok, orderId, snapshotId, profileId))
      _   <- generatingProductionFor.set(None)
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshOrderDetail(orderId)
            msg <- i18n.now("adm-od-pdf-generated-toast")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def downloadProductionPdf(outputId: ProductionOutputId, role: ProductionFileRole): UIO[Unit] =
    withToken(tok => client.downloadProductionFile(tok, outputId, role)).flatMap {
      case None                  => ZIO.unit
      case Some((file, content)) =>
        BlobStorage.collect(content.body).either.flatMap {
          case Right(bytes) =>
            onDownloadBytes(file.fileName.value, content.info.contentType.value, bytes)
          case Left(err) =>
            errorBanner.set(Some(err.message))
        }
    }

  // ── Catalog Mutations ──────────────────────────────────────────────────────

  private def applyCatalogUpdate(resOpt: Option[ProductCatalog], deleted: Boolean = false): UIO[Unit] =
    resOpt match
      case None          => ZIO.unit
      case Some(updated) =>
        for
          _   <- catalog.set(Some(updated))
          _   <- onDataMutated()
          msg <- i18n.now(if deleted then "adm-toast-deleted" else "adm-toast-saved")
          _   <- showToast(msg)
        yield ()

  def upsertCategory(cat: ProductCategory): UIO[Unit] =
    withToken(tok => client.upsertCategory(tok, cat)).flatMap(applyCatalogUpdate(_))

  def deleteCategory(id: CategoryId): UIO[Unit] =
    withToken(tok => client.deleteCategory(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertMaterial(m: Material): UIO[Unit] =
    withToken(tok => client.upsertMaterial(tok, m)).flatMap(applyCatalogUpdate(_))

  def deleteMaterial(id: MaterialId): UIO[Unit] =
    withToken(tok => client.deleteMaterial(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertFinish(f: Finish): UIO[Unit] =
    withToken(tok => client.upsertFinish(tok, f)).flatMap(applyCatalogUpdate(_))

  def deleteFinish(id: FinishId): UIO[Unit] =
    withToken(tok => client.deleteFinish(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertPrintingMethod(pm: PrintingMethod): UIO[Unit] =
    withToken(tok => client.upsertPrintingMethod(tok, pm)).flatMap(applyCatalogUpdate(_))

  def deletePrintingMethod(id: PrintingMethodId): UIO[Unit] =
    withToken(tok => client.deletePrintingMethod(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertShowcaseListing(sl: ShowcaseListing): UIO[Unit] =
    withToken(tok => client.upsertShowcaseListing(tok, sl)).flatMap(applyCatalogUpdate(_))

  def deleteShowcaseListing(catId: CategoryId): UIO[Unit] =
    withToken(tok => client.deleteShowcaseListing(tok, catId)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertRule(rule: CompatibilityRule): UIO[Unit] =
    for
      res <- withToken(tok => client.upsertRule(tok, rule))
      _   <- res match
        case Some(rs) =>
          for
            _   <- ruleset.set(Some(rs))
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def deleteRule(id: RuleId): UIO[Unit] =
    for
      res <- withToken(tok => client.deleteRule(tok, id))
      _   <- res match
        case Some(rs) =>
          for
            _   <- ruleset.set(Some(rs))
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-deleted")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  // ── Pricing Mutations & Simulation ─────────────────────────────────────────

  def simulateMargin(cmd: MarginSimulationCmd): UIO[Option[MarginSimulationResult]] =
    withToken(tok => client.simulateMargin(tok, cmd))

  def savePromoCode(promo: PromoCode): UIO[Boolean] =
    for
      res <- withToken(tok => client.savePromoCode(tok, promo))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield res.isDefined

  def togglePromoActive(id: DiscountCodeId, active: Boolean): UIO[Unit] =
    for
      res <- withToken(tok => client.setPromoCodeActive(tok, id, active))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def deletePromoCode(id: DiscountCodeId): UIO[Unit] =
    for
      res <- withToken(tok => client.deletePromoCode(tok, id))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-deleted")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def saveAgreement(agr: CustomerPriceAgreement): UIO[Unit] =
    for
      res <- withToken(tok => client.saveAgreement(tok, agr))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  /** Saves `agr`; when it replaces an agreement with a different target/currency (re-targeted in the
    * editor), the previous one is deleted afterwards. Returns whether the save succeeded.
    */
  def replaceAgreement(previous: Option[(AgreementTarget, Currency)], agr: CustomerPriceAgreement): UIO[Boolean] =
    for
      res <- withToken(tok => client.saveAgreement(tok, agr))
      ok  <- res match
        case Some(_) =>
          val stale = previous.filter((t, c) => t != agr.target || c != agr.currency)
          for
            _ <- stale match
              case Some((t, c)) => withToken(tok => client.deleteAgreement(tok, t, c)).unit
              case None         => ZIO.unit
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield true
        case None => ZIO.succeed(false)
    yield ok

  def deleteAgreement(target: AgreementTarget, currency: Currency): UIO[Unit] =
    for
      res <- withToken(tok => client.deleteAgreement(tok, target, currency))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-deleted")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def savePricelist(pl: Pricelist): UIO[Unit] =
    for
      res <- withToken(tok => client.savePricelist(tok, pl))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def saveCostSheet(sheet: ProductionCostSheet): UIO[Boolean] =
    for
      res <- withToken(tok => client.saveCostSheet(tok, sheet))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield res.isDefined

  // ── Customer Mutations ─────────────────────────────────────────────────────

  private def afterCustomerMutation(id: CustomerId): UIO[Unit] =
    for
      _   <- refreshCustomers
      sel <- selectedCustomer.get
      // The mutation may have run in the background while another customer was opened
      _   <- if sel.forall(_.customer.id == id) then selectCustomer(id) else ZIO.unit
      _   <- refreshDashboard
      _   <- onDataMutated()
      msg <- i18n.now("adm-toast-saved")
      _   <- showToast(msg)
    yield ()

  /** Runs a customer mutation; on success refreshes lists + detail and returns `true` (editors close only then). */
  private def customerMutation(id: CustomerId, onError: FieldErrors = FieldErrors.none)(
      f: SessionToken => IO[BackofficeError, CustomerView]
  ): UIO[Boolean] =
    withToken(f, onError).flatMap {
      case Some(_) => afterCustomerMutation(id).as(true)
      case None    => ZIO.succeed(false)
    }

  private def withReason(reasonRaw: String, missingMsg: String)(f: NonEmptyString => UIO[Boolean]): UIO[Boolean] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some(missingMsg)).as(false)
      case Right(reason) => f(reason)

  /** Registers a customer and returns its id on success (so the view can open the new record). */
  def registerCustomer(
      cmd: RegisterCustomerCmd,
      onError: FieldErrors = FieldErrors.none
  ): UIO[Option[CustomerId]] =
    withToken(tok => client.registerCustomer(tok, cmd), onError).flatMap {
      case Some(c) => selectedCustomer.set(None) *> afterCustomerMutation(c.id).as(Some(c.id))
      case None    => ZIO.none
    }

  def approveCustomer(id: CustomerId): UIO[Boolean] =
    customerMutation(id)(tok => client.approveCustomer(tok, id))

  def suspendCustomer(id: CustomerId, reasonRaw: String): UIO[Boolean] =
    withReason(reasonRaw, "Please enter a suspension reason.")(reason =>
      customerMutation(id)(tok => client.suspendCustomer(tok, id, reason))
    )

  def deactivateCustomer(id: CustomerId, reasonRaw: String): UIO[Boolean] =
    withReason(reasonRaw, "Please enter a deactivation reason.")(reason =>
      customerMutation(id)(tok => client.deactivateCustomer(tok, id, reason))
    )

  def changeCustomerTier(id: CustomerId, tier: CustomerTier): UIO[Boolean] =
    customerMutation(id)(tok => client.changeCustomerTier(tok, id, tier))

  def grantCustomerPaymentTerms(
      id: CustomerId,
      terms: PaymentTerms,
      onError: FieldErrors = FieldErrors.none
  ): UIO[Boolean] =
    customerMutation(id, onError)(tok => client.grantCustomerPaymentTerms(tok, id, terms))

  def addCustomerNote(id: CustomerId, text: NonEmptyString): UIO[Boolean] =
    customerMutation(id)(tok => client.addCustomerNote(tok, id, text))

  def updateCustomerProfile(cmd: UpdateCustomerProfileCmd, onError: FieldErrors = FieldErrors.none): UIO[Boolean] =
    customerMutation(cmd.id, onError)(tok => client.updateCustomerProfile(tok, cmd))

  /** Opens a customer's detail in the Customers screen (e.g. from the dashboard approvals queue or an order). */
  def openCustomer(id: CustomerId): UIO[Unit] =
    selectCustomer(id) *>
      customersTable.update(_.copy(selectedKey = Some(id), isCreating = false)) *>
      navigate(AdminRoute.Customers)

  // ── Staff & Store Settings Mutations ───────────────────────────────────────

  def createStaffMember(cmd: CreateStaffCmd, onError: FieldErrors = FieldErrors.none): UIO[Boolean] =
    for
      res <- withToken(tok => client.createStaffMember(tok, cmd), onError)
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield res.isDefined

  def updateStaffRoles(id: EmployeeId, roles: Set[EmployeeRole]): UIO[Unit] =
    if roles.isEmpty then errorBanner.set(Some("A staff member must have at least one role."))
    else
      for
        res <- withToken(tok => client.updateStaffRoles(tok, id, roles))
        _   <- res match
          case Some(_) =>
            for
              _   <- refreshStaffAndSettings
              msg <- i18n.now("adm-toast-saved")
              _   <- showToast(msg)
            yield ()
          case None => ZIO.unit
      yield ()

  def setStaffActive(id: EmployeeId, active: Boolean): UIO[Unit] =
    for
      res <- withToken(tok => client.setStaffActive(tok, id, active))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def upsertPickupLocation(loc: ShopPickupLocation): UIO[Boolean] =
    for
      res <- withToken(tok => client.upsertPickupLocation(tok, loc))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield res.isDefined

  def deletePickupLocation(id: DeliveryOptionId): UIO[Unit] =
    for
      res <- withToken(tok => client.deletePickupLocation(tok, id))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-deleted")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def upsertCourierOption(opt: CourierServiceOption): UIO[Boolean] =
    for
      res <- withToken(tok => client.upsertCourierOption(tok, opt))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield res.isDefined

  def deleteCourierOption(currency: Currency, id: DeliveryOptionId): UIO[Unit] =
    for
      res <- withToken(tok => client.deleteCourierOption(tok, currency, id))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-deleted")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield ()

  def upsertBankAccount(currency: Currency, account: BankAccountConfig): UIO[Boolean] =
    for
      res <- withToken(tok => client.upsertBankAccount(tok, currency, account))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => ZIO.unit
    yield res.isDefined

object BackofficeState:

  /** Id of the filter group by status in the order queue and in the customer list; its options are the enum names. */
  val StatusFilter: String = "status"

  /** The rows a dashboard figure counts: no other filter, search or open row stays. */
  private def onlyStatuses[K](table: TableState[K], statuses: Seq[String]): TableState[K] =
    table.copy(
      search = "",
      activeFilters = if statuses.isEmpty then Map.empty else Map(StatusFilter -> statuses.toSet),
      paging = table.paging.copy(index = 0),
      selectedKey = None,
      isCreating = false
    )

  def init(
      client: BackofficeFacade,
      i18n: AppI18n[Language],
      initialRoute: AdminRoute = AdminRoute.Dashboard,
      onRouteChange: AdminRoute => UIO[Unit] = _ => ZIO.unit,
      onLanguagePersist: Language => UIO[Unit] = _ => ZIO.unit,
      onDataMutated: () => UIO[Unit] = () => ZIO.unit,
      theme: Option[mpbuilder.ui.kit.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise cleared and the login gate is shown. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: Option[SessionToken] => UIO[Unit] = _ => ZIO.unit,
      onDownloadBytes: (String, String, Array[Byte]) => UIO[Unit] = (_, _, _) => ZIO.unit,
      /** Load the initial route's data for a resumed session now. The unified SPA passes `false` when it boots
        * into the storefront: staff data then loads on the first `navigate` into `#/admin` instead of delaying
        * the storefront's first paint.
        */
      loadRouteData: Boolean = true
  )(
      /** Sends picked files to the backoffice (in-process for the static demo, HTTP against the API server). */
      uploads: UploadTransport,
      blobLinks: BlobLinks
  ): URIO[Scope, BackofficeState] =
    for
      themeCtl    <- theme.fold(mpbuilder.ui.kit.theme.ThemeController.make())(t => ZIO.succeed(t))
      routeRef    <- VarRef.make[AdminRoute](initialRoute)
      resumedAuth <- resumeSession(client, savedSession)
      _           <- (savedSession, resumedAuth) match
        case (Some(_), None) => onSessionPersist(None)
        case (_, Some(sa))   => onSessionPersist(Some(sa.session.token))
        case (None, None)    => ZIO.unit
      authRef    <- VarRef.make[Option[StaffAuthResult]](resumedAuth)
      dashRef    <- VarRef.make[Option[BackofficeDashboardSummary]](None)
      ordersRef  <- VarRef.make[List[OrderView]](Nil)
      ordTable   <- TableState.init[OrderId](sort = Some(TableSort("number", ascending = false)))
      selOrdRef  <- VarRef.make[Option[OrderView]](None)
      selArtRef  <- VarRef.make[List[ArtworkSubmissionView]](Nil)
      profsRef   <- VarRef.make[List[ProductionProfile]](Nil)
      snapsRef   <- VarRef.make[List[DesignSnapshot]](Nil)
      outsRef    <- VarRef.make[List[ProductionOutput]](Nil)
      genForRef  <- VarRef.make[Option[DesignSnapshotId]](None)
      artPrevH   <- ArtworkComponents.PreviewModal.Handle.make(blobLinks)
      loaders    <- Loaders.make
      staffUps   <- FileUploads.make[StaffArtworkSlot, StaffArtworkSlot](identity)
      catRef     <- VarRef.make[Option[ProductCatalog]](None)
      rulesRef   <- VarRef.make[Option[CompatibilityRuleset]](None)
      plRef      <- VarRef.make[List[Pricelist]](Nil)
      agrRef     <- VarRef.make[List[CustomerPriceAgreement]](Nil)
      promoRef   <- VarRef.make[List[PromoCode]](Nil)
      costRef    <- VarRef.make[List[ProductionCostSheet]](Nil)
      custRef    <- VarRef.make[List[CustomerView]](Nil)
      custTable  <- TableState.init[CustomerId](sort = Some(TableSort("name")))
      selCustRef <- VarRef.make[Option[CustomerDetailView]](None)
      staffRef   <- VarRef.make[List[StaffMemberView]](Nil)
      delivRef   <- VarRef.make[Option[StoreDeliverySettingsView]](None)
      priTabRef  <- VarRef.make("simulator")
      priCustRef <- VarRef.make[Option[CustomerId]](None)
      mobNavRef  <- VarRef.make(false)
      toastRef   <- ToastState.init()
      errRef     <- VarRef.make[Option[String]](None)
      busyRef    <- VarRef.make(false)
      state = new BackofficeState(
        client,
        i18n,
        routeRef,
        authRef,
        dashRef,
        ordersRef,
        ordTable,
        selOrdRef,
        selArtRef,
        profsRef,
        snapsRef,
        outsRef,
        genForRef,
        artPrevH,
        catRef,
        rulesRef,
        plRef,
        agrRef,
        promoRef,
        costRef,
        custRef,
        custTable,
        selCustRef,
        staffRef,
        delivRef,
        priTabRef,
        priCustRef,
        mobNavRef,
        toastRef,
        errRef,
        busyRef,
        onRouteChange,
        onLanguagePersist,
        onDataMutated,
        onSessionPersist,
        onDownloadBytes,
        themeCtl,
        loaders,
        blobLinks,
        staffUps
      )
      _ <- staffUps.run(loaders, uploads)(state.staffToken)((job, id) => state.claimStaffUpload(job, id))
      _ <- resumedAuth match
        case Some(_) if loadRouteData => state.refreshCurrentRoute
        case _                        => ZIO.unit
    yield state

  private def resumeSession(client: BackofficeFacade, saved: Option[SessionToken]): UIO[Option[StaffAuthResult]] =
    saved match
      case None        => ZIO.none
      case Some(token) =>
        (client.validateStaffSession(token)).either.map {
          case Right(sa) => Some(sa)
          case _         => None
        }
