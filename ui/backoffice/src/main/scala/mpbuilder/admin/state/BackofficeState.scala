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
import mpbuilder.ui.kit.components.ToastState
import mpbuilder.ui.kit.form.FieldIssue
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

/** Reactive Backoffice coordinator holding staff auth, routing, order intake, catalog, pricing, customers, staff & store settings. */
final class BackofficeState(
    val client: BackofficeFacade,
    val i18n: AppI18n[Language],
    val route: VarRef[AdminRoute],
    val auth: VarRef[Option[StaffAuthResult]],
    val dashboard: VarRef[Option[BackofficeDashboardSummary]],
    val orders: VarRef[List[OrderView]],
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
    val selectedCustomer: VarRef[Option[CustomerDetailView]],
    val staffMembers: VarRef[List[StaffMemberView]],
    val deliverySettings: VarRef[Option[StoreDeliverySettingsView]],
    val pricingFocusTab: VarRef[String],
    val pricingFocusCustomerId: VarRef[Option[CustomerId]],
    val mobileNavOpen: VarRef[Boolean],
    val toast: ToastState,
    /** What went wrong outside a form, shown above the page until dismissed. */
    val errorBanner: VarRef[Option[FieldIssue]],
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

  /** Calls the facade in the staff session; a session it no longer accepts signs the user out. */
  private def call[A](f: SessionToken => IO[BackofficeError, A]): IO[BackofficeError, A] =
    auth.get.flatMap {
      case None        => ZIO.fail(BackofficeError.Unauthenticated())
      case Some(staff) =>
        f(staff.session.token).tapError {
          case err @ (BackofficeError.Unauthenticated(_) | BackofficeError.NotAnEmployeeSession) =>
            auth.set(None) *> onSessionPersist(None) *> showError(err)
          case _ => ZIO.unit
        }
    }

  /** [[call]] outside a form: a refusal goes to the [[errorBanner]]. Does nothing while signed out. */
  private def withToken[A](f: SessionToken => IO[BackofficeError, A]): UIO[Option[A]] =
    auth.get.flatMap {
      case None    => ZIO.none
      case Some(_) => call(f).foldZIO(err => showError(err).as(None), ZIO.some(_))
    }

  def showError(error: BackofficeError): UIO[Unit] = errorBanner.set(Some(StaffIssue.of(error)))

  /** Confirms a change: reloads what shows it, tells the host (`publish`) and toasts. */
  private def committed(reload: UIO[Unit], publish: Boolean = false, toast: String = "adm-toast-saved"): UIO[Unit] =
    reload *> ZIO.when(publish)(onDataMutated()) *> i18n.now(toast).flatMap(showToast)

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
  def dismissToast: UIO[Unit]           = toast.dismiss
  def dismissError: UIO[Unit]           = errorBanner.set(None)

  // ── Language ───────────────────────────────────────────────────────────────

  def setLanguage(lang: Language): UIO[Unit] =
    for
      _ <- i18n.setLanguage(lang)
      _ <- onLanguagePersist(lang)
    yield ()

  // ── Authentication ─────────────────────────────────────────────────────────

  def login(email: EmailAddress, password: NonEmptyString): IO[BackofficeError, StaffAuthResult] =
    for
      _     <- errorBanner.set(None)
      staff <- client.loginStaff(email, password)
      _     <- auth.set(Some(staff))
      _     <- onSessionPersist(Some(staff.session.token))
      _     <- refreshCurrentRoute
      msg   <- i18n.now("adm-toast-signed-in", Map("name" -> staff.employee.displayName.value))
      _     <- showToast(msg)
    yield staff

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

  def editOrderLine(cmd: EditOrderLineCmd): IO[BackofficeError, Unit] =
    call(client.editOrderLine(_, cmd)).flatMap(order => applyOrderUpdate(Some(order)))

  def putOrderOnHold(orderId: OrderId, reasonRaw: String): UIO[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some(StaffIssue.ReasonMissing))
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
      case Left(_)       => errorBanner.set(Some(StaffIssue.ReasonMissing))
      case Right(reason) =>
        withToken(tok => client.cancelOrder(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def addOrderNote(orderId: OrderId, text: NonEmptyString): IO[BackofficeError, Unit] =
    call(client.addOrderInternalNote(_, orderId, text)).flatMap(order => applyOrderUpdate(Some(order)))

  private def artworkReview(orderId: OrderId, toast: String = "adm-toast-saved")(
      f: SessionToken => IO[BackofficeError, Any]
  ): UIO[Unit] =
    withToken(f).flatMap(ZIO.foreachDiscard(_)(_ => committed(refreshOrderDetail(orderId), toast = toast)))

  def approveArtwork(orderId: OrderId, artworkId: ArtworkId, overrideFailures: Boolean): UIO[Unit] =
    artworkReview(orderId)(client.approveArtwork(_, artworkId, overrideFailures))

  def requestArtworkChanges(orderId: OrderId, artworkId: ArtworkId, notesRaw: String): UIO[Unit] =
    NonEmptyString(notesRaw.trim).toEither match
      case Left(_)      => errorBanner.set(Some(StaffIssue.ReasonMissing))
      case Right(notes) => artworkReview(orderId)(client.requestArtworkChanges(_, artworkId, notes))

  def rejectArtwork(orderId: OrderId, artworkId: ArtworkId, reasonRaw: String): UIO[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some(StaffIssue.ReasonMissing))
      case Right(reason) => artworkReview(orderId)(client.rejectArtwork(_, artworkId, reason))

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
    artworkReview(orderId, "adm-od-artwork-preflight-toast")(client.rerunArtworkPreflight(_, orderId, artworkId))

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
            showError(BackofficeError.DesignFailure(DesignError.StorageUnavailable(err.message)))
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

  private def pricingChange[A](toast: String = "adm-toast-saved")(
      f: SessionToken => IO[BackofficeError, A]
  ): IO[BackofficeError, Unit] =
    call(f) *> committed(refreshPricing, publish = true, toast)

  /** A pricing change made outside a form. */
  private def pricingAction[A](toast: String = "adm-toast-saved")(
      f: SessionToken => IO[BackofficeError, A]
  ): UIO[Unit] = pricingChange(toast)(f).catchAll(showError)

  def savePromoCode(promo: PromoCode): IO[BackofficeError, Unit] = pricingChange()(client.savePromoCode(_, promo))

  def togglePromoActive(id: DiscountCodeId, active: Boolean): UIO[Unit] =
    pricingAction()(client.setPromoCodeActive(_, id, active))

  def deletePromoCode(id: DiscountCodeId): UIO[Unit] =
    pricingAction("adm-toast-deleted")(client.deletePromoCode(_, id))

  /** Saves `agr`; when it replaces an agreement with a different target/currency (re-targeted in the
    * editor), the previous one is deleted afterwards.
    */
  def replaceAgreement(
      previous: Option[(AgreementTarget, Currency)],
      agr: CustomerPriceAgreement
  ): IO[BackofficeError, Unit] =
    pricingChange()(token =>
      client.saveAgreement(token, agr) *>
        ZIO.foreachDiscard(previous.filter((target, currency) => target != agr.target || currency != agr.currency))(
          client.deleteAgreement(token, _, _)
        )
    )

  def deleteAgreement(target: AgreementTarget, currency: Currency): UIO[Unit] =
    pricingAction("adm-toast-deleted")(client.deleteAgreement(_, target, currency))

  def savePricelist(pl: Pricelist): UIO[Unit] = pricingAction()(client.savePricelist(_, pl))

  def saveCostSheet(sheet: ProductionCostSheet): IO[BackofficeError, Unit] =
    call(client.saveCostSheet(_, sheet)) *> committed(refreshPricing)

  // ── Customer Mutations ─────────────────────────────────────────────────────

  private def customerChange(f: SessionToken => IO[BackofficeError, CustomerView]): IO[BackofficeError, CustomerView] =
    call(f).tap(saved => committed(refreshCustomers *> selectCustomer(saved.id) *> refreshDashboard, publish = true))

  /** A customer change made outside a form (menus, confirm dialogs). */
  private def customerAction(f: SessionToken => IO[BackofficeError, CustomerView]): UIO[Unit] =
    customerChange(f).foldZIO(showError, _ => ZIO.unit)

  private def withReason(reasonRaw: String)(f: NonEmptyString => UIO[Unit]): UIO[Unit] =
    NonEmptyString(reasonRaw).toEither.fold(_ => errorBanner.set(Some(StaffIssue.ReasonMissing)), f)

  /** Registers a customer and returns its id (so the view can open the new record). */
  def registerCustomer(cmd: RegisterCustomerCmd): IO[BackofficeError, CustomerId] =
    customerChange(client.registerCustomer(_, cmd)).map(_.id)

  def approveCustomer(id: CustomerId): UIO[Unit] = customerAction(client.approveCustomer(_, id))

  def suspendCustomer(id: CustomerId, reasonRaw: String): UIO[Unit] =
    withReason(reasonRaw)(reason => customerAction(client.suspendCustomer(_, id, reason)))

  def deactivateCustomer(id: CustomerId, reasonRaw: String): UIO[Unit] =
    withReason(reasonRaw)(reason => customerAction(client.deactivateCustomer(_, id, reason)))

  def changeCustomerTier(id: CustomerId, tier: CustomerTier): IO[BackofficeError, Unit] =
    customerChange(client.changeCustomerTier(_, id, tier)).unit

  def grantCustomerPaymentTerms(id: CustomerId, terms: PaymentTerms): IO[BackofficeError, Unit] =
    customerChange(client.grantCustomerPaymentTerms(_, id, terms)).unit

  def addCustomerNote(id: CustomerId, text: NonEmptyString): IO[BackofficeError, Unit] =
    customerChange(client.addCustomerNote(_, id, text)).unit

  def updateCustomerProfile(cmd: UpdateCustomerProfileCmd): IO[BackofficeError, Unit] =
    customerChange(client.updateCustomerProfile(_, cmd)).unit

  /** Opens a customer's detail in the Customers screen (e.g. from the dashboard approvals queue). */
  def openCustomer(id: CustomerId): UIO[Unit] =
    selectCustomer(id) *> navigate(AdminRoute.Customers)

  // ── Staff & Store Settings Mutations ───────────────────────────────────────

  private def settingsChange[A](publish: Boolean = false)(
      f: SessionToken => IO[BackofficeError, A]
  ): IO[BackofficeError, Unit] = call(f) *> committed(refreshStaffAndSettings, publish)

  def createStaffMember(cmd: CreateStaffCmd): IO[BackofficeError, Unit] =
    settingsChange()(client.createStaffMember(_, cmd))

  def updateStaffRoles(id: EmployeeId, roles: Set[EmployeeRole]): UIO[Unit] =
    if roles.isEmpty then errorBanner.set(Some(FieldIssue.App("err-bo-last-role")))
    else settingsChange()(client.updateStaffRoles(_, id, roles)).catchAll(showError)

  def setStaffActive(id: EmployeeId, active: Boolean): UIO[Unit] =
    settingsChange()(client.setStaffActive(_, id, active)).catchAll(showError)

  def upsertPickupLocation(loc: ShopPickupLocation): IO[BackofficeError, Unit] =
    settingsChange(publish = true)(client.upsertPickupLocation(_, loc))

  def deletePickupLocation(id: DeliveryOptionId): UIO[Unit] =
    deleteSetting(client.deletePickupLocation(_, id))

  def upsertCourierOption(opt: CourierServiceOption): IO[BackofficeError, Unit] =
    settingsChange(publish = true)(client.upsertCourierOption(_, opt))

  def deleteCourierOption(currency: Currency, id: DeliveryOptionId): UIO[Unit] =
    deleteSetting(client.deleteCourierOption(_, currency, id))

  def upsertBankAccount(currency: Currency, account: BankAccountConfig): IO[BackofficeError, Unit] =
    settingsChange(publish = true)(client.upsertBankAccount(_, currency, account))

  private def deleteSetting[A](f: SessionToken => IO[BackofficeError, A]): UIO[Unit] =
    (call(f) *> committed(refreshStaffAndSettings, publish = true, "adm-toast-deleted")).catchAll(showError)

object BackofficeState:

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
      selCustRef <- VarRef.make[Option[CustomerDetailView]](None)
      staffRef   <- VarRef.make[List[StaffMemberView]](Nil)
      delivRef   <- VarRef.make[Option[StoreDeliverySettingsView]](None)
      priTabRef  <- VarRef.make("simulator")
      priCustRef <- VarRef.make[Option[CustomerId]](None)
      mobNavRef  <- VarRef.make(false)
      toastRef   <- ToastState.init()
      errRef     <- VarRef.make[Option[FieldIssue]](None)
      state = new BackofficeState(
        client,
        i18n,
        routeRef,
        authRef,
        dashRef,
        ordersRef,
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
