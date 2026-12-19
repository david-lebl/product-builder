package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Signal, StrictSignal}
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.configurator.*
import mpbuilder.ui.files.*
import mpbuilder.ui.kit.components.ToastState
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.shared.components.{ArtworkComponents, PriceMatrixStatus, ProductionNoteEditor}
import mpbuilder.ui.shared.files.*

import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.control.NonFatal

enum AppRoute:
  case Catalog
  case ProductDetail(categoryId: CategoryId)
  case Builder(categoryId: Option[CategoryId] = None, presetId: Option[PresetId] = None)
  case Checkout(source: CheckoutSource)
  case Account

  /** A guest order, opened by the secret link from its e-mails (`#/order/<key>`). */
  case OrderLink(key: OrderAccessKey)

object AppRoute:
  def toHash(route: AppRoute): String = route match
    case Catalog                   => "#/catalog"
    case ProductDetail(catId)      => s"#/product/${catId.value}"
    case Builder(Some(c), Some(p)) => s"#/builder/${c.value}/${p.value}"
    case Builder(Some(c), None)    => s"#/builder/${c.value}"
    case Builder(None, _)          => "#/builder"
    case Checkout(_)               => "#/checkout"
    case Account                   => "#/account"
    case OrderLink(key)            => s"#/order/${key.value}"

  def fromHash(hash: String): Option[AppRoute] =
    val clean = hash.stripPrefix("#").stripPrefix("/")
    clean.split("/").toList.filter(_.nonEmpty) match
      case Nil | List("catalog")            => Some(Catalog)
      case List("product", catId)           => Some(ProductDetail(CategoryId.unsafe(catId)))
      case List("builder")                  => Some(Builder(None, None))
      case List("builder", catId)           => Some(Builder(Some(CategoryId.unsafe(catId)), None))
      case List("builder", catId, presetId) =>
        Some(Builder(Some(CategoryId.unsafe(catId)), Some(PresetId.unsafe(presetId))))
      case List("account")    => Some(Account)
      case List("order", key) => OrderAccessKey(key).toOption.map(OrderLink(_))
      case _                  => None

/** An order drop zone (order history or a guest order link): a new revision of an existing order artwork, or the
  * first artwork of an order line's component. Carries what claiming the upload needs.
  */
enum OrderArtworkSlot derives CanEqual:
  case Revision(order: OrderAccess, artworkId: ArtworkId, expectedTrim: Dimension2D, expectedPages: Option[Int])
  case Line(
      order: OrderAccess,
      lineIndex: Int,
      componentKey: ComponentKey,
      expectedTrim: Dimension2D,
      expectedPages: Option[Int]
  )

/** The guest order shown on an [[AppRoute.OrderLink]] page. */
enum LinkedOrder:
  case Loading
  case Loaded(key: OrderAccessKey, order: OrderView, artworks: List[ArtworkSubmissionView])

  /** The link's key opens no order. */
  case NotFound
  case Failed(message: String)

