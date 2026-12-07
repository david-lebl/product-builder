package mpbuilder.admin.state

import kyo.*
import mpbuilder.admin.port.BackofficeClient
import mpbuilder.artwork.*
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*
import mpbuilder.ui.components.{ArtworkComponents, BrowserPickedFile, ToastState}
import mpbuilder.ui.components.SignalOps.*
import mpbuilder.ui.i18n.AppI18n
import mpbuilder.ui.task.Loaders

enum AdminRoute derives CanEqual:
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
      case Dashboard             => s"$base/dashboard"
      case Orders                => s"$base/orders"
      case OrderDetail(orderId)  => s"$base/orders/${orderId.value}"
      case Catalog               => s"$base/catalog"
      case Pricing               => s"$base/pricing"
      case Customers             => s"$base/customers"
      case StaffAndSettings      => s"$base/settings"

  /** Parses both prefixed (`#/admin/orders/ord-1`) and standalone (`#/orders/ord-1`) hashes. */
  def fromHash(hash: String, requireAdminPrefix: Boolean = false): Option[AdminRoute] =
    val clean    = hash.stripPrefix("#").stripPrefix("/")
    val segments = clean.split("/").toList.filter(_.nonEmpty)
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
      case Nil | List("dashboard")     => Some(Dashboard)
      case List("orders")              => Some(Orders)
      case List("orders", orderId)     => Some(OrderDetail(OrderId.unsafe(orderId)))
      case List("catalog")             => Some(Catalog)
      case List("pricing")             => Some(Pricing)
      case List("customers")           => Some(Customers)
      case List("settings")            => Some(StaffAndSettings)
      case _                           => None
    }

