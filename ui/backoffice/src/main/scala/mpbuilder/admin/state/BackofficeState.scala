package mpbuilder.admin.state

import kyo.*
import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.kit.components.ToastState
import mpbuilder.ui.shared.components.ArtworkComponents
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
type FieldErrors = PartialFunction[BackofficeError, Unit < Async]
object FieldErrors:
  val none: FieldErrors = PartialFunction.empty

/** Reactive Backoffice coordinator holding staff auth, routing, order intake, catalog, pricing, customers, staff & store settings. */
final class BackofficeState(
    val client: BackofficeFacade,
    val i18n: AppI18n[Language],
    val route: SignalRef[AdminRoute],
    val auth: SignalRef[Option[StaffAuthResult]],
    val dashboard: SignalRef[Option[BackofficeDashboardSummary]],
    val orders: SignalRef[List[OrderView]],
    val orderStatusFilter: SignalRef[Option[OrderStatusKind]],
    val orderSearch: SignalRef[String],
    val selectedOrder: SignalRef[Option[OrderView]],
    val selectedOrderArtwork: SignalRef[List[ArtworkSubmissionView]],
    val productionProfiles: SignalRef[List[ProductionProfile]],
    val selectedOrderSnapshots: SignalRef[List[DesignSnapshot]],
    val selectedOrderProductionOutputs: SignalRef[List[ProductionOutput]],
    val generatingProductionFor: SignalRef[Option[DesignSnapshotId]],
    val artworkPreview: ArtworkComponents.PreviewModal.Handle,
    val catalog: SignalRef[Option[ProductCatalog]],
    val ruleset: SignalRef[Option[CompatibilityRuleset]],
    val pricelists: SignalRef[List[Pricelist]],
    val agreements: SignalRef[List[CustomerPriceAgreement]],
    val promoCodes: SignalRef[List[PromoCode]],
    val costSheets: SignalRef[List[ProductionCostSheet]],
    val customers: SignalRef[List[CustomerView]],
    val customerStatusFilter: SignalRef[Option[CustomerStatus]],
    val customerSearch: SignalRef[String],
    val selectedCustomer: SignalRef[Option[CustomerDetailView]],
    val staffMembers: SignalRef[List[StaffMemberView]],
    val deliverySettings: SignalRef[Option[StoreDeliverySettingsView]],
    val pricingFocusTab: SignalRef[String],
    val pricingFocusCustomerId: SignalRef[Option[CustomerId]],
    val mobileNavOpen: SignalRef[Boolean],
    val toast: ToastState,
    val errorBanner: SignalRef[Option[String]],
    val onRouteChange: AdminRoute => Unit < Sync,
    val onLanguagePersist: Language => Unit < Sync,
    val onDataMutated: () => Unit < Async,
    /** Persists or clears the staff session token (browser glue: `localStorage`) so a reload stays signed in. */
    val onSessionPersist: Option[SessionToken] => Unit < Sync,
    /** Triggers a browser download from authenticated binary bytes (manufacturing PDFs). */
    val onDownloadBytes: (String, String, Array[Byte]) => Unit < Sync,
    val theme: mpbuilder.ui.kit.theme.ThemeController,
    /** Background loads (staff uploads); handlers never await them. */
    val loaders: Loaders,
    /** Download links of stored artwork files. */
    val blobLinks: BlobLinks,
    /** The order detail's staff artwork uploads (one slot at a time). */
    val staffUploads: FileUploads[StaffArtworkSlot, StaffArtworkSlot]
):

  /** Waits until background loads (uploads) have finished (tests). */
  def settled: Unit < Async = loaders.settled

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
      f: SessionToken => A < (Abort[BackofficeError] & Async),
      onError: FieldErrors = FieldErrors.none
  ): Option[A] < Async =
    auth.get.flatMap {
      case None            => None
      case Some(staffAuth) =>
        Abort.run[BackofficeError](f(staffAuth.session.token)).flatMap {
          case Result.Success(v) => Some(v)
          case Result.Failure(err @ (BackofficeError.Unauthenticated(_) | BackofficeError.NotAnEmployeeSession)) =>
            auth.set(None).andThen(onSessionPersist(None)).andThen(errorBanner.set(Some(err.message))).andThen(None)
          case Result.Failure(err) =>
            onError.applyOrElse(err, e => errorBanner.set(Some(e.message))).andThen(None)
          case Result.Panic(ex) =>
            errorBanner.set(Some(Option(ex.getMessage).getOrElse("Unexpected backoffice error"))).andThen(None)
        }
    }

  /** Company registry (ARES) lookup for the customer forms; errors stay in the form (no error banner). */
  def lookupCompany(query: String): RegisteredCompany < (Async & Abort[CompanyLookupError]) =
    auth.get.flatMap {
      case None            => Abort.fail(CompanyLookupError.RegistryUnavailable("not signed in"))
      case Some(staffAuth) =>
        client.lookupCompany(staffAuth.session.token, query).mapAbort {
          case BackofficeError.CompanyLookupFailure(err) => err
          case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
        }
    }

  def showToast(msg: String): Unit < Sync = toast.show(msg)
  def dismissToast: Unit < Sync           = toast.dismiss
  def dismissError: Unit < Sync           = errorBanner.set(None)

  // ── Language ───────────────────────────────────────────────────────────────

  def setLanguage(lang: Language): Unit < Async =
    for
      _ <- i18n.setLanguage(lang)
      _ <- onLanguagePersist(lang)
    yield ()

  // ── Authentication ─────────────────────────────────────────────────────────

  def login(email: EmailAddress, password: NonEmptyString): Result[BackofficeError, StaffAuthResult] < Async =
    errorBanner.set(None).andThen(Abort.run[BackofficeError](client.loginStaff(email, password))).map { result =>
      result match
        case Result.Success(staffAuth) =>
          for
            _   <- auth.set(Some(staffAuth))
            _   <- onSessionPersist(Some(staffAuth.session.token))
            _   <- refreshCurrentRoute
            msg <- i18n.now("adm-toast-signed-in", Dict("name" -> staffAuth.employee.displayName.value))
            _   <- showToast(msg)
          yield result
        case _ => result
    }

  def logout: Unit < Async =
    for
      curr <- auth.get
      _    <- curr match
        case Some(sa) => client.logoutStaff(sa.session.token)
        case None     => Kyo.unit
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

  def navigate(next: AdminRoute, syncHash: Boolean = true): Unit < Async =
    for
      prev <- route.get
      // Leaving a page interrupts its running upload (nothing is claimed).
      _ <- if prev != next then staffUploads.cancelAll else Kyo.unit
      _ <- mobileNavOpen.set(false)
      _ <- errorBanner.set(None)
      _ <- route.set(next)
      _ <- if syncHash then onRouteChange(next) else Kyo.unit
      _ <- refreshRoute(next)
    yield ()

  def refreshCurrentRoute: Unit < Async =
    route.get.flatMap(refreshRoute)

  def refreshRoute(r: AdminRoute): Unit < Async =
    auth.get.flatMap {
      case None    => Kyo.unit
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

  def refreshDashboard: Unit < Async =
    for
      res <- withToken(client.getDashboardSummary)
      _   <- res match
        case Some(d) => dashboard.set(Some(d))
        case None    => Kyo.unit
    yield ()

  def refreshOrders: Unit < Async =
    for
      res <- withToken(tok => client.listOrders(tok, OrderFilter()))
      _   <- res match
        case Some(list) => orders.set(list)
        case None       => Kyo.unit
    yield ()

  def refreshOrderDetail(orderId: OrderId): Unit < Async =
    for
      ordOpt   <- withToken(tok => client.getOrder(tok, orderId))
      artOpt   <- withToken(tok => client.listOrderArtwork(tok, orderId))
      snapOpt  <- withToken(tok => client.listOrderDesignSnapshots(tok, orderId))
      outOpt   <- withToken(tok => client.listOrderProductionOutputs(tok, orderId))
      curProfs <- productionProfiles.get
      _        <-
        if curProfs.isEmpty then withToken(client.listProductionProfiles).map(_.foreach(p => productionProfiles.set(p)))
        else Kyo.unit
      _ <- selectedOrder.set(ordOpt)
      _ <- selectedOrderArtwork.set(artOpt.getOrElse(Nil))
      _ <- selectedOrderSnapshots.set(snapOpt.getOrElse(Nil))
      _ <- selectedOrderProductionOutputs.set(outOpt.getOrElse(Nil))
    yield ()

  def refreshCatalog: Unit < Async =
    for
      catOpt   <- withToken(client.getCatalog)
      rulesOpt <- withToken(client.getRuleset)
      _        <- catOpt.map(c => catalog.set(Some(c))).getOrElse(Kyo.unit)
      _        <- rulesOpt.map(r => ruleset.set(Some(r))).getOrElse(Kyo.unit)
    yield ()

  def refreshPricing: Unit < Async =
    for
      catOpt  <- withToken(client.getCatalog)
      plOpt   <- withToken(client.listPricelists)
      agrOpt  <- withToken(client.listAgreements)
      prOpt   <- withToken(client.listPromoCodes)
      csOpt   <- withToken(client.listCostSheets)
      custOpt <- withToken(tok => client.listCustomers(tok, CustomerFilter()))
      _       <- catOpt.map(c => catalog.set(Some(c))).getOrElse(Kyo.unit)
      _       <- plOpt.map(pricelists.set).getOrElse(Kyo.unit)
      _       <- agrOpt.map(agreements.set).getOrElse(Kyo.unit)
      _       <- prOpt.map(promoCodes.set).getOrElse(Kyo.unit)
      _       <- csOpt.map(costSheets.set).getOrElse(Kyo.unit)
      _       <- custOpt.map(customers.set).getOrElse(Kyo.unit)
    yield ()

  def refreshCustomers: Unit < Async =
    for
      res    <- withToken(tok => client.listCustomers(tok, CustomerFilter()))
      agrOpt <- withToken(client.listAgreements)
      ordOpt <- withToken(tok => client.listOrders(tok, OrderFilter()))
      _      <- res.map(customers.set).getOrElse(Kyo.unit)
      _      <- agrOpt.map(agreements.set).getOrElse(Kyo.unit)
      _      <- ordOpt.map(orders.set).getOrElse(Kyo.unit)
      sel    <- selectedCustomer.get
      _      <- sel match
        case Some(d) => selectCustomer(d.customer.id)
        case None    => Kyo.unit
    yield ()

  def openCustomerPricing(customerId: CustomerId): Unit < Async =
    for
      _ <- pricingFocusTab.set("agreements")
      _ <- pricingFocusCustomerId.set(Some(customerId))
      _ <- navigate(AdminRoute.Pricing)
    yield ()

  def selectCustomer(id: CustomerId): Unit < Async =
    for
      res <- withToken(tok => client.getCustomerDetail(tok, id))
      _   <- res.map(d => selectedCustomer.set(Some(d))).getOrElse(Kyo.unit)
    yield ()

  def refreshStaffAndSettings: Unit < Async =
    for
      curr <- auth.get
      _    <-
        if canManage(curr) then
          for
            sOpt <- withToken(client.listStaffMembers)
            _    <- sOpt.map(staffMembers.set).getOrElse(Kyo.unit)
          yield ()
        else staffMembers.set(Nil)
      dOpt <- withToken(client.getStoreDeliverySettings)
      _    <- dOpt.map(d => deliverySettings.set(Some(d))).getOrElse(Kyo.unit)
    yield ()

  // ── Order Intake Mutations ─────────────────────────────────────────────────

  private def applyOrderUpdate(resOpt: Option[OrderView]): Unit < Async =
    resOpt match
      case None          => Kyo.unit
      case Some(updated) =>
        for
          // The update may have run in the background while another order was opened
          _   <- selectedOrder.updateAndGet(cur => if cur.forall(_.id == updated.id) then Some(updated) else cur)
          _   <- refreshOrders
          _   <- refreshDashboard
          _   <- onDataMutated()
          msg <- i18n.now("adm-toast-order-updated")
          _   <- showToast(msg)
        yield ()

  /** For texts that come from a dialog, which already insists on them. */
  private def ifFilled(raw: String)(f: NonEmptyString => Unit < Async): Unit < Async =
    NonEmptyString(raw.trim).toOption.fold(Kyo.unit: Unit < Async)(f)

  def acceptOrder(orderId: OrderId, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.acceptOrder(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def confirmOrderPayment(orderId: OrderId, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.confirmOrderPayment(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def markOrderPaymentStatus(orderId: OrderId, status: PaymentStatus, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.markOrderPaymentStatus(tok, orderId, status, noteOpt)).flatMap(applyOrderUpdate)

  def editOrderLine(cmd: EditOrderLineCmd): Boolean < Async =
    withToken(tok => client.editOrderLine(tok, cmd)).map(res => applyOrderUpdate(res).andThen(res.isDefined))

  def putOrderOnHold(orderId: OrderId, reasonRaw: String): Unit < Async =
    ifFilled(reasonRaw)(reason =>
      withToken(tok => client.putOrderOnHold(tok, orderId, reason)).flatMap(applyOrderUpdate)
    )

  def resumeOrderFromHold(orderId: OrderId, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.resumeOrderFromHold(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def advanceOrderStage(orderId: OrderId, target: OrderStatus, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.advanceOrderStage(tok, orderId, target, noteOpt)).flatMap(applyOrderUpdate)

  def cancelOrder(orderId: OrderId, reasonRaw: String): Unit < Async =
    ifFilled(reasonRaw)(reason => withToken(tok => client.cancelOrder(tok, orderId, reason)).flatMap(applyOrderUpdate))

  def addOrderNote(orderId: OrderId, text: NonEmptyString): Boolean < Async =
    withToken(tok => client.addOrderInternalNote(tok, orderId, text)).map(res =>
      applyOrderUpdate(res).andThen(res.isDefined)
    )

  def approveArtwork(orderId: OrderId, artworkId: ArtworkId, overrideFailures: Boolean): Unit < Async =
    for
      res <- withToken(tok => client.approveArtwork(tok, artworkId, overrideFailures))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshOrderDetail(orderId)
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => Kyo.unit
    yield ()

  def requestArtworkChanges(orderId: OrderId, artworkId: ArtworkId, notesRaw: String): Unit < Async =
    ifFilled(notesRaw) { notes =>
      for
        res <- withToken(tok => client.requestArtworkChanges(tok, artworkId, notes))
        _   <- res match
          case Some(_) =>
            for
              _   <- refreshOrderDetail(orderId)
              msg <- i18n.now("adm-toast-saved")
              _   <- showToast(msg)
            yield ()
          case None => Kyo.unit
      yield ()
    }

  def rejectArtwork(orderId: OrderId, artworkId: ArtworkId, reasonRaw: String): Unit < Async =
    ifFilled(reasonRaw) { reason =>
      for
        res <- withToken(tok => client.rejectArtwork(tok, artworkId, reason))
        _   <- res match
          case Some(_) =>
            for
              _   <- refreshOrderDetail(orderId)
              msg <- i18n.now("adm-toast-saved")
              _   <- showToast(msg)
            yield ()
          case None => Kyo.unit
      yield ()
    }

  private def staffToken: SessionToken < (Async & Abort[UploadIssue]) =
    auth.get.map(_.map(_.session.token)).someOrFail(UploadIssue.SignInRequired)

  /** Claims a finished staff upload for its slot, then refreshes the order. */
  private def claimStaffUpload(
      job: UploadJob[StaffArtworkSlot],
      upload: UploadId
  ): Unit < (Async & Abort[UploadIssue]) =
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
            .mapAbort(UploadIssue.fromBackoffice)
            .as(orderId)
        case StaffArtworkSlot.Line(orderId, lineIndex, key, trim) =>
          client
            .uploadStaffOrderLineArtwork(token, orderId, lineIndex, key, payload(trim))
            .mapAbort(UploadIssue.fromBackoffice)
            .as(orderId)
      _   <- refreshOrderDetail(orderId)
      msg <- i18n.now("adm-od-artwork-uploaded-toast")
      _   <- showToast(msg)
    yield ()

  def rerunArtworkPreflight(orderId: OrderId, artworkId: ArtworkId): Unit < Async =
    for
      res <- withToken(tok => client.rerunArtworkPreflight(tok, orderId, artworkId))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshOrderDetail(orderId)
            msg <- i18n.now("adm-od-artwork-preflight-toast")
            _   <- showToast(msg)
          yield ()
        case None => Kyo.unit
    yield ()

  def notifyLinkCopied(url: String): Unit < Async =
    i18n.now("adm-od-artwork-link-copied").flatMap(showToast)

  // ── Manufacturing PDFs (Backoffice-Only) ───────────────────────────────────

  def generateProductionPdf(
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  def downloadProductionPdf(outputId: ProductionOutputId, role: ProductionFileRole): Unit < Async =
    withToken(tok => client.downloadProductionFile(tok, outputId, role)).map {
      case None                  => Kyo.unit
      case Some((file, content)) =>
        Abort.run[BlobError](BlobStorage.collect(content.body)).map {
          case Result.Success(bytes) =>
            onDownloadBytes(file.fileName.value, content.info.contentType.value, bytes)
          case Result.Failure(err) =>
            errorBanner.set(Some(err.message))
          case Result.Panic(ex) =>
            errorBanner.set(Some(Option(ex.getMessage).getOrElse("Failed to download PDF")))
        }
    }

  // ── Catalog Mutations ──────────────────────────────────────────────────────

  private def applyCatalogUpdate(resOpt: Option[ProductCatalog], deleted: Boolean = false): Unit < Async =
    resOpt match
      case None          => Kyo.unit
      case Some(updated) =>
        for
          _   <- catalog.set(Some(updated))
          _   <- onDataMutated()
          msg <- i18n.now(if deleted then "adm-toast-deleted" else "adm-toast-saved")
          _   <- showToast(msg)
        yield ()

  def upsertCategory(cat: ProductCategory): Unit < Async =
    withToken(tok => client.upsertCategory(tok, cat)).flatMap(applyCatalogUpdate(_))

  def deleteCategory(id: CategoryId): Unit < Async =
    withToken(tok => client.deleteCategory(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertMaterial(m: Material): Unit < Async =
    withToken(tok => client.upsertMaterial(tok, m)).flatMap(applyCatalogUpdate(_))

  def deleteMaterial(id: MaterialId): Unit < Async =
    withToken(tok => client.deleteMaterial(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertFinish(f: Finish): Unit < Async =
    withToken(tok => client.upsertFinish(tok, f)).flatMap(applyCatalogUpdate(_))

  def deleteFinish(id: FinishId): Unit < Async =
    withToken(tok => client.deleteFinish(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertPrintingMethod(pm: PrintingMethod): Unit < Async =
    withToken(tok => client.upsertPrintingMethod(tok, pm)).flatMap(applyCatalogUpdate(_))

  def deletePrintingMethod(id: PrintingMethodId): Unit < Async =
    withToken(tok => client.deletePrintingMethod(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertShowcaseListing(sl: ShowcaseListing): Unit < Async =
    withToken(tok => client.upsertShowcaseListing(tok, sl)).flatMap(applyCatalogUpdate(_))

  def deleteShowcaseListing(catId: CategoryId): Unit < Async =
    withToken(tok => client.deleteShowcaseListing(tok, catId)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertRule(rule: CompatibilityRule): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  def deleteRule(id: RuleId): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  // ── Pricing Mutations & Simulation ─────────────────────────────────────────

  def simulateMargin(cmd: MarginSimulationCmd): Option[MarginSimulationResult] < Async =
    withToken(tok => client.simulateMargin(tok, cmd))

  def savePromoCode(promo: PromoCode): Boolean < Async =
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
        case None => Kyo.unit
    yield res.isDefined

  def togglePromoActive(id: DiscountCodeId, active: Boolean): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  def deletePromoCode(id: DiscountCodeId): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  def saveAgreement(agr: CustomerPriceAgreement): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  /** Saves `agr`; when it replaces an agreement with a different target/currency (re-targeted in the
    * editor), the previous one is deleted afterwards. Returns whether the save succeeded.
    */
  def replaceAgreement(previous: Option[(AgreementTarget, Currency)], agr: CustomerPriceAgreement): Boolean < Async =
    for
      res <- withToken(tok => client.saveAgreement(tok, agr))
      ok  <- res match
        case Some(_) =>
          val stale = previous.filter((t, c) => t != agr.target || c != agr.currency)
          for
            _ <- stale match
              case Some((t, c)) => withToken(tok => client.deleteAgreement(tok, t, c)).unit
              case None         => Kyo.unit
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield true
        case None => Kyo.lift(false)
    yield ok

  def deleteAgreement(target: AgreementTarget, currency: Currency): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  def savePricelist(pl: Pricelist): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  def saveCostSheet(sheet: ProductionCostSheet): Boolean < Async =
    for
      res <- withToken(tok => client.saveCostSheet(tok, sheet))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => Kyo.unit
    yield res.isDefined

  // ── Customer Mutations ─────────────────────────────────────────────────────

  private def afterCustomerMutation(id: CustomerId): Unit < Async =
    for
      _   <- refreshCustomers
      sel <- selectedCustomer.get
      // The mutation may have run in the background while another customer was opened
      _   <- if sel.forall(_.customer.id == id) then selectCustomer(id) else Kyo.unit
      _   <- refreshDashboard
      _   <- onDataMutated()
      msg <- i18n.now("adm-toast-saved")
      _   <- showToast(msg)
    yield ()

  /** Runs a customer mutation; on success refreshes lists + detail and returns `true` (editors close only then). */
  private def customerMutation(id: CustomerId, onError: FieldErrors = FieldErrors.none)(
      f: SessionToken => CustomerView < (Abort[BackofficeError] & Async)
  ): Boolean < Async =
    withToken(f, onError).flatMap {
      case Some(_) => afterCustomerMutation(id).andThen(true)
      case None    => false
    }

  /** Registers a customer and returns its id on success (so the view can open the new record). */
  def registerCustomer(
      cmd: RegisterCustomerCmd,
      onError: FieldErrors = FieldErrors.none
  ): Option[CustomerId] < Async =
    withToken(tok => client.registerCustomer(tok, cmd), onError).flatMap {
      case Some(c) => selectedCustomer.set(None).andThen(afterCustomerMutation(c.id)).andThen(Some(c.id))
      case None    => None
    }

  def approveCustomer(id: CustomerId): Boolean < Async =
    customerMutation(id)(tok => client.approveCustomer(tok, id))

  def suspendCustomer(id: CustomerId, reasonRaw: String): Unit < Async =
    ifFilled(reasonRaw)(reason => customerMutation(id)(tok => client.suspendCustomer(tok, id, reason)).unit)

  def deactivateCustomer(id: CustomerId, reasonRaw: String): Unit < Async =
    ifFilled(reasonRaw)(reason => customerMutation(id)(tok => client.deactivateCustomer(tok, id, reason)).unit)

  def changeCustomerTier(id: CustomerId, tier: CustomerTier): Boolean < Async =
    customerMutation(id)(tok => client.changeCustomerTier(tok, id, tier))

  def grantCustomerPaymentTerms(
      id: CustomerId,
      terms: PaymentTerms,
      onError: FieldErrors = FieldErrors.none
  ): Boolean < Async =
    customerMutation(id, onError)(tok => client.grantCustomerPaymentTerms(tok, id, terms))

  def addCustomerNote(id: CustomerId, text: NonEmptyString): Boolean < Async =
    customerMutation(id)(tok => client.addCustomerNote(tok, id, text))

  def updateCustomerProfile(cmd: UpdateCustomerProfileCmd, onError: FieldErrors = FieldErrors.none): Boolean < Async =
    customerMutation(cmd.id, onError)(tok => client.updateCustomerProfile(tok, cmd))

  /** Opens a customer's detail in the Customers screen (e.g. from the dashboard approvals queue). */
  def openCustomer(id: CustomerId): Unit < Async =
    selectCustomer(id).andThen(navigate(AdminRoute.Customers))

  // ── Staff & Store Settings Mutations ───────────────────────────────────────

  def createStaffMember(cmd: CreateStaffCmd, onError: FieldErrors = FieldErrors.none): Boolean < Async =
    for
      res <- withToken(tok => client.createStaffMember(tok, cmd), onError)
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => Kyo.unit
    yield res.isDefined

  def updateStaffRoles(id: EmployeeId, roles: Set[EmployeeRole]): Unit < Async =
    if roles.isEmpty then i18n.now("adm-staff-role-required").map(msg => errorBanner.set(Some(msg)))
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
          case None => Kyo.unit
      yield ()

  def setStaffActive(id: EmployeeId, active: Boolean): Unit < Async =
    for
      res <- withToken(tok => client.setStaffActive(tok, id, active))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => Kyo.unit
    yield ()

  def upsertPickupLocation(loc: ShopPickupLocation): Boolean < Async =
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
        case None => Kyo.unit
    yield res.isDefined

  def deletePickupLocation(id: DeliveryOptionId): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  def upsertCourierOption(opt: CourierServiceOption): Boolean < Async =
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
        case None => Kyo.unit
    yield res.isDefined

  def deleteCourierOption(currency: Currency, id: DeliveryOptionId): Unit < Async =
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
        case None => Kyo.unit
    yield ()

  def upsertBankAccount(currency: Currency, account: BankAccountConfig): Boolean < Async =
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
        case None => Kyo.unit
    yield res.isDefined

object BackofficeState:

  def init(
      client: BackofficeFacade,
      i18n: AppI18n[Language],
      initialRoute: AdminRoute = AdminRoute.Dashboard,
      onRouteChange: AdminRoute => Unit < Sync = _ => Kyo.unit,
      onLanguagePersist: Language => Unit < Sync = _ => Kyo.unit,
      onDataMutated: () => Unit < Async = () => Kyo.unit,
      theme: Option[mpbuilder.ui.kit.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise cleared and the login gate is shown. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: Option[SessionToken] => Unit < Sync = _ => Kyo.unit,
      onDownloadBytes: (String, String, Array[Byte]) => Unit < Sync = (_, _, _) => Kyo.unit,
      /** Load the initial route's data for a resumed session now. The unified SPA passes `false` when it boots
        * into the storefront: staff data then loads on the first `navigate` into `#/admin` instead of delaying
        * the storefront's first paint.
        */
      loadRouteData: Boolean = true
  )(
      /** Sends picked files to the backoffice (in-process for the static demo, HTTP against the API server). */
      uploads: UploadTransport,
      blobLinks: BlobLinks
  )(using Frame): BackofficeState < (Async & Scope) =
    for
      themeCtl    <- theme.fold(mpbuilder.ui.kit.theme.ThemeController.init())(t => Sync.defer(t))
      routeRef    <- Signal.initRef[AdminRoute](initialRoute)
      resumedAuth <- resumeSession(client, savedSession)
      _           <- (savedSession, resumedAuth) match
        case (Some(_), None) => onSessionPersist(None)
        case (_, Some(sa))   => onSessionPersist(Some(sa.session.token))
        case (None, None)    => Kyo.unit
      authRef     <- Signal.initRef[Option[StaffAuthResult]](resumedAuth)
      dashRef     <- Signal.initRef[Option[BackofficeDashboardSummary]](None)
      ordersRef   <- Signal.initRef[List[OrderView]](Nil)
      ordFiltRef  <- Signal.initRef[Option[OrderStatusKind]](None)
      ordSearch   <- Signal.initRef("")
      selOrdRef   <- Signal.initRef[Option[OrderView]](None)
      selArtRef   <- Signal.initRef[List[ArtworkSubmissionView]](Nil)
      profsRef    <- Signal.initRef[List[ProductionProfile]](Nil)
      snapsRef    <- Signal.initRef[List[DesignSnapshot]](Nil)
      outsRef     <- Signal.initRef[List[ProductionOutput]](Nil)
      genForRef   <- Signal.initRef[Option[DesignSnapshotId]](None)
      artPrevH    <- ArtworkComponents.PreviewModal.Handle.make(blobLinks)
      loaders     <- Loaders.init
      staffUps    <- FileUploads.init[StaffArtworkSlot, StaffArtworkSlot](identity)
      catRef      <- Signal.initRef[Option[ProductCatalog]](None)
      rulesRef    <- Signal.initRef[Option[CompatibilityRuleset]](None)
      plRef       <- Signal.initRef[List[Pricelist]](Nil)
      agrRef      <- Signal.initRef[List[CustomerPriceAgreement]](Nil)
      promoRef    <- Signal.initRef[List[PromoCode]](Nil)
      costRef     <- Signal.initRef[List[ProductionCostSheet]](Nil)
      custRef     <- Signal.initRef[List[CustomerView]](Nil)
      custFiltRef <- Signal.initRef[Option[CustomerStatus]](None)
      custSearch  <- Signal.initRef("")
      selCustRef  <- Signal.initRef[Option[CustomerDetailView]](None)
      staffRef    <- Signal.initRef[List[StaffMemberView]](Nil)
      delivRef    <- Signal.initRef[Option[StoreDeliverySettingsView]](None)
      priTabRef   <- Signal.initRef("simulator")
      priCustRef  <- Signal.initRef[Option[CustomerId]](None)
      mobNavRef   <- Signal.initRef(false)
      toastRef    <- ToastState.init()
      errRef      <- Signal.initRef[Option[String]](None)
      state = new BackofficeState(
        client,
        i18n,
        routeRef,
        authRef,
        dashRef,
        ordersRef,
        ordFiltRef,
        ordSearch,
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
        custFiltRef,
        custSearch,
        selCustRef,
        staffRef,
        delivRef,
        priTabRef,
        priCustRef,
        mobNavRef,
        toastRef,
        errRef,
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
      _ <- staffUps.run(loaders, uploads)(state.staffToken)((job, id) =>
        I18n.let(i18n.handle)(state.claimStaffUpload(job, id))
      )
      _ <- resumedAuth match
        case Some(_) if loadRouteData => state.refreshCurrentRoute
        case _                        => Kyo.unit
    yield state

  private def resumeSession(client: BackofficeFacade, saved: Option[SessionToken]): Option[StaffAuthResult] < Async =
    saved match
      case None        => None
      case Some(token) =>
        Abort.run[BackofficeError](client.validateStaffSession(token)).map {
          case Result.Success(sa) => Some(sa)
          case _                  => None
        }