/** Reactive storefront coordinator holding navigation, currency, auth, cart, configurator & account state. */
final class StorefrontState(
    val client: StorefrontClient,
    /** Demo only: the generated OTP code, so the static showcase can display it (`None` against a real server). */
    val demoOtpCode: OtpChallengeId => Option[OtpCode],
    val catalogRef: VarRef[ProductCatalog],
    val listingsRef: VarRef[List[ShowcaseListing]],
    val i18n: AppI18n[Language],
    val route: VarRef[AppRoute],
    val currency: VarRef[Currency],
    /** The storefront session (guest until sign-in). Every shopper call sends its token. */
    val session: VarRef[ShopperSession],
    val cart: VarRef[Option[CartView]],
    val cartDrawerOpen: VarRef[Boolean],
    val authModalOpen: VarRef[Boolean],
    val mobileMenuOpen: VarRef[Boolean],
    val toast: ToastState,
    val configurator: ConfiguratorController,
    val presetQuotes: VarRef[Map[PresetId, QuoteStatus]],
    /** Quantity picked per preset in the product-detail quick start (absent = the preset's default quantity). */
    val presetQuantities: VarRef[Map[PresetId, Quantity]],
    /** Speed picked per preset in the product-detail price matrix (absent = Standard). */
    val presetSpeeds: VarRef[Map[PresetId, ManufacturingSpeed]],
    /** Quantity × Speed price matrices for presets of the currently viewed product detail page. */
    val presetMatrices: VarRef[Map[PresetId, PriceMatrixStatus]],
    val orders: VarRef[List[OrderView]],
    val orderArtworks: VarRef[Map[OrderId, List[mpbuilder.artwork.ArtworkSubmissionView]]],
    /** The guest order of the shown order link page. */
    val linkedOrder: VarRef[LinkedOrder],
    val paymentModal: VarRef[Option[(OrderView, PaymentInstructions)]],
    val artworkPreview: ArtworkComponents.PreviewModal.Handle,
    val cartError: VarRef[Option[String]],
    val checkoutSession: VarRef[Option[CheckoutSession]],
    /** Inline editor for cart / order line production instructions (one line edited at a time). */
    val noteEditor: ProductionNoteEditor.Handle,
    val onRouteChange: AppRoute => Unit,
    val onLanguagePersist: Language => Unit,
    /** Persists the session token (browser glue: `localStorage`) so a reload resumes the same session. */
    val onSessionPersist: SessionToken => Unit,
    val theme: mpbuilder.ui.kit.theme.ThemeController,
    /** Bumped to reload the catalog & listings (e.g. after a backoffice edit). */
    private val catalogReload: VarRef[Int],
    /** Bumped whenever a reloaded catalog is published, so the route's data re-prices against it. */
    private val catalogRevision: VarRef[Int],
    /** Bumped to reload the signed-in customer's orders (`0` = not requested yet) and the linked guest order. */
    private val ordersReload: VarRef[Int],
    /** Loads derived from this state (shared with the configurator); handlers never await the network. */
    val loaders: Loaders,
    /** Sends picked files to the storefront as staged uploads. */
    uploadTransport: UploadTransport,
    /** Download links of stored artwork files. */
    val blobLinks: BlobLinks,
    /** The configurator's artwork uploads (one component at a time). */
    val draftUploads: FileUploads[ComponentKey, DraftArtworkSlot],
    /** The order history's artwork uploads (one slot at a time). */
    val orderUploads: FileUploads[OrderArtworkSlot, OrderArtworkSlot]
)(using val ec: ExecutionContext):

  /** Waits until every load (route data, catalog, orders, configurator quotes) has caught up with the state. */
  def settled: Future[Unit] = loaders.settled

  /** The signed-in customer's session; `None` while browsing as a guest. */
  def authSession: StrictSignal[Option[ShopperSession]] = session.mapStrict(s => Option.when(s.isSignedIn)(s))

  def currentCustomer: StrictSignal[Option[CustomerView]] = session.mapStrict(_.customer)

  def sessionToken: SessionToken = session.get.token

  private def adoptSession(next: ShopperSession): Unit =
    session.set(next)
    onSessionPersist(next.token)

  def cartItemCountSignal: Signal[Int] =
    cart.map(_.map(_.lines.map(_.copies.value).sum).getOrElse(0))

  // ── Navigation ─────────────────────────────────────────────────────────────

  def navigate(next: AppRoute, syncHash: Boolean = true): Future[Unit] =
    next match
      case AppRoute.Checkout(source) =>
        val prev = route.get
        mobileMenuOpen.set(false)
        if prev != next then
          draftUploads.cancelAll
          orderUploads.cancelAll
        CheckoutSession.init(this, source).map { s =>
          checkoutSession.set(Some(s))
          route.set(next)
          if syncHash then onRouteChange(next)
        }
      case _ =>
        navigateSync(next, syncHash)
        Future.unit

  private def navigateSync(next: AppRoute, syncHash: Boolean = true): Unit =
    val prev = route.get
    mobileMenuOpen.set(false)
    // Leaving a page interrupts its running upload (nothing is claimed).
    if prev != next then
      draftUploads.cancelAll
      orderUploads.cancelAll
    next match
      // A product page opens on every preset's default quantity & speed, with no prices of the previous one.
      // Re-entering the route already shown (e.g. the browser's `hashchange` echo) keeps the current prices
      // because `route` does not change and `showProductDetail` will not re-run.
      case AppRoute.ProductDetail(_) if prev != next =>
        presetQuantities.set(Map.empty)
        presetSpeeds.set(Map.empty)
        presetQuotes.set(Map.empty)
        presetMatrices.set(Map.empty)
      case _ => ()
    // The route's data follows `route` in the background (see `startLoaders`): navigating never waits for it.
    route.set(next)
    if syncHash then onRouteChange(next)
    next match
      // Entering the builder starts a fresh product; re-entering the route already shown (the hash echo of
      // a navigation, or a cart line just loaded into it) keeps the draft.
      case AppRoute.Builder(Some(catId), presetOpt) if prev != next =>
        configurator.clearDraftArtworks
        presetOpt.fold(configurator.selectCategory(catId))(configurator.applyPreset(catId, _))
      case AppRoute.Account => refreshOrders
      case _                => ()

  def openCatalog: Unit = navigateSync(AppRoute.Catalog)

  def openProductDetail(categoryId: CategoryId): Unit =
    navigateSync(AppRoute.ProductDetail(categoryId))

  def openBuilder(categoryId: Option[CategoryId] = None, presetId: Option[PresetId] = None): Unit =
    navigateSync(AppRoute.Builder(categoryId, presetId))

  def openAccount: Unit =
    navigateSync(AppRoute.Account)

  // ── Language & Currency ────────────────────────────────────────────────────

  def setLanguage(lang: Language): Unit =
    i18n.setLanguage(lang)
    onLanguagePersist(lang)

  def setCurrency(cur: Currency): Unit =
    // The cart keeps its currency (carts are single-currency); new lines in another one are rejected
    if currency.get != cur then currency.set(cur)

  // ── Live Catalog & Preset Quotes (Product Detail View) ─────────────────────

  /** Reloads the catalog & listings in the background; the current route's data then re-prices. */
  def refreshCatalog: Unit =
    catalogReload.update(_ + 1)

  /** Starts the loads that follow this state for as long as the enclosing [[UiScope]] lives (the page, a test):
    *   - the catalog, whenever a reload is asked for;
    *   - the shown route's data, re-loaded when the route, currency, session, language or catalog changes — a change
    *     closes the previous value's [[UiScope]], superseding everything it still had in flight;
    *   - the signed-in customer's orders, on each `refreshOrders` and session change.
    */
  private def startLoaders(using UiScope): Unit =
    val routeKey =
      route
        .combineLatest(currency)
        .combineLatest(session.map(_.token))
        .combineLatest(i18n.language)
        .combineLatest(catalogRevision)
        .map { case ((((r, cur), tok), lang), rev) => StorefrontState.RouteDataKey(r, cur, tok, lang, rev) }
    val ordersKey = authSession.map(_.map(_.token)).combineLatest(ordersReload)
    val linkKey   = route
      .map {
        case AppRoute.OrderLink(key) => Some(key)
        case _                       => None
      }
      .combineLatest(session.map(_.token))
      .combineLatest(ordersReload)
    loaders.latest(catalogReload)(rev => (s: UiScope) ?=> if rev == 0 then Future.unit else loadCatalog(using s))
    loaders.observe(routeKey)(k => (s: UiScope) ?=> showRouteData(k)(using s))
    loaders.latest(ordersKey)(k => (s: UiScope) ?=> loadOrders(k)(using s))
    loaders.latest(linkKey) { pair => (s: UiScope) ?=>
      val ((key, token), _) = pair
      loadLinkedOrder(key, token)(using s)
    }
    // Claims run in the background: they carry the translations themselves (for their toasts).
    draftUploads.run(loaders, uploadTransport)(Future.successful(Right(sessionToken)))((job, id) =>
      claimDraftUpload(job, id)
    )
    orderUploads.run(loaders, uploadTransport)(Future.successful(Right(sessionToken)))((job, id) =>
      claimOrderUpload(job, id)
    )

  /** The configurator drop zone of component `key`. */
  def draftArtworkZone(key: ComponentKey): UploadZone =
    draftUploads.zone(DraftArtworkSlot(key, None))

  /** Uploads a Visual Editor design's proof as component `key`'s artwork (in the background, like a dropped file). */
  def attachDesignArtwork(key: ComponentKey, design: DesignArtwork): Unit =
    draftUploads.pick(DraftArtworkSlot(key, Some(design)), design.proofFile)

  private def claimDraftUpload(
      job: UploadJob[DraftArtworkSlot],
      upload: mpbuilder.artwork.UploadId
  ): Future[Either[UploadIssue, Unit]] =
    configurator
      .claimDraftArtwork(job.target, job.file, upload)
      .map { res =>
        res.foreach { _ =>
          val msg = i18n.now(
            if job.target.design.isDefined then "cfg-design-attached-toast" else "cfg-artwork-uploaded-toast"
          )
          showToast(msg)
        }
        res
      }

  /** Claims an order upload — for a guest order link from any session, for an own order once signed in. */
  private def claimOrderUpload(
      job: UploadJob[OrderArtworkSlot],
      upload: mpbuilder.artwork.UploadId
  ): Future[Either[UploadIssue, Unit]] =
    val token = sessionToken
    val resF: Future[Either[UploadIssue, String]] = job.target match
      case OrderArtworkSlot.Revision(order, artworkId, trim, pages) =>
        val payload = ArtworkComponents.toUploadPayload(job.file, upload, trim, pages)
        client
          .reuploadOrderArtwork(token, order, artworkId, payload)
          .map(_.left.map(UploadIssue.fromStorefront).map(_ => "account-artwork-reuploaded"))
          .recover { case NonFatal(_) => Left(UploadIssue.Failed) }
      case OrderArtworkSlot.Line(order, lineIndex, key, trim, pages) =>
        val payload = ArtworkComponents.toUploadPayload(job.file, upload, trim, pages)
        client
          .uploadOrderLineArtwork(token, order, lineIndex, key, payload)
          .map(_.left.map(UploadIssue.fromStorefront).map(_ => "account-artwork-uploaded"))
          .recover { case NonFatal(_) => Left(UploadIssue.Failed) }
    resF.map {
      case Left(err)       => Left(err)
      case Right(toastKey) =>
        refreshOrders
        showToast(i18n.now(toastKey))
        Right(())
    }

  private def loadCatalog(using scope: UiScope): Future[Unit] =
    val catF  = client.getCatalog
    val listF = client.listShowcaseListings
    for
      cat  <- catF
      list <- listF
    yield
      if !scope.isClosed then
        catalogRef.set(cat)
        listingsRef.set(list.sortBy(_.sortOrder))
        configurator.updateCatalog(cat)
        catalogRevision.update(_ + 1)

  private def showRouteData(key: StorefrontState.RouteDataKey)(using UiScope): Unit =
    key.route match
      case AppRoute.ProductDetail(catId) => showProductDetail(catId, key)
      case _                             => ()

  /** Prices the product's presets — each one again whenever its quick-start quantity / speed changes — and, once
    * every preset has a first quote, their (heavier, below-the-fold) price matrices. All of it lives in the route
    * value's [[UiScope]], so leaving the page or changing the currency stops it.
    */
  private def showProductDetail(categoryId: CategoryId, key: StorefrontState.RouteDataKey)(using
      routeScope: UiScope
  ): Unit =
    val catalog = catalogRef.get
    catalog.categories.get(categoryId).filter(_.enabled) match
      case None =>
        presetQuotes.set(Map.empty)
        presetMatrices.set(Map.empty)
      case Some(cat) =>
        val available = cat.presets.filter(ConfiguratorController.isPresetAvailable(_, catalog))
        presetQuotes.set(available.map(p => p.id -> QuoteStatus.Loading).toMap)
        presetMatrices.set(available.map(p => p.id -> PriceMatrixStatus.Loading).toMap)
        val meter = new StorefrontState.AsyncSemaphore(StorefrontState.PresetLoadConcurrency)
        // Completed once every preset has its first quote: then the price matrices load.
        var pending = available.size
        val quoted  = Promise[Unit]()
        if available.isEmpty then { val _ = quoted.trySuccess(()) }
        routeScope.onClose { val _ = quoted.trySuccess(()) }
        available.foreach { preset =>
          var counted = false
          loaders.latest(presetSelection(preset.id)) { sel => (presetScope: UiScope) ?=>
            val (qty, speed) = sel
            presetQuotes.update(_.updated(preset.id, QuoteStatus.Loading))
            meter.withPermit(presetScope)(quotePreset(cat.id, preset, qty, speed, key)).map {
              case Some(status) if !presetScope.isClosed =>
                presetQuotes.update(_.updated(preset.id, status))
                if !counted then
                  counted = true
                  pending -= 1
                  if pending == 0 then { val _ = quoted.trySuccess(()) }
              case _ => ()
            }
          }
        }
        loaders.fork {
          quoted.future.flatMap { _ =>
            if routeScope.isClosed then Future.unit
            else
              val matrixMeter = new StorefrontState.AsyncSemaphore(StorefrontState.PresetLoadConcurrency)
              Future
                .traverse(available) { preset =>
                  matrixMeter.withPermit(routeScope)(quotePresetMatrix(cat, preset, key)).map {
                    case Some(status) if !routeScope.isClosed =>
                      presetMatrices.update(_.updated(preset.id, status))
                    case _ => ()
                  }
                }
                .map(_ => ())
          }
        }

  /** A preset's quick-start (quantity, speed): absent quantity = the preset's default, absent speed = Standard. */
  private def presetSelection(presetId: PresetId): Signal[(Option[Quantity], ManufacturingSpeed)] =
    presetQuantities
      .combineLatest(presetSpeeds)
      .mapDistinct((qtys, speeds) => (qtys.get(presetId), speeds.getOrElse(presetId, ManufacturingSpeed.Standard)))

  /** Sets the quick-start quantity of one preset and re-prices only that preset. */
  def setPresetQuantity(categoryId: CategoryId, presetId: PresetId, qty: Quantity): Unit =
    val speed = presetSpeeds.get.getOrElse(presetId, ManufacturingSpeed.Standard)
    setPresetQuantityAndSpeed(categoryId, presetId, qty, speed)

  /** Sets both quantity and production speed for a preset and re-prices only that preset. */
  def setPresetQuantityAndSpeed(
      categoryId: CategoryId,
      presetId: PresetId,
      qty: Quantity,
      speed: ManufacturingSpeed
  ): Unit =
    // Only the selection changes here: that preset's loader re-prices it (superseding a quote still in flight).
    findAvailablePreset(categoryId, presetId).foreach { _ =>
      presetQuantities.update(_.updated(presetId, qty))
      presetSpeeds.update(_.updated(presetId, speed))
    }

  private def quotePresetMatrix(
      cat: ProductCategory,
      preset: CategoryPreset,
      key: StorefrontState.RouteDataKey
  ): Future[PriceMatrixStatus] =
    val cmd   = configurator.buildConfigureCmd(ConfiguratorController.draftFromPreset(cat, preset))
    val tiers = PriceMatrixTiers.forAnchor(preset.defaultSpecs.quantity.value)
    client
      .quotePriceMatrix(cmd, tiers, key.currency, Some(key.sessionToken), promoCode = None)
      .recover { case NonFatal(ex) => Left(StorefrontState.runtimeFailure("preset-matrix", ex)) }
      .map(res => ConfiguratorController.matrixStatusOf(res, "preset-matrix"))

  private def quotePreset(
      categoryId: CategoryId,
      preset: CategoryPreset,
      qty: Option[Quantity],
      speed: ManufacturingSpeed,
      key: StorefrontState.RouteDataKey
  ): Future[QuoteStatus] =
    client
      .pricePreset(
        categoryId = categoryId,
        presetId = preset.id,
        currency = key.currency,
        speed = speed,
        specsOverride =
          qty.filter(_ != preset.defaultSpecs.quantity).map(q => preset.defaultSpecs.copy(quantity = q)),
        sessionToken = Some(key.sessionToken),
        lang = key.language
      )
      .recover { case NonFatal(ex) => Left(StorefrontState.runtimeFailure("preset-quote", ex)) }
      .map(status => ConfiguratorController.quoteStatusOf(status, "preset-quote"))

  private def findAvailablePreset(
      categoryId: CategoryId,
      presetId: PresetId
  ): Option[(ProductCategory, CategoryPreset)] =
    val catalog = catalogRef.get
    catalog.categories
      .get(categoryId)
      .filter(_.enabled)
      .flatMap(cat =>
        cat.presets.find(p => p.id == presetId && ConfiguratorController.isPresetAvailable(p, catalog)).map(cat -> _)
      )

  /** Preset draft with the quick-start quantity and speed applied (the backend re-prices it on add / checkout). */
  private def presetDraft(categoryId: CategoryId, presetId: PresetId): Option[DraftConfig] =
    val qtys   = presetQuantities.get
    val speeds = presetSpeeds.get
    findAvailablePreset(categoryId, presetId).map { (cat, preset) =>
      val d0 = ConfiguratorController.draftFromPreset(cat, preset)
      val d1 = qtys.get(presetId).fold(d0)(q => d0.copy(specs = d0.specs.copy(quantity = q)))
      speeds.get(presetId).fold(d1)(s => d1.copy(speed = s))
    }

  // ── Auth & Account ─────────────────────────────────────────────────────────

  def completeAuth(result: SignedIn): Future[Unit] =
    adoptSession(result.session)
    refreshCart.map { _ => // a guest cart merges into the customer's on sign-in
      authModalOpen.set(false)
      // The configurator, the route's data and the orders follow the new session by themselves.
      refreshCheckout(_.applyAccountPrefill(this))
      val name = result.session.displayName
      val msg  = result.droppedCartLines match
        case Nil     => i18n.now("auth-welcome-toast", Map("name" -> name))
        case dropped => i18n.now("auth-welcome-dropped-toast", Map("name" -> name, "count" -> dropped.size.toString))
      showToast(msg)
    }

  def signOut: Future[Unit] =
    client.logout(sessionToken).map { guest =>
      adoptSession(guest)
      cart.set(None)
      orders.set(Nil)
      orderArtworks.set(Map.empty)
      paymentModal.set(None)
      refreshCheckout(_.refreshPreview(this))
      showToast(i18n.now("auth-signed-out-toast"))
    }

  /** Refreshes the open checkout (after the session changed) without awaiting it. A late result only touches that
    * checkout session, which a new checkout replaces.
    */
  private def refreshCheckout(f: CheckoutSession => Future[Unit]): Unit =
    route.get match
      case AppRoute.Checkout(_) => checkoutSession.get.foreach(open => loaders.spawn(f(open)))
      case _                    => ()

  /** Reloads the signed-in customer's orders (and their artworks) in the background. */
  def refreshOrders: Unit =
    ordersReload.update(_ + 1)

  private def loadOrders(key: (Option[SessionToken], Int))(using scope: UiScope): Future[Unit] =
    key match
      case (None, _) =>
        orders.set(Nil)
        orderArtworks.set(Map.empty)
        Future.unit
      case (_, 0) => Future.unit // not asked for yet
      case (Some(token), _) =>
        client
          .listMyOrders(token)
          .flatMap {
            case Right(list) if !scope.isClosed =>
              orders.set(list)
              val meter = new StorefrontState.AsyncSemaphore(StorefrontState.PresetLoadConcurrency)
              Future
                .traverse(list) { ord =>
                  meter
                    .withPermit(scope)(
                      client
                        .listOrderArtworks(token, OrderAccess.Mine(ord.id))
                        .map(_.getOrElse(Nil))
                        .recover { case NonFatal(_) => Nil }
                    )
                    .map(artsOpt => ord.id -> artsOpt.getOrElse(Nil))
                }
                .map { artPairs =>
                  if !scope.isClosed then orderArtworks.set(artPairs.toMap)
                }
            case Left(_) if !scope.isClosed =>
              orders.set(Nil)
              orderArtworks.set(Map.empty)
              Future.unit
            case _ => Future.unit
          }
          .recover { case NonFatal(_) =>
            if !scope.isClosed then
              orders.set(Nil)
              orderArtworks.set(Map.empty)
          }

  /** Loads the guest order a link opens (with its artworks). A reload keeps the shown order until it is replaced. */
  private def loadLinkedOrder(key: Option[OrderAccessKey], token: SessionToken)(using scope: UiScope): Future[Unit] =
    key match
      case None =>
        linkedOrder.set(LinkedOrder.Loading)
        Future.unit
      case Some(k) =>
        val access = OrderAccess.Link(k)
        client
          .getOrder(token, access)
          .flatMap {
            case Left(err)    => Future.successful(Left(err))
            case Right(order) =>
              if scope.isClosed then Future.successful(Right(None))
              else
                client
                  .listOrderArtworks(token, access)
                  .map(_.map(arts => Some(LinkedOrder.Loaded(k, order, arts))))
          }
          .map {
            case _ if scope.isClosed                                              => ()
            case Right(Some(view))                                                => linkedOrder.set(view)
            case Right(None)                                                      => ()
            case Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)) =>
              linkedOrder.set(LinkedOrder.NotFound)
            case Left(err) => linkedOrder.set(LinkedOrder.Failed(err.message))
          }
          .recover { case NonFatal(e) =>
            if !scope.isClosed then linkedOrder.set(LinkedOrder.Failed(Option(e.getMessage).getOrElse(e.toString)))
          }

  /** Replaces `updated` wherever it is shown (order history, the linked guest order). */
  private def showUpdatedOrder(updated: OrderView): Unit =
    orders.update(_.map(o => if o.id == updated.id then updated else o))
    linkedOrder.update {
      case LinkedOrder.Loaded(k, o, arts) if o.id == updated.id => LinkedOrder.Loaded(k, updated, arts)
      case other                                                => other
    }

  /** Links the guest order of `key` to the signed-in customer's account, opens their account (with the order
    * now in their history) and announces the link.
    */
  def linkGuestOrderToAccount(key: OrderAccessKey): Future[Unit] =
    client.linkGuestOrderToAccount(sessionToken, key).map {
      case Right(linked) =>
        paymentModal.set(None)
        openAccount
        showToast(i18n.now("order-link-linked-toast", Map("number" -> linked.orderNumber.value)))
      case Left(err) => showToast(err.message)
    }

  def updateMyAddresses(
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): Future[Unit] =
    authSession.current match
      case None       => Future.unit
      case Some(sess) =>
        client
          .updateMyAddresses(sess.token, billingAddress, shippingAddresses, defaultShippingIndex)
          .map {
            case Right(updated) =>
              session.update(_.copy(customer = Some(updated)))
              showToast(i18n.now("account-addresses-saved"))
            case Left(err) => showToast(err.message)
          }

  def openPaymentInstructions(order: OrderView, access: OrderAccess): Future[Unit] =
    client.getOrderPaymentInstructions(sessionToken, access).map {
      case Right(instr) => paymentModal.set(Some((order, instr)))
      case Left(err)    => showToast(err.message)
    }

  def closePaymentInstructions: Unit =
    paymentModal.set(None)

  def notifyLinkCopied(url: String): Unit =
    showToast(i18n.now("cfg-artwork-link-copied"))

  // ── Shopping Cart ──────────────────────────────────────────────────────────

  /** Loads the session's cart (`None` until something is added). A failed load keeps the cart shown and reports. */
  def refreshCart: Future[Unit] =
    cartOp(t => client.getCart(t)).map(_ => ())

  /** Runs a cart operation for the session; stores the resulting cart (`None` = no cart) or the error. Returns whether
    * it succeeded.
    */
  private def cartOp(op: SessionToken => Future[Either[StorefrontError, Option[CartView]]]): Future[Boolean] =
    op(sessionToken).map {
      case Right(updated) =>
        cart.set(updated)
        cartError.set(None)
        true
      case Left(err) =>
        cartError.set(Some(err.message))
        false
    }

  /** The configurator's main action: saves an edited cart line, otherwise adds the draft as a new line. */
  def addDraftToCart(d: DraftConfig): Future[Boolean] =
    configurator.lineMode.get match
      case Some(CartLineMode.Edit(lineId, returnTo)) => saveEditedCartLine(d, lineId, returnTo)
      case _                                         => addNewCartLine(d)

  /** Re-opens a cart line in the configurator to change it (`returnTo`: where saving leads). */
  def editCartLine(lineId: OrderLineId, returnTo: CartLineReturn = CartLineReturn.CartDrawer): Future[Unit] =
    openCartLine(lineId, CartLineMode.Edit(lineId, returnTo))

  /** Opens a copy of a cart line in the configurator, to add a slight alternative of it as a new line. */
  def copyCartLine(lineId: OrderLineId): Future[Unit] =
    openCartLine(lineId, CartLineMode.Copy(lineId))

  private def openCartLine(lineId: OrderLineId, mode: CartLineMode): Future[Unit] =
    client.getCartLineConfiguration(sessionToken, lineId).map {
      case Right(cfg) =>
        cartDrawerOpen.set(false)
        navigateSync(AppRoute.Builder(Some(cfg.cmd.categoryId)))
        configurator.loadCartLine(cfg, mode)
      case Left(err) => showToast(err.message)
    }

  private def saveEditedCartLine(d: DraftConfig, lineId: OrderLineId, returnTo: CartLineReturn): Future[Boolean] =
    cartError.set(None)
    val cmd  = configurator.buildConfigureCmd(d)
    val cur  = currency.get
    val tok  = sessionToken
    val note = configurator.currentProductionNote
    client
      .updateCartLineConfiguration(
        tok,
        lineId,
        cmd,
        cur,
        d.speed,
        d.artworks.view.mapValues(_.id).toMap,
        note
      )
      .flatMap {
        case Right(updated) =>
          cart.set(Some(updated))
          configurator.clearDraftArtworks
          showToast(i18n.now("cart-line-updated-toast"))
          returnTo match
            case CartLineReturn.CartDrawer =>
              cartDrawerOpen.set(true)
              Future.successful(true)
            case CartLineReturn.Checkout =>
              returnToCartCheckout.map(_ => true)
        case Left(err) =>
          showToast(err.message)
          Future.successful(false)
      }

  /** Back to the cart checkout the shopper left to edit a line, keeping what they already filled in. */
  private def returnToCartCheckout: Future[Unit] =
    val target = AppRoute.Checkout(CheckoutSource.FromCart)
    checkoutSession.get match
      case Some(open) if open.source == CheckoutSource.FromCart =>
        route.set(target)
        onRouteChange(target)
        open.refreshPreview(this)
      case _ => navigate(target)

  /** Adds `d` as a new cart line (opening the cart drawer); returns whether it succeeded. `fromConfigurator` is false
    * for a preset added straight from a product page, which must leave the configurator's draft alone.
    */
  private def addNewCartLine(d: DraftConfig, fromConfigurator: Boolean = true): Future[Boolean] =
    cartError.set(None)
    val cmd    = configurator.buildConfigureCmd(d)
    val cur    = currency.get
    val tok    = sessionToken
    val artIds = d.artworks.view.mapValues(_.id).toMap
    val note   = if fromConfigurator then configurator.currentProductionNote else None
    client
      .addConfiguredProductToCart(tok, cmd, cur, d.speed, Quantity.one, artIds, note)
      .map {
        case Right(updated) =>
          cart.set(Some(updated))
          if fromConfigurator then configurator.clearDraftArtworks
          cartDrawerOpen.set(true)
          showToast(i18n.now("cfg-added-toast"))
          true
        case Left(err) =>
          showToast(err.message)
          false
      }

  def addPresetToCart(categoryId: CategoryId, presetId: PresetId): Future[Unit] =
    presetDraft(categoryId, presetId) match
      case None        => Future.unit
      case Some(draft) => addNewCartLine(draft, fromConfigurator = false).map(_ => ())

  /** Starts a "buy now" checkout. Sends only the configuration; the backend re-prices it on every checkout call. */
  def startQuickOrder(d: DraftConfig): Future[Unit] =
    val cmd  = configurator.buildConfigureCmd(d)
    val cur  = currency.get
    val note = configurator.currentProductionNote
    val item = QuickOrderItem(
      cmd = cmd,
      currency = cur,
      speed = d.speed,
      copies = Quantity.one,
      artworkIds = d.artworks.view.mapValues(_.id).toMap,
      productionNote = note
    )
    configurator.clearDraftArtworks
    navigate(AppRoute.Checkout(CheckoutSource.QuickSingleLine(item)))

  def startPresetQuickOrder(categoryId: CategoryId, presetId: PresetId): Future[Unit] =
    presetDraft(categoryId, presetId) match
      case None        => Future.unit
      case Some(draft) => startQuickOrder(draft)

  def startCartCheckout: Future[Unit] =
    cart.get match
      case Some(c) if c.lines.nonEmpty =>
        cartDrawerOpen.set(false)
        navigate(AppRoute.Checkout(CheckoutSource.FromCart))
      case _ => Future.unit

  def updateCartLineCopies(lineId: OrderLineId, copies: Int): Future[Unit] =
    if copies < 1 then removeCartLine(lineId)
    else cartOp(t => client.updateCartLineCopies(t, lineId, Quantity.unsafe(copies)).map(_.map(Some(_)))).map(_ => ())

  /** Saves an order line's production instructions (allowed until the order is accepted). */
  def updateOrderLineProductionNote(access: OrderAccess, lineId: OrderLineId, note: Option[String]): Future[Boolean] =
    client.updateOrderLineProductionNote(sessionToken, access, lineId, note).map {
      case Right(updated) =>
        showUpdatedOrder(updated)
        showToast(i18n.now("note-production-saved"))
        true
      case Left(err) =>
        showToast(err.message)
        false
    }

  def removeCartLine(lineId: OrderLineId): Future[Unit] =
    cartOp(t => client.removeCartLine(t, lineId)).map { ok =>
      if ok then configurator.onCartLineRemoved(lineId)
    }

  def clearCart: Future[Unit] =
    val lines = cart.get.toList.flatMap(_.lines.map(_.lineId))
    cartOp(t => client.clearCart(t).map(_.map(_ => None))).map { ok =>
      if ok then lines.foreach(configurator.onCartLineRemoved)
    }

  def applyCartPromo(code: String): Future[Unit] =
    val trimmed = code.trim
    if trimmed.isEmpty then Future.unit
    else cartOp(t => client.applyCartPromo(t, trimmed).map(_.map(Some(_)))).map(_ => ())

  def removeCartPromo: Future[Unit] =
    cartOp(t => client.removeCartPromo(t)).map(_ => ())

  def onOrderPlaced(source: CheckoutSource): Unit =
    source match
      case CheckoutSource.FromCart => cart.set(None)
      case _                       => ()
    refreshOrders

  def showToast(msg: String): Unit =
    toast.show(msg)

  def dismissToast: Unit =
    toast.dismiss

