package mpbuilder.admin.state

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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
import mpbuilder.ui.ports.*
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
    val route: Ref[AdminRoute],
    val auth: Ref[Option[StaffAuthResult]],
    val dashboard: Ref[Option[BackofficeDashboardSummary]],
    val orders: Ref[List[OrderView]],
    val orderStatusFilter: Ref[Option[OrderStatusKind]],
    val orderSearch: Ref[String],
    val selectedOrder: Ref[Option[OrderView]],
    val selectedOrderArtwork: Ref[List[ArtworkSubmissionView]],
    val productionProfiles: Ref[List[ProductionProfile]],
    val selectedOrderSnapshots: Ref[List[DesignSnapshot]],
    val selectedOrderProductionOutputs: Ref[List[ProductionOutput]],
    val generatingProductionFor: Ref[Option[DesignSnapshotId]],
    val artworkPreview: ArtworkComponents.PreviewModal.Handle,
    val catalog: Ref[Option[ProductCatalog]],
    val ruleset: Ref[Option[CompatibilityRuleset]],
    val pricelists: Ref[List[Pricelist]],
    val agreements: Ref[List[CustomerPriceAgreement]],
    val promoCodes: Ref[List[PromoCode]],
    val costSheets: Ref[List[ProductionCostSheet]],
    val customers: Ref[List[CustomerView]],
    val customerStatusFilter: Ref[Option[CustomerStatus]],
    val customerSearch: Ref[String],
    val selectedCustomer: Ref[Option[CustomerDetailView]],
    val staffMembers: Ref[List[StaffMemberView]],
    val deliverySettings: Ref[Option[StoreDeliverySettingsView]],
    val pricingFocusTab: Ref[String],
    val pricingFocusCustomerId: Ref[Option[CustomerId]],
    val mobileNavOpen: Ref[Boolean],
    val toast: ToastState,
    val errorBanner: Ref[Option[String]],
    val busy: Ref[Boolean],
    val onRouteChange: AdminRoute => IO[Unit],
    val onLanguagePersist: Language => IO[Unit],
    val onDataMutated: () => IO[Unit],
    /** Persists or clears the staff session token (browser glue: `localStorage`) so a reload stays signed in. */
    val onSessionPersist: Option[SessionToken] => IO[Unit],
    /** Triggers a browser download from authenticated binary bytes (manufacturing PDFs). */
    val onDownloadBytes: (String, String, Array[Byte]) => IO[Unit],
    val theme: mpbuilder.ui.kit.theme.ThemeController,
    /** Background loads (staff uploads); handlers never await them. */
    val loaders: Loaders,
    /** Download links of stored artwork files. */
    val blobLinks: BlobLinks,
    /** The order detail's staff artwork uploads (one slot at a time). */
    val staffUploads: FileUploads[StaffArtworkSlot, StaffArtworkSlot]
):

  /** Waits until background loads (uploads) have finished (tests). */
  def settled: IO[Unit] = loaders.settled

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

  private def withToken[A](f: SessionToken => EitherT[IO, BackofficeError, A]): IO[Option[A]] =
    auth.get.flatMap {
      case None            => IO.none
      case Some(staffAuth) =>
        f(staffAuth.session.token).value.attempt.flatMap {
          case Right(Right(v)) => IO.some(v)
          case Right(Left(err @ (BackofficeError.Unauthenticated(_) | BackofficeError.NotAnEmployeeSession))) =>
            (auth.set(None) *> onSessionPersist(None) *> errorBanner.set(Some(err.message))).as(None)
          case Right(Left(err)) =>
            errorBanner.set(Some(err.message)).as(None)
          case Left(ex) =>
            errorBanner.set(Some(Option(ex.getMessage).getOrElse("Unexpected backoffice error"))).as(None)
        }
    }

  /** Company registry (ARES) lookup for the customer forms; errors stay in the form (no error banner). */
  def lookupCompany(query: String): EitherT[IO, CompanyLookupError, RegisteredCompany] =
    EitherT.liftF(auth.get).flatMap {
      case None => EitherT.leftT[IO, RegisteredCompany](CompanyLookupError.RegistryUnavailable("not signed in"))
      case Some(staffAuth) =>
        client.lookupCompany(staffAuth.session.token, query).leftMap {
          case BackofficeError.CompanyLookupFailure(err) => err
          case other                                     => CompanyLookupError.RegistryUnavailable(other.message)
        }
    }

  def showToast(msg: String): IO[Unit] = toast.show(msg)
  def dismissToast: IO[Unit]           = toast.dismiss
  def dismissError: IO[Unit]           = errorBanner.set(None)

  // ── Language ───────────────────────────────────────────────────────────────

  def setLanguage(lang: Language): IO[Unit] =
    for
      _ <- i18n.setLanguage(lang)
      _ <- onLanguagePersist(lang)
    yield ()

  // ── Authentication ─────────────────────────────────────────────────────────

  def login(emailRaw: String, passwordRaw: String): IO[Either[String, StaffAuthResult]] =
    for
      _ <- errorBanner.set(None)
      _ <- busy.set(true)
      validated = (EmailAddress(emailRaw.trim).toEither, NonEmptyString(passwordRaw).toEither) match
        case (Left(e), _)           => Left(e.mkString(", "))
        case (_, Left(e))           => Left(e.mkString(", "))
        case (Right(em), Right(pw)) => Right((em, pw))
      res <- (validated match
        case Left(msg)       => IO.pure(Left(msg): Either[String, StaffAuthResult]): IO[Either[String, StaffAuthResult]]
        case Right((em, pw)) =>
          client.loginStaff(em, pw).value.attempt.flatMap {
            case Right(Right(staffAuth)) =>
              for
                _   <- auth.set(Some(staffAuth))
                _   <- onSessionPersist(Some(staffAuth.session.token))
                _   <- refreshCurrentRoute
                msg <- i18n.now("adm-toast-signed-in", Map("name" -> staffAuth.employee.displayName.value))
                _   <- showToast(msg)
              yield Right(staffAuth): Either[String, StaffAuthResult]
            case Right(Left(err)) => IO.pure(Left(err.message): Either[String, StaffAuthResult])
            case Left(ex)         =>
              IO.pure(Left(Option(ex.getMessage).getOrElse("Login error")): Either[String, StaffAuthResult])
          }
      )
      _ <- busy.set(false)
    yield res

  def logout: IO[Unit] =
    for
      curr <- auth.get
      _    <- curr match
        case Some(sa) => client.logoutStaff(sa.session.token)
        case None     => IO.unit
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

  def navigate(next: AdminRoute, syncHash: Boolean = true): IO[Unit] =
    for
      prev <- route.get
      // Leaving a page interrupts its running upload (nothing is claimed).
      _ <- if prev != next then staffUploads.cancelAll else IO.unit
      _ <- mobileNavOpen.set(false)
      _ <- errorBanner.set(None)
      _ <- route.set(next)
      _ <- if syncHash then onRouteChange(next) else IO.unit
      _ <- refreshRoute(next)
    yield ()

  def refreshCurrentRoute: IO[Unit] =
    route.get.flatMap(refreshRoute)

  def refreshRoute(r: AdminRoute): IO[Unit] =
    auth.get.flatMap {
      case None    => IO.unit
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

  def refreshDashboard: IO[Unit] =
    for
      res <- withToken(client.getDashboardSummary)
      _   <- res match
        case Some(d) => dashboard.set(Some(d))
        case None    => IO.unit
    yield ()

  def refreshOrders: IO[Unit] =
    for
      res <- withToken(tok => client.listOrders(tok, OrderFilter()))
      _   <- res match
        case Some(list) => orders.set(list)
        case None       => IO.unit
    yield ()

  def refreshOrderDetail(orderId: OrderId): IO[Unit] =
    for
      ordOpt   <- withToken(tok => client.getOrder(tok, orderId))
      artOpt   <- withToken(tok => client.listOrderArtwork(tok, orderId))
      snapOpt  <- withToken(tok => client.listOrderDesignSnapshots(tok, orderId))
      outOpt   <- withToken(tok => client.listOrderProductionOutputs(tok, orderId))
      curProfs <- productionProfiles.get
      _        <-
        if curProfs.isEmpty then withToken(client.listProductionProfiles).map(_.foreach(p => productionProfiles.set(p)))
        else IO.unit
      _ <- selectedOrder.set(ordOpt)
      _ <- selectedOrderArtwork.set(artOpt.getOrElse(Nil))
      _ <- selectedOrderSnapshots.set(snapOpt.getOrElse(Nil))
      _ <- selectedOrderProductionOutputs.set(outOpt.getOrElse(Nil))
    yield ()

  def refreshCatalog: IO[Unit] =
    for
      catOpt   <- withToken(client.getCatalog)
      rulesOpt <- withToken(client.getRuleset)
      _        <- catOpt.map(c => catalog.set(Some(c))).getOrElse(IO.unit)
      _        <- rulesOpt.map(r => ruleset.set(Some(r))).getOrElse(IO.unit)
    yield ()

  def refreshPricing: IO[Unit] =
    for
      catOpt  <- withToken(client.getCatalog)
      plOpt   <- withToken(client.listPricelists)
      agrOpt  <- withToken(client.listAgreements)
      prOpt   <- withToken(client.listPromoCodes)
      csOpt   <- withToken(client.listCostSheets)
      custOpt <- withToken(tok => client.listCustomers(tok, CustomerFilter()))
      _       <- catOpt.map(c => catalog.set(Some(c))).getOrElse(IO.unit)
      _       <- plOpt.map(pricelists.set).getOrElse(IO.unit)
      _       <- agrOpt.map(agreements.set).getOrElse(IO.unit)
      _       <- prOpt.map(promoCodes.set).getOrElse(IO.unit)
      _       <- csOpt.map(costSheets.set).getOrElse(IO.unit)
      _       <- custOpt.map(customers.set).getOrElse(IO.unit)
    yield ()

  def refreshCustomers: IO[Unit] =
    for
      res    <- withToken(tok => client.listCustomers(tok, CustomerFilter()))
      agrOpt <- withToken(client.listAgreements)
      ordOpt <- withToken(tok => client.listOrders(tok, OrderFilter()))
      _      <- res.map(customers.set).getOrElse(IO.unit)
      _      <- agrOpt.map(agreements.set).getOrElse(IO.unit)
      _      <- ordOpt.map(orders.set).getOrElse(IO.unit)
      sel    <- selectedCustomer.get
      _      <- sel match
        case Some(d) => selectCustomer(d.customer.id)
        case None    => IO.unit
    yield ()

  def openCustomerPricing(customerId: CustomerId): IO[Unit] =
    for
      _ <- pricingFocusTab.set("agreements")
      _ <- pricingFocusCustomerId.set(Some(customerId))
      _ <- navigate(AdminRoute.Pricing)
    yield ()

  def selectCustomer(id: CustomerId): IO[Unit] =
    for
      res <- withToken(tok => client.getCustomerDetail(tok, id))
      _   <- res.map(d => selectedCustomer.set(Some(d))).getOrElse(IO.unit)
    yield ()

  def refreshStaffAndSettings: IO[Unit] =
    for
      curr <- auth.get
      _    <-
        if canManage(curr) then
          for
            sOpt <- withToken(client.listStaffMembers)
            _    <- sOpt.map(staffMembers.set).getOrElse(IO.unit)
          yield ()
        else staffMembers.set(Nil)
      dOpt <- withToken(client.getStoreDeliverySettings)
      _    <- dOpt.map(d => deliverySettings.set(Some(d))).getOrElse(IO.unit)
    yield ()

  // ── Order Intake Mutations ─────────────────────────────────────────────────

  private def applyOrderUpdate(resOpt: Option[OrderView]): IO[Unit] =
    resOpt match
      case None          => IO.unit
      case Some(updated) =>
        for
          _   <- selectedOrder.set(Some(updated))
          _   <- refreshOrders
          _   <- refreshDashboard
          _   <- onDataMutated()
          msg <- i18n.now("adm-toast-order-updated")
          _   <- showToast(msg)
        yield ()

  def acceptOrder(orderId: OrderId, noteRaw: String = ""): IO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.acceptOrder(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def confirmOrderPayment(orderId: OrderId, noteRaw: String = ""): IO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.confirmOrderPayment(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def markOrderPaymentStatus(orderId: OrderId, status: PaymentStatus, noteRaw: String = ""): IO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.markOrderPaymentStatus(tok, orderId, status, noteOpt)).flatMap(applyOrderUpdate)

  def editOrderLine(cmd: EditOrderLineCmd): IO[Unit] =
    withToken(tok => client.editOrderLine(tok, cmd)).flatMap(applyOrderUpdate)

  def putOrderOnHold(orderId: OrderId, reasonRaw: String): IO[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some("Please enter a reason to put this order on hold."))
      case Right(reason) => withToken(tok => client.putOrderOnHold(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def resumeOrderFromHold(orderId: OrderId, noteRaw: String = ""): IO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.resumeOrderFromHold(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def advanceOrderStage(orderId: OrderId, target: OrderStatus, noteRaw: String = ""): IO[Unit] =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.advanceOrderStage(tok, orderId, target, noteOpt)).flatMap(applyOrderUpdate)

  def cancelOrder(orderId: OrderId, reasonRaw: String): IO[Unit] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some("Please enter a cancellation reason."))
      case Right(reason) => withToken(tok => client.cancelOrder(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def addOrderNote(orderId: OrderId, textRaw: String): IO[Unit] =
    NonEmptyString(textRaw.trim).toEither match
      case Left(_)     => errorBanner.set(Some("Note text must not be empty."))
      case Right(text) => withToken(tok => client.addOrderInternalNote(tok, orderId, text)).flatMap(applyOrderUpdate)

  def approveArtwork(orderId: OrderId, artworkId: ArtworkId, overrideFailures: Boolean): IO[Unit] =
    for
      res <- withToken(tok => client.approveArtwork(tok, artworkId, overrideFailures))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshOrderDetail(orderId)
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => IO.unit
    yield ()

  def requestArtworkChanges(orderId: OrderId, artworkId: ArtworkId, notesRaw: String): IO[Unit] =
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
            case None => IO.unit
        yield ()

  def rejectArtwork(orderId: OrderId, artworkId: ArtworkId, reasonRaw: String): IO[Unit] =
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
            case None => IO.unit
        yield ()

  private def staffToken: EitherT[IO, UploadIssue, SessionToken] =
    EitherT.fromOptionF(auth.get.map(_.map(_.session.token)), UploadIssue.SignInRequired)

  /** Claims a finished staff upload for its slot, then refreshes the order. */
  private def claimStaffUpload(
      job: UploadJob[StaffArtworkSlot],
      upload: UploadId
  ): EitherT[IO, UploadIssue, Unit] =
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
            .leftMap(UploadIssue.fromBackoffice)
            .as(orderId)
        case StaffArtworkSlot.Line(orderId, lineIndex, key, trim) =>
          client
            .uploadStaffOrderLineArtwork(token, orderId, lineIndex, key, payload(trim))
            .leftMap(UploadIssue.fromBackoffice)
            .as(orderId)
      _ <- EitherT.liftF(refreshOrderDetail(orderId) *> i18n.now("adm-od-artwork-uploaded-toast").flatMap(showToast))
    yield ()

  def rerunArtworkPreflight(orderId: OrderId, artworkId: ArtworkId): IO[Unit] =
    for
      res <- withToken(tok => client.rerunArtworkPreflight(tok, orderId, artworkId))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshOrderDetail(orderId)
            msg <- i18n.now("adm-od-artwork-preflight-toast")
            _   <- showToast(msg)
          yield ()
        case None => IO.unit
    yield ()

  def notifyLinkCopied(url: String): IO[Unit] =
    i18n.now("adm-od-artwork-link-copied").flatMap(showToast)

  // ── Manufacturing PDFs (Backoffice-Only) ───────────────────────────────────

  def generateProductionPdf(
      orderId: OrderId,
      snapshotId: DesignSnapshotId,
      profileId: ProductionProfileId
  ): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def downloadProductionPdf(outputId: ProductionOutputId, role: ProductionFileRole): IO[Unit] =
    withToken(tok => client.downloadProductionFile(tok, outputId, role)).flatMap {
      case None                  => IO.unit
      case Some((file, content)) =>
        BlobStorage.collect(content.body).value.attempt.flatMap {
          case Right(Right(bytes)) =>
            onDownloadBytes(file.fileName.value, content.info.contentType.value, bytes)
          case Right(Left(err)) =>
            errorBanner.set(Some(err.message))
          case Left(ex) =>
            errorBanner.set(Some(Option(ex.getMessage).getOrElse("Failed to download PDF")))
        }
    }

  // ── Catalog Mutations ──────────────────────────────────────────────────────

  private def applyCatalogUpdate(resOpt: Option[ProductCatalog], deleted: Boolean = false): IO[Unit] =
    resOpt match
      case None          => IO.unit
      case Some(updated) =>
        for
          _   <- catalog.set(Some(updated))
          _   <- onDataMutated()
          msg <- i18n.now(if deleted then "adm-toast-deleted" else "adm-toast-saved")
          _   <- showToast(msg)
        yield ()

  def upsertCategory(cat: ProductCategory): IO[Unit] =
    withToken(tok => client.upsertCategory(tok, cat)).flatMap(applyCatalogUpdate(_))

  def deleteCategory(id: CategoryId): IO[Unit] =
    withToken(tok => client.deleteCategory(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertMaterial(m: Material): IO[Unit] =
    withToken(tok => client.upsertMaterial(tok, m)).flatMap(applyCatalogUpdate(_))

  def deleteMaterial(id: MaterialId): IO[Unit] =
    withToken(tok => client.deleteMaterial(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertFinish(f: Finish): IO[Unit] =
    withToken(tok => client.upsertFinish(tok, f)).flatMap(applyCatalogUpdate(_))

  def deleteFinish(id: FinishId): IO[Unit] =
    withToken(tok => client.deleteFinish(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertPrintingMethod(pm: PrintingMethod): IO[Unit] =
    withToken(tok => client.upsertPrintingMethod(tok, pm)).flatMap(applyCatalogUpdate(_))

  def deletePrintingMethod(id: PrintingMethodId): IO[Unit] =
    withToken(tok => client.deletePrintingMethod(tok, id)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertShowcaseListing(sl: ShowcaseListing): IO[Unit] =
    withToken(tok => client.upsertShowcaseListing(tok, sl)).flatMap(applyCatalogUpdate(_))

  def deleteShowcaseListing(catId: CategoryId): IO[Unit] =
    withToken(tok => client.deleteShowcaseListing(tok, catId)).flatMap(applyCatalogUpdate(_, deleted = true))

  def upsertRule(rule: CompatibilityRule): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def deleteRule(id: RuleId): IO[Unit] =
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
        case None => IO.unit
    yield ()

  // ── Pricing Mutations & Simulation ─────────────────────────────────────────

  def simulateMargin(cmd: MarginSimulationCmd): IO[Option[MarginSimulationResult]] =
    withToken(tok => client.simulateMargin(tok, cmd))

  def savePromoCode(promo: PromoCode): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def togglePromoActive(id: DiscountCodeId, active: Boolean): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def deletePromoCode(id: DiscountCodeId): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def saveAgreement(agr: CustomerPriceAgreement): IO[Unit] =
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
        case None => IO.unit
    yield ()

  /** Saves `agr`; when it replaces an agreement with a different target/currency (re-targeted in the
    * editor), the previous one is deleted afterwards. Returns whether the save succeeded.
    */
  def replaceAgreement(previous: Option[(AgreementTarget, Currency)], agr: CustomerPriceAgreement): IO[Boolean] =
    for
      res <- withToken(tok => client.saveAgreement(tok, agr))
      ok  <- res match
        case Some(_) =>
          val stale = previous.filter((t, c) => t != agr.target || c != agr.currency)
          for
            _ <- stale match
              case Some((t, c)) => withToken(tok => client.deleteAgreement(tok, t, c)).void
              case None         => IO.unit
            _   <- refreshPricing
            _   <- onDataMutated()
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield true
        case None => IO.pure(false)
    yield ok

  def deleteAgreement(target: AgreementTarget, currency: Currency): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def savePricelist(pl: Pricelist): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def saveCostSheet(sheet: ProductionCostSheet): IO[Unit] =
    for
      res <- withToken(tok => client.saveCostSheet(tok, sheet))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshPricing
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => IO.unit
    yield ()

  // ── Customer Mutations ─────────────────────────────────────────────────────

  private def afterCustomerMutation(id: CustomerId): IO[Unit] =
    for
      _   <- refreshCustomers
      _   <- selectCustomer(id)
      _   <- refreshDashboard
      _   <- onDataMutated()
      msg <- i18n.now("adm-toast-saved")
      _   <- showToast(msg)
    yield ()

  /** Runs a customer mutation; on success refreshes lists + detail and returns `true` (editors close only then). */
  private def customerMutation(id: CustomerId)(
      f: SessionToken => EitherT[IO, BackofficeError, CustomerView]
  ): IO[Boolean] =
    withToken(f).flatMap {
      case Some(_) => afterCustomerMutation(id).as(true)
      case None    => IO.pure(false)
    }

  private def withReason(reasonRaw: String, missingMsg: String)(f: NonEmptyString => IO[Boolean]): IO[Boolean] =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some(missingMsg)).as(false)
      case Right(reason) => f(reason)

  /** Registers a customer and returns its id on success (so the view can open the new record). */
  def registerCustomer(cmd: RegisterCustomerCmd): IO[Option[CustomerId]] =
    withToken(tok => client.registerCustomer(tok, cmd)).flatMap {
      case Some(c) => afterCustomerMutation(c.id).as(Some(c.id))
      case None    => IO.none
    }

  def approveCustomer(id: CustomerId): IO[Boolean] =
    customerMutation(id)(tok => client.approveCustomer(tok, id))

  def suspendCustomer(id: CustomerId, reasonRaw: String): IO[Boolean] =
    withReason(reasonRaw, "Please enter a suspension reason.")(reason =>
      customerMutation(id)(tok => client.suspendCustomer(tok, id, reason))
    )

  def deactivateCustomer(id: CustomerId, reasonRaw: String): IO[Boolean] =
    withReason(reasonRaw, "Please enter a deactivation reason.")(reason =>
      customerMutation(id)(tok => client.deactivateCustomer(tok, id, reason))
    )

  def changeCustomerTier(id: CustomerId, tier: CustomerTier): IO[Boolean] =
    customerMutation(id)(tok => client.changeCustomerTier(tok, id, tier))

  def grantCustomerPaymentTerms(id: CustomerId, terms: PaymentTerms): IO[Boolean] =
    customerMutation(id)(tok => client.grantCustomerPaymentTerms(tok, id, terms))

  def addCustomerNote(id: CustomerId, textRaw: String): IO[Boolean] =
    withReason(textRaw, "Note text must not be empty.")(text =>
      customerMutation(id)(tok => client.addCustomerNote(tok, id, text))
    )

  def updateCustomerProfile(cmd: UpdateCustomerProfileCmd): IO[Boolean] =
    customerMutation(cmd.id)(tok => client.updateCustomerProfile(tok, cmd))

  /** Opens a customer's detail in the Customers screen (e.g. from the dashboard approvals queue). */
  def openCustomer(id: CustomerId): IO[Unit] =
    selectCustomer(id).flatMap(_ => navigate(AdminRoute.Customers))

  // ── Staff & Store Settings Mutations ───────────────────────────────────────

  def createStaffMember(cmd: CreateStaffCmd): IO[Unit] =
    for
      res <- withToken(tok => client.createStaffMember(tok, cmd))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => IO.unit
    yield ()

  def updateStaffRoles(id: EmployeeId, roles: Set[EmployeeRole]): IO[Unit] =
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
          case None => IO.unit
      yield ()

  def setStaffActive(id: EmployeeId, active: Boolean): IO[Unit] =
    for
      res <- withToken(tok => client.setStaffActive(tok, id, active))
      _   <- res match
        case Some(_) =>
          for
            _   <- refreshStaffAndSettings
            msg <- i18n.now("adm-toast-saved")
            _   <- showToast(msg)
          yield ()
        case None => IO.unit
    yield ()

  def upsertPickupLocation(loc: ShopPickupLocation): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def deletePickupLocation(id: DeliveryOptionId): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def upsertCourierOption(opt: CourierServiceOption): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def deleteCourierOption(currency: Currency, id: DeliveryOptionId): IO[Unit] =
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
        case None => IO.unit
    yield ()

  def upsertBankAccount(currency: Currency, account: BankAccountConfig): IO[Unit] =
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
        case None => IO.unit
    yield ()

object BackofficeState:

  def init(
      client: BackofficeFacade,
      i18n: AppI18n[Language],
      initialRoute: AdminRoute = AdminRoute.Dashboard,
      onRouteChange: AdminRoute => IO[Unit] = _ => IO.unit,
      onLanguagePersist: Language => IO[Unit] = _ => IO.unit,
      onDataMutated: () => IO[Unit] = () => IO.unit,
      theme: Option[mpbuilder.ui.kit.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise cleared and the login gate is shown. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: Option[SessionToken] => IO[Unit] = _ => IO.unit,
      onDownloadBytes: (String, String, Array[Byte]) => IO[Unit] = (_, _, _) => IO.unit,
      /** Load the initial route's data for a resumed session now. The unified SPA passes `false` when it boots
        * into the storefront: staff data then loads on the first `navigate` into `#/admin` instead of delaying
        * the storefront's first paint.
        */
      loadRouteData: Boolean = true
  )(
      /** Sends picked files to the backoffice (in-process for the static demo, HTTP against the API server). */
      uploads: UploadTransport,
      blobLinks: BlobLinks
  ): Resource[IO, BackofficeState] =
    for
      loaders <- Loaders.init
      boot    <- Resource.eval(
        for
          themeCtl    <- theme.fold(mpbuilder.ui.kit.theme.ThemeController.init())(IO.pure)
          resumedAuth <- resumeSession(client, savedSession)
          _           <- (savedSession, resumedAuth) match
            case (Some(_), None) => onSessionPersist(None)
            case (_, Some(sa))   => onSessionPersist(Some(sa.session.token))
            case (None, None)    => IO.unit
          artPrevH <- ArtworkComponents.PreviewModal.Handle.make(blobLinks)
          staffUps <- FileUploads.init[StaffArtworkSlot, StaffArtworkSlot](identity)
          toastRef <- ToastState.init()
        yield (themeCtl, resumedAuth, artPrevH, staffUps, toastRef)
      )
      (themeCtl, resumedAuth, artPrevH, staffUps, toastRef) = boot
      routeRef                                              = Ref.make[AdminRoute](initialRoute)
      authRef                                               = Ref.make[Option[StaffAuthResult]](resumedAuth)
      dashRef                                               = Ref.make[Option[BackofficeDashboardSummary]](None)
      ordersRef                                             = Ref.make[List[OrderView]](Nil)
      ordFiltRef                                            = Ref.make[Option[OrderStatusKind]](None)
      ordSearch                                             = Ref.make("")
      selOrdRef                                             = Ref.make[Option[OrderView]](None)
      selArtRef                                             = Ref.make[List[ArtworkSubmissionView]](Nil)
      profsRef                                              = Ref.make[List[ProductionProfile]](Nil)
      snapsRef                                              = Ref.make[List[DesignSnapshot]](Nil)
      outsRef                                               = Ref.make[List[ProductionOutput]](Nil)
      genForRef                                             = Ref.make[Option[DesignSnapshotId]](None)
      catRef                                                = Ref.make[Option[ProductCatalog]](None)
      rulesRef                                              = Ref.make[Option[CompatibilityRuleset]](None)
      plRef                                                 = Ref.make[List[Pricelist]](Nil)
      agrRef                                                = Ref.make[List[CustomerPriceAgreement]](Nil)
      promoRef                                              = Ref.make[List[PromoCode]](Nil)
      costRef                                               = Ref.make[List[ProductionCostSheet]](Nil)
      custRef                                               = Ref.make[List[CustomerView]](Nil)
      custFiltRef                                           = Ref.make[Option[CustomerStatus]](None)
      custSearch                                            = Ref.make("")
      selCustRef                                            = Ref.make[Option[CustomerDetailView]](None)
      staffRef                                              = Ref.make[List[StaffMemberView]](Nil)
      delivRef                                              = Ref.make[Option[StoreDeliverySettingsView]](None)
      priTabRef                                             = Ref.make("simulator")
      priCustRef                                            = Ref.make[Option[CustomerId]](None)
      mobNavRef                                             = Ref.make(false)
      errRef                                                = Ref.make[Option[String]](None)
      busyRef                                               = Ref.make(false)
      state                                                 = new BackofficeState(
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
      _ <- staffUps.run(loaders, uploads)(state.staffToken)(state.claimStaffUpload)
      _ <- Resource.eval(resumedAuth match
        case Some(_) if loadRouteData => state.refreshCurrentRoute
        case _                        => IO.unit)
    yield state

  private def resumeSession(client: BackofficeFacade, saved: Option[SessionToken]): IO[Option[StaffAuthResult]] =
    saved match
      case None        => IO.none
      case Some(token) =>
        client.validateStaffSession(token).value.attempt.map {
          case Right(Right(sa)) => Some(sa)
          case _                => None
        }