/** Reactive Backoffice coordinator holding staff auth, routing, order intake, catalog, pricing, customers, staff & store settings. */
final class BackofficeState(
    val client: BackofficeClient,
    val i18n: AppI18n,
    val route: SignalRef[AdminRoute],
    val auth: SignalRef[Option[StaffAuthResult]],
    val dashboard: SignalRef[Option[BackofficeDashboardSummary]],
    val orders: SignalRef[List[OrderView]],
    val orderStatusFilter: SignalRef[Option[OrderStatusKind]],
    val orderSearch: SignalRef[String],
    val selectedOrder: SignalRef[Option[OrderView]],
    val selectedOrderArtwork: SignalRef[List[ArtworkSubmissionView]],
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
    val busy: SignalRef[Boolean],
    val onRouteChange: AdminRoute => Unit < Sync,
    val onLanguagePersist: Language => Unit < Sync,
    val onDataMutated: () => Unit < Async,
    /** Persists or clears the staff session token (browser glue: `localStorage`) so a reload stays signed in. */
    val onSessionPersist: Option[SessionToken] => Unit < Sync,
    val theme: mpbuilder.ui.theme.ThemeController,
    val ordersLoaded: SignalRef[Boolean],
    val pricingLoaded: SignalRef[Boolean],
    val customersLoaded: SignalRef[Boolean],
    val staffLoaded: SignalRef[Boolean],
    val selectedOrderArtworkLoading: SignalRef[Boolean],
    val selectedCustomerLoading: SignalRef[Boolean],
    /** Bumped to reload the active route; `0` = deferred until first `navigate` / `refreshCurrentRoute` (`loadRouteData = false`). */
    private val routeReload: SignalRef[Int],
    /** Order selected in the Order Intake master-detail side pane (loaded in the background). */
    private val inspectedOrderId: SignalRef[Option[OrderId]],
    private val orderDetailReload: SignalRef[Int],
    /** Customer selected in the Customer Manager master-detail side pane (loaded in the background). */
    private val selectedCustomerId: SignalRef[Option[CustomerId]],
    private val customerDetailReload: SignalRef[Int],
    /** Loads derived from this state; event handlers never await route or detail loads. */
    val loaders: Loaders,
):

  /** Waits until every background load (route data, order/customer detail, post-mutation refreshes) has caught up. */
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

  private def withToken[A](f: SessionToken => A < (Abort[BackofficeError] & Async)): Option[A] < Async =
    auth.get.flatMap {
      case None => None
      case Some(staffAuth) =>
        Abort.run[BackofficeError](f(staffAuth.session.token)).flatMap {
          case Result.Success(v) => Some(v)
          case Result.Failure(err @ (BackofficeError.Unauthenticated(_) | BackofficeError.NotAnEmployeeSession)) =>
            auth.set(None).andThen(onSessionPersist(None)).andThen(errorBanner.set(Some(err.message))).andThen(None)
          case Result.Failure(err) =>
            errorBanner.set(Some(err.message)).andThen(None)
          case Result.Panic(ex) =>
            errorBanner.set(Some(Option(ex.getMessage).getOrElse("Unexpected backoffice error"))).andThen(None)
        }
    }

  /** Company registry (ARES) lookup for the customer forms; errors stay in the form (no error banner). */
  def lookupCompany(query: String): RegisteredCompany < (Async & Abort[CompanyLookupError]) =
    auth.get.flatMap {
      case None => Abort.fail(CompanyLookupError.RegistryUnavailable("not signed in"))
      case Some(staffAuth) =>
        client.lookupCompany(staffAuth.session.token, query).mapAbort {
          case BackofficeError.CompanyLookupFailure(err) => err
          case other                                    => CompanyLookupError.RegistryUnavailable(other.message)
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

  def login(emailRaw: String, passwordRaw: String): Either[String, StaffAuthResult] < Async =
    for
      _ <- errorBanner.set(None)
      _ <- busy.set(true)
      validated = (EmailAddress(emailRaw.trim).toEither, NonEmptyString(passwordRaw).toEither) match
                    case (Left(e), _) => Left(e.mkString(", "))
                    case (_, Left(e)) => Left(e.mkString(", "))
                    case (Right(em), Right(pw)) => Right((em, pw))
      res <- (validated match
               case Left(msg) => Kyo.lift(Left(msg): Either[String, StaffAuthResult]): Either[String, StaffAuthResult] < Async
               case Right((em, pw)) =>
                 Abort.run[BackofficeError](client.loginStaff(em, pw)).flatMap {
                   case Result.Success(staffAuth) =>
                     for
                       _   <- auth.set(Some(staffAuth))
                       _   <- onSessionPersist(Some(staffAuth.session.token))
                       _   <- routeReload.updateAndGet(n => if n == 0 then 1 else n).unit
                       msg <- i18n.now("adm-toast-signed-in", Dict("name" -> staffAuth.employee.displayName.value))
                       _   <- showToast(msg)
                     yield Right(staffAuth): Either[String, StaffAuthResult]
                   case Result.Failure(err) => Kyo.lift(Left(err.message): Either[String, StaffAuthResult])
                   case Result.Panic(ex)    => Kyo.lift(Left(Option(ex.getMessage).getOrElse("Login error")): Either[String, StaffAuthResult])
                 })
      _ <- busy.set(false)
    yield res

  def logout: Unit < Async =
    for
      curr <- auth.get
      _ <- curr match
             case Some(sa) => client.logoutStaff(sa.session.token)
             case None     => Kyo.unit
      _   <- auth.set(None)
      _   <- onSessionPersist(None)
      _   <- dashboard.set(None)
      _   <- orders.set(Nil)
      _   <- ordersLoaded.set(false)
      _   <- selectedOrder.set(None)
      _   <- selectedOrderArtwork.set(Nil)
      _   <- selectedOrderArtworkLoading.set(false)
      _   <- inspectedOrderId.set(None)
      _   <- catalog.set(None)
      _   <- ruleset.set(None)
      _   <- pricelists.set(Nil)
      _   <- agreements.set(Nil)
      _   <- promoCodes.set(Nil)
      _   <- costSheets.set(Nil)
      _   <- pricingLoaded.set(false)
      _   <- customers.set(Nil)
      _   <- customersLoaded.set(false)
      _   <- selectedCustomer.set(None)
      _   <- selectedCustomerId.set(None)
      _   <- selectedCustomerLoading.set(false)
      _   <- staffMembers.set(Nil)
      _   <- staffLoaded.set(false)
      _   <- deliverySettings.set(None)
      _   <- errorBanner.set(None)
      msg <- i18n.now("adm-toast-signed-out")
      _   <- showToast(msg)
    yield ()

  // ── Routing & Background Data Loading ──────────────────────────────────────

  /** Starts the background loaders that follow this state for as long as the enclosing `Scope` lives:
    *   - the active route's data, reloaded on route/session/refresh changes (superseding any in-flight load);
    *   - the active order's detail & artwork (full-screen `OrderDetail` or master-detail row selection on `Orders`);
    *   - the selected customer's detail & artworks on `Customers`.
    */
  private def startLoaders(using Frame): Unit < (Sync & Scope) =
    val authToken = auth.mapDistinct(_.map(_.session.token))
    val routeKey =
      route
        .combineLatest(authToken)
        .combineLatest(routeReload)
        .mapDistinct { case ((r, tok), rev) => BackofficeState.RouteKey(r, tok, rev) }
    val activeOrderId =
      route
        .combineLatest(inspectedOrderId)
        .mapDistinct {
          case (AdminRoute.OrderDetail(id), _) => Some(id)
          case (AdminRoute.Orders, idOpt)      => idOpt
          case _                               => None
        }
    val orderDetailKey =
      activeOrderId
        .combineLatest(authToken)
        .combineLatest(routeReload)
        .combineLatest(orderDetailReload)
        .mapDistinct { case (((idOpt, tok), rRev), dRev) => BackofficeState.OrderDetailKey(idOpt, tok, rRev, dRev) }
    val activeCustomerId =
      route
        .combineLatest(selectedCustomerId)
        .mapDistinct {
          case (AdminRoute.Customers, idOpt) => idOpt
          case _                             => None
        }
    val customerDetailKey =
      activeCustomerId
        .combineLatest(authToken)
        .combineLatest(routeReload)
        .combineLatest(customerDetailReload)
        .mapDistinct { case (((idOpt, tok), rRev), dRev) => BackofficeState.CustomerDetailKey(idOpt, tok, rRev, dRev) }
    for
      _ <- loaders.latest(routeKey)(loadRoute)
      _ <- loaders.latest(orderDetailKey)(loadOrderDetailForKey)
      _ <- loaders.latest(customerDetailKey)(loadCustomerDetailForKey)
    yield ()

  def navigate(next: AdminRoute, syncHash: Boolean = true): Unit < Sync =
    for
      prev <- route.get
      _    <- mobileNavOpen.set(false)
      _    <- errorBanner.set(None)
      _ <- next match
             case AdminRoute.OrderDetail(orderId) =>
               selectedOrder.get.map {
                 case Some(cur) if cur.id == orderId => Kyo.unit
                 case _                              => selectedOrder.set(None).andThen(selectedOrderArtwork.set(Nil))
               }
             case _ => Kyo.unit
      _ <- route.set(next)
      _ <- routeReload.updateAndGet { rev =>
             if rev == 0 then 1
             else if syncHash && prev == next then rev + 1
             else rev
           }.unit
      _ <- if syncHash then onRouteChange(next) else Kyo.unit
    yield ()

  def refreshCurrentRoute: Unit < Sync =
    routeReload.updateAndGet(_ + 1).unit

  def refreshOrders: Unit < Sync =
    loaders.spawn(loadOrders)

  def refreshDashboard: Unit < Sync =
    loaders.spawn(loadDashboard)

  def refreshOrderDetail(orderId: OrderId): Unit < Sync =
    loaders.spawn(loadOrderDetail(orderId))

  def refreshCatalog: Unit < Sync =
    loaders.spawn(loadCatalog)

  def refreshPricing: Unit < Sync =
    loaders.spawn(loadPricing)

  def refreshCustomers: Unit < Sync =
    loaders.spawn(loadCustomers)

  def refreshStaffAndSettings: Unit < Sync =
    loaders.spawn(loadStaffAndSettings)

  /** Opens an order in the Order Intake master-detail side pane without blocking the click handler. */
  def inspectOrder(ord: OrderView): Unit < Sync =
    for
      prev <- selectedOrder.get
      _    <- selectedOrder.set(Some(ord))
      _    <- if prev.exists(_.id == ord.id) then Kyo.unit else selectedOrderArtwork.set(Nil)
      _    <- selectedOrderArtworkLoading.set(true)
      _    <- inspectedOrderId.set(Some(ord.id))
      _    <- orderDetailReload.updateAndGet(_ + 1).unit
    yield ()

  def openCustomerPricing(customerId: CustomerId): Unit < Sync =
    for
      _ <- pricingFocusTab.set("agreements")
      _ <- pricingFocusCustomerId.set(Some(customerId))
      _ <- navigate(AdminRoute.Pricing)
    yield ()

  /** Selects a customer for detail loading (non-blocking; cancels any previous in-flight detail fetch). */
  def selectCustomer(id: CustomerId): Unit < Sync =
    for
      prev <- selectedCustomer.get
      _    <- if prev.exists(_.customer.id == id) then Kyo.unit else selectedCustomerLoading.set(true)
      _    <- selectedCustomerId.set(Some(id))
      _    <- customerDetailReload.updateAndGet(_ + 1).unit
    yield ()

  private def loadRoute(key: BackofficeState.RouteKey): Unit < Async =
    if key.token.isEmpty || key.reload == 0 then Kyo.unit
    else
      key.route match
        case AdminRoute.Dashboard        => loadDashboard
        case AdminRoute.Orders           => loadOrders
        case AdminRoute.OrderDetail(_)   => Kyo.unit // loaded by orderDetailKey
        case AdminRoute.Catalog          => loadCatalog
        case AdminRoute.Pricing          => loadPricing
        case AdminRoute.Customers        => loadCustomers
        case AdminRoute.StaffAndSettings => loadStaffAndSettings

  private def loadOrderDetailForKey(key: BackofficeState.OrderDetailKey): Unit < Async =
    if key.token.isEmpty || key.routeReload == 0 then selectedOrderArtworkLoading.set(false)
    else
      key.orderId match
        case None          => selectedOrderArtworkLoading.set(false)
        case Some(orderId) => loadOrderDetail(orderId)

  private def loadCustomerDetailForKey(key: BackofficeState.CustomerDetailKey): Unit < Async =
    if key.token.isEmpty || key.routeReload == 0 then selectedCustomerLoading.set(false)
    else
      key.customerId match
        case None     => selectedCustomerLoading.set(false)
        case Some(id) => loadCustomerDetail(id)

  private def loadDashboard: Unit < Async =
    withToken(client.getDashboardSummary).flatMap {
      case Some(d) => dashboard.set(Some(d))
      case None    => Kyo.unit
    }

  private def loadOrders: Unit < Async =
    withToken(tok => client.listOrders(tok, OrderFilter())).flatMap {
      case Some(list) => orders.set(list).andThen(ordersLoaded.set(true))
      case None       => Kyo.unit
    }

  private def loadOrderDetail(orderId: OrderId): Unit < Async =
    Sync.ensure(selectedOrderArtworkLoading.set(false)) {
      for
        _ <- selectedOrderArtworkLoading.set(true)
        fetched <- Async.zip(
                     withToken(tok => client.getOrder(tok, orderId)),
                     withToken(tok => client.listOrderArtwork(tok, orderId)),
                   )
        (ordOpt, artOpt) = fetched
        _ <- ordOpt.map(o => selectedOrder.set(Some(o))).getOrElse(Kyo.unit)
        _ <- artOpt.map(selectedOrderArtwork.set).getOrElse(Kyo.unit)
      yield ()
    }

  private def loadCatalog: Unit < Async =
    for
      fetched <- Async.zip(withToken(client.getCatalog), withToken(client.getRuleset))
      (catOpt, rulesOpt) = fetched
      _ <- catOpt.map(c => catalog.set(Some(c))).getOrElse(Kyo.unit)
      _ <- rulesOpt.map(r => ruleset.set(Some(r))).getOrElse(Kyo.unit)
    yield ()

  private def loadPricing: Unit < Async =
    for
      fetched <- Async.zip(
                   Async.zip(withToken(client.getCatalog), withToken(client.listPricelists), withToken(client.listAgreements)),
                   Async.zip(withToken(client.listPromoCodes), withToken(client.listCostSheets), withToken(tok => client.listCustomers(tok, CustomerFilter()))),
                 )
      ((catOpt, plOpt, agrOpt), (prOpt, csOpt, custOpt)) = fetched
      _ <- catOpt.map(c => catalog.set(Some(c))).getOrElse(Kyo.unit)
      _ <- plOpt.map(pricelists.set).getOrElse(Kyo.unit)
      _ <- agrOpt.map(agreements.set).getOrElse(Kyo.unit)
      _ <- prOpt.map(promoCodes.set).getOrElse(Kyo.unit)
      _ <- csOpt.map(costSheets.set).getOrElse(Kyo.unit)
      _ <- custOpt.map(c => customers.set(c).andThen(customersLoaded.set(true))).getOrElse(Kyo.unit)
      _ <- if plOpt.isDefined || agrOpt.isDefined || prOpt.isDefined || csOpt.isDefined then pricingLoaded.set(true) else Kyo.unit
    yield ()

  private def loadCustomers: Unit < Async =
    for
      fetched <- Async.zip(
                   withToken(tok => client.listCustomers(tok, CustomerFilter())),
                   withToken(client.listAgreements),
                   withToken(tok => client.listOrders(tok, OrderFilter())),
                 )
      (res, agrOpt, ordOpt) = fetched
      _ <- res.map(c => customers.set(c).andThen(customersLoaded.set(true))).getOrElse(Kyo.unit)
      _ <- agrOpt.map(agreements.set).getOrElse(Kyo.unit)
      _ <- ordOpt.map(o => orders.set(o).andThen(ordersLoaded.set(true))).getOrElse(Kyo.unit)
    yield ()

  private def loadCustomerDetail(id: CustomerId): Unit < Async =
    Sync.ensure(selectedCustomerLoading.set(false)) {
      for
        _   <- selectedCustomerLoading.set(true)
        res <- withToken(tok => client.getCustomerDetail(tok, id))
        _   <- res.map(d => selectedCustomer.set(Some(d))).getOrElse(Kyo.unit)
      yield ()
    }

  private def loadStaffAndSettings: Unit < Async =
    auth.get.flatMap { curr =>
      if canManage(curr) then
        for
          fetched <- Async.zip(withToken(client.listStaffMembers), withToken(client.getStoreDeliverySettings))
          (sOpt, dOpt) = fetched
          _ <- sOpt.map(s => staffMembers.set(s).andThen(staffLoaded.set(true))).getOrElse(Kyo.unit)
          _ <- dOpt.map(d => deliverySettings.set(Some(d))).getOrElse(Kyo.unit)
        yield ()
      else
        for
          _    <- staffMembers.set(Nil)
          _    <- staffLoaded.set(true)
          dOpt <- withToken(client.getStoreDeliverySettings)
          _    <- dOpt.map(d => deliverySettings.set(Some(d))).getOrElse(Kyo.unit)
        yield ()
    }

  // ── Order Intake Mutations ─────────────────────────────────────────────────

  private def applyOrderUpdate(resOpt: Option[OrderView]): Unit < Async =
    resOpt match
      case None => Kyo.unit
      case Some(updated) =>
        for
          _   <- selectedOrder.set(Some(updated))
          _   <- orders.updateAndGet(list =>
                   if list.exists(_.id == updated.id) then list.map(o => if o.id == updated.id then updated else o)
                   else list
                 ).unit
          _   <- loaders.spawn(Async.zip(loadOrders, loadDashboard).unit)
          _   <- onDataMutated()
          msg <- i18n.now("adm-toast-order-updated")
          _   <- showToast(msg)
        yield ()

  def acceptOrder(orderId: OrderId, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.acceptOrder(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def confirmOrderPayment(orderId: OrderId, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.confirmOrderPayment(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def markOrderPaymentStatus(orderId: OrderId, status: PaymentStatus, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.markOrderPaymentStatus(tok, orderId, status, noteOpt)).flatMap(applyOrderUpdate)

  def editOrderLine(cmd: EditOrderLineCmd): Unit < Async =
    withToken(tok => client.editOrderLine(tok, cmd)).flatMap(applyOrderUpdate)

  def putOrderOnHold(orderId: OrderId, reasonRaw: String): Unit < Async =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some("Please enter a reason to put this order on hold."))
      case Right(reason) => withToken(tok => client.putOrderOnHold(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def resumeOrderFromHold(orderId: OrderId, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.resumeOrderFromHold(tok, orderId, noteOpt)).flatMap(applyOrderUpdate)

  def advanceOrderStage(orderId: OrderId, target: OrderStatus, noteRaw: String = ""): Unit < Async =
    val noteOpt = NonEmptyString(noteRaw.trim).toOption
    withToken(tok => client.advanceOrderStage(tok, orderId, target, noteOpt)).flatMap(applyOrderUpdate)

  def cancelOrder(orderId: OrderId, reasonRaw: String): Unit < Async =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some("Please enter a cancellation reason."))
      case Right(reason) => withToken(tok => client.cancelOrder(tok, orderId, reason)).flatMap(applyOrderUpdate)

  def addOrderNote(orderId: OrderId, textRaw: String): Unit < Async =
    NonEmptyString(textRaw.trim).toEither match
      case Left(_)     => errorBanner.set(Some("Note text must not be empty."))
      case Right(text) => withToken(tok => client.addOrderInternalNote(tok, orderId, text)).flatMap(applyOrderUpdate)

  private def applyArtworkUpdate(orderId: OrderId, art: ArtworkSubmissionView, toastKey: String): Unit < Async =
    for
      _ <- selectedOrderArtwork.updateAndGet(list =>
             if list.exists(_.id == art.id) then list.map(a => if a.id == art.id then art else a)
             else list :+ art
           ).unit
      _   <- refreshOrderDetail(orderId)
      msg <- i18n.now(toastKey)
      _   <- showToast(msg)
    yield ()

  def approveArtwork(orderId: OrderId, artworkId: ArtworkId, overrideFailures: Boolean): Unit < Async =
    withToken(tok => client.approveArtwork(tok, artworkId, overrideFailures)).flatMap {
      case Some(art) => applyArtworkUpdate(orderId, art, "adm-toast-saved")
      case None      => Kyo.unit
    }

  def requestArtworkChanges(orderId: OrderId, artworkId: ArtworkId, notesRaw: String): Unit < Async =
    NonEmptyString(notesRaw.trim).toEither match
      case Left(_) => errorBanner.set(Some("Please describe the required artwork changes."))
      case Right(notes) =>
        withToken(tok => client.requestArtworkChanges(tok, artworkId, notes)).flatMap {
          case Some(art) => applyArtworkUpdate(orderId, art, "adm-toast-saved")
          case None      => Kyo.unit
        }

  def rejectArtwork(orderId: OrderId, artworkId: ArtworkId, reasonRaw: String): Unit < Async =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_) => errorBanner.set(Some("Please provide a rejection reason."))
      case Right(reason) =>
        withToken(tok => client.rejectArtwork(tok, artworkId, reason)).flatMap {
          case Some(art) => applyArtworkUpdate(orderId, art, "adm-toast-saved")
          case None      => Kyo.unit
        }

  private def toStaffPayload(file: BrowserPickedFile, expectedTrim: Dimension2D): StaffArtworkUploadPayload =
    val sf = ArtworkComponents.toUploadPayload(file, expectedTrim, None)
    StaffArtworkUploadPayload(
      fileName = sf.fileName,
      mimeType = sf.mimeType,
      sizeBytes = sf.sizeBytes,
      downloadUrl = sf.downloadUrl,
      previewUrl = sf.previewUrl,
      resolutionDpi = sf.resolutionDpi,
      bleedMm = sf.bleedMm,
      colorSpace = sf.colorSpace,
      pageCount = sf.pageCount,
      fontsEmbedded = sf.fontsEmbedded,
    )

  def uploadStaffArtworkRevision(
      orderId: OrderId,
      artworkId: ArtworkId,
      expectedTrim: Dimension2D,
      file: BrowserPickedFile,
  ): Unit < Async =
    val payload = toStaffPayload(file, expectedTrim)
    withToken(tok => client.uploadStaffArtworkRevision(tok, orderId, artworkId, payload)).flatMap {
      case Some(art) => applyArtworkUpdate(orderId, art, "adm-od-artwork-uploaded-toast")
      case None      => Kyo.unit
    }

  def uploadStaffOrderLineArtwork(
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      expectedTrim: Dimension2D,
      file: BrowserPickedFile,
  ): Unit < Async =
    val payload = toStaffPayload(file, expectedTrim)
    withToken(tok => client.uploadStaffOrderLineArtwork(tok, orderId, lineIndex, componentKey, payload)).flatMap {
      case Some(art) => applyArtworkUpdate(orderId, art, "adm-od-artwork-uploaded-toast")
      case None      => Kyo.unit
    }

  def rerunArtworkPreflight(orderId: OrderId, artworkId: ArtworkId): Unit < Async =
    withToken(tok => client.rerunArtworkPreflight(tok, orderId, artworkId)).flatMap {
      case Some(art) => applyArtworkUpdate(orderId, art, "adm-od-artwork-preflight-toast")
      case None      => Kyo.unit
    }

  def notifyLinkCopied(url: String): Unit < Async =
    i18n.now("adm-od-artwork-link-copied").flatMap(showToast)

  // ── Catalog Mutations ──────────────────────────────────────────────────────

  private def applyCatalogUpdate(resOpt: Option[ProductCatalog], deleted: Boolean = false): Unit < Async =
    resOpt match
      case None => Kyo.unit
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
      _ <- res match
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
      _ <- res match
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

  def savePromoCode(promo: PromoCode): Unit < Async =
    for
      res <- withToken(tok => client.savePromoCode(tok, promo))
      _ <- res match
             case Some(saved) =>
               for
                 _   <- promoCodes.updateAndGet(list =>
                          if list.exists(_.id == saved.id) then list.map(p => if p.id == saved.id then saved else p)
                          else list :+ saved
                        ).unit
                 _   <- refreshPricing
                 _   <- onDataMutated()
                 msg <- i18n.now("adm-toast-saved")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  def togglePromoActive(id: DiscountCodeId, active: Boolean): Unit < Async =
    for
      res <- withToken(tok => client.setPromoCodeActive(tok, id, active))
      _ <- res match
             case Some(saved) =>
               for
                 _   <- promoCodes.updateAndGet(_.map(p => if p.id == saved.id then saved else p)).unit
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
      _ <- res match
             case Some(_) =>
               for
                 _   <- promoCodes.updateAndGet(_.filterNot(_.id == id)).unit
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
      _ <- res match
             case Some(saved) =>
               for
                 _   <- agreements.updateAndGet(list =>
                          val filtered = list.filterNot(a => a.target == saved.target && a.currency == saved.currency)
                          filtered :+ saved
                        ).unit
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
      ok <- res match
              case Some(saved) =>
                val stale = previous.filter((t, c) => t != agr.target || c != agr.currency)
                for
                  _   <- stale match
                           case Some((t, c)) => withToken(tok => client.deleteAgreement(tok, t, c)).unit
                           case None         => Kyo.unit
                  _   <- agreements.updateAndGet { list =>
                           val withoutStale = stale.fold(list) { case (t, c) => list.filterNot(a => a.target == t && a.currency == c) }
                           withoutStale.filterNot(a => a.target == saved.target && a.currency == saved.currency) :+ saved
                         }.unit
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
      _ <- res match
             case Some(_) =>
               for
                 _   <- agreements.updateAndGet(_.filterNot(a => a.target == target && a.currency == currency)).unit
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
      _ <- res match
             case Some(saved) =>
               for
                 _   <- pricelists.updateAndGet(list =>
                          if list.exists(_.id == saved.id) then list.map(p => if p.id == saved.id then saved else p)
                          else list :+ saved
                        ).unit
                 _   <- refreshPricing
                 _   <- onDataMutated()
                 msg <- i18n.now("adm-toast-saved")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  def saveCostSheet(sheet: ProductionCostSheet): Unit < Async =
    for
      res <- withToken(tok => client.saveCostSheet(tok, sheet))
      _ <- res match
             case Some(saved) =>
               for
                 _   <- costSheets.updateAndGet(list =>
                          if list.exists(_.currency == saved.currency) then list.map(s => if s.currency == saved.currency then saved else s)
                          else list :+ saved
                        ).unit
                 _   <- refreshPricing
                 msg <- i18n.now("adm-toast-saved")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  // ── Customer Mutations ─────────────────────────────────────────────────────

  private def afterCustomerMutation(updated: CustomerView): Unit < Async =
    for
      _ <- customers.updateAndGet(list =>
             if list.exists(_.id == updated.id) then list.map(c => if c.id == updated.id then updated else c)
             else list :+ updated
           ).unit
      _   <- selectedCustomer.updateAndGet(_.map(d => if d.customer.id == updated.id then d.copy(customer = updated) else d)).unit
      _   <- loaders.spawn(Async.zip(loadCustomers, loadDashboard, loadCustomerDetail(updated.id)).unit)
      _   <- onDataMutated()
      msg <- i18n.now("adm-toast-saved")
      _   <- showToast(msg)
    yield ()

  /** Runs a customer mutation; on success updates state immediately, refreshes in the background, and returns `true`. */
  private def customerMutation(id: CustomerId)(
      f: SessionToken => CustomerView < (Abort[BackofficeError] & Async),
  ): Boolean < Async =
    withToken(f).flatMap {
      case Some(updated) => afterCustomerMutation(updated).andThen(true)
      case None          => false
    }

  private def withReason(reasonRaw: String, missingMsg: String)(f: NonEmptyString => Boolean < Async): Boolean < Async =
    NonEmptyString(reasonRaw.trim).toEither match
      case Left(_)       => errorBanner.set(Some(missingMsg)).andThen(false)
      case Right(reason) => f(reason)

  /** Registers a customer and returns its id on success (so the view can open the new record). */
  def registerCustomer(cmd: RegisterCustomerCmd): Option[CustomerId] < Async =
    withToken(tok => client.registerCustomer(tok, cmd)).flatMap {
      case Some(c) => afterCustomerMutation(c).andThen(Some(c.id))
      case None    => None
    }

  def approveCustomer(id: CustomerId): Boolean < Async =
    customerMutation(id)(tok => client.approveCustomer(tok, id))

  def suspendCustomer(id: CustomerId, reasonRaw: String): Boolean < Async =
    withReason(reasonRaw, "Please enter a suspension reason.")(reason =>
      customerMutation(id)(tok => client.suspendCustomer(tok, id, reason))
    )

  def deactivateCustomer(id: CustomerId, reasonRaw: String): Boolean < Async =
    withReason(reasonRaw, "Please enter a deactivation reason.")(reason =>
      customerMutation(id)(tok => client.deactivateCustomer(tok, id, reason))
    )

  def changeCustomerTier(id: CustomerId, tier: CustomerTier): Boolean < Async =
    customerMutation(id)(tok => client.changeCustomerTier(tok, id, tier))

  def grantCustomerPaymentTerms(id: CustomerId, terms: PaymentTerms): Boolean < Async =
    customerMutation(id)(tok => client.grantCustomerPaymentTerms(tok, id, terms))

  def addCustomerNote(id: CustomerId, textRaw: String): Boolean < Async =
    withReason(textRaw, "Note text must not be empty.")(text =>
      customerMutation(id)(tok => client.addCustomerNote(tok, id, text))
    )

  def updateCustomerProfile(cmd: UpdateCustomerProfileCmd): Boolean < Async =
    customerMutation(cmd.id)(tok => client.updateCustomerProfile(tok, cmd))

  /** Opens a customer's detail in the Customers screen (e.g. from the dashboard approvals queue). */
  def openCustomer(id: CustomerId): Unit < Sync =
    selectCustomer(id).andThen(navigate(AdminRoute.Customers))

  // ── Staff & Store Settings Mutations ───────────────────────────────────────

  def createStaffMember(cmd: CreateStaffCmd): Unit < Async =
    for
      res <- withToken(tok => client.createStaffMember(tok, cmd))
      _ <- res match
             case Some(_) =>
               for
                 _   <- refreshStaffAndSettings
                 msg <- i18n.now("adm-toast-saved")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  def updateStaffRoles(id: EmployeeId, roles: Set[EmployeeRole]): Unit < Async =
    if roles.isEmpty then errorBanner.set(Some("A staff member must have at least one role."))
    else
      for
        res <- withToken(tok => client.updateStaffRoles(tok, id, roles))
        _ <- res match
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
      _ <- res match
             case Some(_) =>
               for
                 _   <- refreshStaffAndSettings
                 msg <- i18n.now("adm-toast-saved")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  def upsertPickupLocation(loc: ShopPickupLocation): Unit < Async =
    for
      res <- withToken(tok => client.upsertPickupLocation(tok, loc))
      _ <- res match
             case Some(_) =>
               for
                 _   <- refreshStaffAndSettings
                 _   <- onDataMutated()
                 msg <- i18n.now("adm-toast-saved")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  def deletePickupLocation(id: DeliveryOptionId): Unit < Async =
    for
      res <- withToken(tok => client.deletePickupLocation(tok, id))
      _ <- res match
             case Some(_) =>
               for
                 _   <- refreshStaffAndSettings
                 _   <- onDataMutated()
                 msg <- i18n.now("adm-toast-deleted")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  def upsertCourierOption(opt: CourierServiceOption): Unit < Async =
    for
      res <- withToken(tok => client.upsertCourierOption(tok, opt))
      _ <- res match
             case Some(_) =>
               for
                 _   <- refreshStaffAndSettings
                 _   <- onDataMutated()
                 msg <- i18n.now("adm-toast-saved")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  def deleteCourierOption(currency: Currency, id: DeliveryOptionId): Unit < Async =
    for
      res <- withToken(tok => client.deleteCourierOption(tok, currency, id))
      _ <- res match
             case Some(_) =>
               for
                 _   <- refreshStaffAndSettings
                 _   <- onDataMutated()
                 msg <- i18n.now("adm-toast-deleted")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

  def upsertBankAccount(currency: Currency, account: BankAccountConfig): Unit < Async =
    for
      res <- withToken(tok => client.upsertBankAccount(tok, currency, account))
      _ <- res match
             case Some(_) =>
               for
                 _   <- refreshStaffAndSettings
                 _   <- onDataMutated()
                 msg <- i18n.now("adm-toast-saved")
                 _   <- showToast(msg)
               yield ()
             case None => Kyo.unit
    yield ()

object BackofficeState:

  private final case class RouteKey(route: AdminRoute, token: Option[SessionToken], reload: Int) derives CanEqual
  private final case class OrderDetailKey(orderId: Option[OrderId], token: Option[SessionToken], routeReload: Int, detailReload: Int) derives CanEqual
  private final case class CustomerDetailKey(customerId: Option[CustomerId], token: Option[SessionToken], routeReload: Int, detailReload: Int) derives CanEqual

  def init(
      client: BackofficeClient,
      i18n: AppI18n,
      initialRoute: AdminRoute = AdminRoute.Dashboard,
      onRouteChange: AdminRoute => Unit < Sync = _ => Kyo.unit,
      onLanguagePersist: Language => Unit < Sync = _ => Kyo.unit,
      onDataMutated: () => Unit < Async = () => Kyo.unit,
      theme: Option[mpbuilder.ui.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise cleared and the login gate is shown. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: Option[SessionToken] => Unit < Sync = _ => Kyo.unit,
      /** Load the initial route's data for a resumed session in the background. The unified SPA passes `false` when it
        * boots into the storefront: staff data then loads on the first `navigate` into `#/admin` instead of firing
        * background requests during storefront boot.
        */
      loadRouteData: Boolean = true,
  )(using Frame): BackofficeState < (Async & Scope) =
    for
      themeCtl    <- theme.fold(mpbuilder.ui.theme.ThemeController.init())(t => Sync.defer(t))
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
      artPrevH    <- ArtworkComponents.PreviewModal.Handle.make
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
      busyRef     <- Signal.initRef(false)
      ordLoaded   <- Signal.initRef(false)
      priLoaded   <- Signal.initRef(false)
      custLoaded  <- Signal.initRef(false)
      stfLoaded   <- Signal.initRef(false)
      artLoading  <- Signal.initRef(false)
      custLoading <- Signal.initRef(false)
      routeRev    <- Signal.initRef(if loadRouteData then 1 else 0)
      inspOrdId   <- Signal.initRef[Option[OrderId]](None)
      ordDetRev   <- Signal.initRef(0)
      selCustId   <- Signal.initRef[Option[CustomerId]](None)
      custDetRev  <- Signal.initRef(0)
      loaders     <- Loaders.init
      state        = new BackofficeState(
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
                       themeCtl,
                       ordLoaded,
                       priLoaded,
                       custLoaded,
                       stfLoaded,
                       artLoading,
                       custLoading,
                       routeRev,
                       inspOrdId,
                       ordDetRev,
                       selCustId,
                       custDetRev,
                       loaders,
                     )
      // Route & detail data load in the background: the UI mounts immediately (showing skeletons) without waiting.
      _ <- state.startLoaders
    yield state

  private def resumeSession(client: BackofficeClient, saved: Option[SessionToken]): Option[StaffAuthResult] < Async =
    saved match
      case None => None
      case Some(token) =>
        Abort.run[BackofficeError](client.validateStaffSession(token)).map {
          case Result.Success(sa) => Some(sa)
          case _                  => None
        }