object StorefrontState:

  /** How many product-detail quote / matrix (and order-artwork) requests run at once. */
  val PresetLoadConcurrency: Int = 4

  /** Everything the shown route's data depends on; a change reloads it. */
  final case class RouteDataKey(
      route: AppRoute,
      currency: Currency,
      sessionToken: SessionToken,
      language: Language,
      catalogRevision: Int
  )

  private def runtimeFailure(ruleId: String, ex: Throwable): StorefrontError =
    StorefrontError.CatalogFailure(
      CatalogError.RuleViolation(
        RuleId.unsafe(ruleId),
        LocalizedString(Option(ex.getMessage).getOrElse("Unexpected error"))
      )
    )

  /** Single-threaded async permit pool for bounding concurrent browser requests. */
  private final class AsyncSemaphore(maxPermits: Int):
    private var available = maxPermits
    private val waiters   = scala.collection.mutable.Queue.empty[Promise[Unit]]

    private def acquire(): Future[Unit] =
      if available > 0 then
        available -= 1
        Future.unit
      else
        val p = Promise[Unit]()
        waiters.enqueue(p)
        p.future

    private def release(): Unit =
      if waiters.nonEmpty then
        val next = waiters.dequeue()
        val _    = next.trySuccess(())
      else available += 1

    def withPermit[A](scope: UiScope)(f: => Future[A])(using ExecutionContext): Future[Option[A]] =
      if scope.isClosed then Future.successful(None)
      else
        acquire().flatMap { _ =>
          if scope.isClosed then
            release()
            Future.successful(None)
          else f.map(Some(_)).andThen { case _ => release() }
        }

  def init(
      client: StorefrontClient,
      i18n: AppI18n[Language],
      initialCurrency: Currency = Currency.CZK,
      initialRoute: AppRoute = AppRoute.Catalog,
      onRouteChange: AppRoute => Unit = _ => (),
      onLanguagePersist: Language => Unit = _ => (),
      theme: Option[mpbuilder.ui.kit.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise a new guest session starts. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: SessionToken => Unit = _ => (),
      demoOtpCode: OtpChallengeId => Option[OtpCode] = _ => None
  )(
      /** Sends picked files to `client` (in-process for the static demo, HTTP against the API server). */
      uploads: UploadTransport,
      blobLinks: BlobLinks
  )(using UiScope, ExecutionContext): Future[StorefrontState] =
    val themeCtl = theme.getOrElse(mpbuilder.ui.kit.theme.ThemeController.make())
    // Independent boot round-trips run concurrently (catalog ∥ listings ∥ session → cart), so the first paint
    // waits for the slowest one rather than their sum.
    val catalogF  = client.getCatalog
    val listingsF = client.listShowcaseListings
    val sessionF  = resumeSessionWithCart(client, savedSession)
    for
      catalog              <- catalogF
      listings             <- listingsF
      (resumed, savedCart) <- sessionF
      catalogRef   = VarRef(catalog)
      listingsRef  = VarRef(listings.sortBy(_.sortOrder))
      routeRef     = VarRef[AppRoute](initialRoute)
      curRef       = VarRef[Currency](initialCurrency)
      _            = onSessionPersist(resumed.token)
      sessionRef   = VarRef(resumed)
      cartRef      = VarRef[Option[CartView]](savedCart)
      drawerRef    = VarRef(false)
      authModal    = VarRef(false)
      mobileMenu   = VarRef(false)
      toastRef     = ToastState.init()
      presetsRef   = VarRef(Map.empty[PresetId, QuoteStatus])
      presetQtyRef = VarRef(Map.empty[PresetId, Quantity])
      presetSpdRef = VarRef(Map.empty[PresetId, ManufacturingSpeed])
      presetMatRef = VarRef(Map.empty[PresetId, PriceMatrixStatus])
      ordersRef    = VarRef(List.empty[OrderView])
      artRef       = VarRef(Map.empty[OrderId, List[mpbuilder.artwork.ArtworkSubmissionView]])
      linkedRef    = VarRef[LinkedOrder](LinkedOrder.Loading)
      payModalRef  = VarRef[Option[(OrderView, PaymentInstructions)]](None)
      artPrevH     = ArtworkComponents.PreviewModal.Handle.make(blobLinks)
      draftUps     = FileUploads.make[ComponentKey, DraftArtworkSlot](_.key)
      orderUps     = FileUploads.make[OrderArtworkSlot, OrderArtworkSlot](identity)
      cartErrRef   = VarRef[Option[String]](None)
      checkoutRef  = VarRef[Option[CheckoutSession]](None)
      noteEdH      = ProductionNoteEditor.Handle.make
      loaders      = Loaders.make()
      catReload    = VarRef(0)
      catRev       = VarRef(0)
      ordReload    = VarRef(if initialRoute == AppRoute.Account then 1 else 0)
      initCatOpt = initialRoute match
        case AppRoute.Builder(c, _)    => c
        case AppRoute.ProductDetail(c) => Some(c)
        case _                         => None
      initPreset = initialRoute match
        case AppRoute.Builder(_, p) => p
        case _                      => None
      ctrl = ConfiguratorController.init(
        client = client,
        catalog = catalog,
        i18n = i18n,
        currency = curRef,
        sessionToken = sessionRef.mapStrict(s => Option(s.token)),
        initialCategoryId = initCatOpt,
        initialPresetId = initPreset,
        loaders = Some(loaders)
      )
      state = new StorefrontState(
        client,
        demoOtpCode,
        catalogRef,
        listingsRef,
        i18n,
        routeRef,
        curRef,
        sessionRef,
        cartRef,
        drawerRef,
        authModal,
        mobileMenu,
        toastRef,
        ctrl,
        presetsRef,
        presetQtyRef,
        presetSpdRef,
        presetMatRef,
        ordersRef,
        artRef,
        linkedRef,
        payModalRef,
        artPrevH,
        cartErrRef,
        checkoutRef,
        noteEdH,
        onRouteChange,
        onLanguagePersist,
        onSessionPersist,
        themeCtl,
        catReload,
        catRev,
        ordReload,
        loaders,
        uploads,
        blobLinks,
        draftUps,
        orderUps
      )
      _ <- initialRoute match
        case AppRoute.Checkout(source) => CheckoutSession.init(state, source).map(s => checkoutRef.set(Some(s)))
        case _                         => Future.unit
    yield
      // Route data, orders & quotes load in the background: the UI mounts (showing loading states) without them.
      state.startLoaders
      state

  /** Resumes (or starts) the shopper session and loads its cart. A freshly started session has an empty cart, so
    * the cart round-trip only happens when a saved session was actually resumed.
    */
  private def resumeSessionWithCart(
      client: StorefrontClient,
      saved: Option[SessionToken]
  )(using ExecutionContext): Future[(ShopperSession, Option[CartView])] =
    resumeOrStartSession(client, saved).flatMap { session =>
      if saved.contains(session.token) then
        client
          .getCart(session.token)
          .map(r => (session, r.toOption.flatten))
          .recover { case NonFatal(_) => (session, None) }
      else Future.successful((session, None))
    }

  private def resumeOrStartSession(client: StorefrontClient, saved: Option[SessionToken])(using
      ExecutionContext
  ): Future[ShopperSession] =
    saved match
      case None        => client.startSession
      case Some(token) =>
        client
          .currentSession(token)
          .flatMap {
            case Right(session) => Future.successful(session)
            case Left(_)        => client.startSession
          }
          .recoverWith { case NonFatal(_) => client.startSession }
