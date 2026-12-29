package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{Signal, StrictSignal}
import zio.*
import mpbuilder.ui.kit.dsl.{combineLatest, mapDistinct}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.{ButtonTone, ConfirmDialog, ToastState, Tone}
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.shared.components.{ArtworkComponents, PriceMatrixStatus, ProductionNoteEditor}
import mpbuilder.ui.files.*
import mpbuilder.ui.shared.files.*
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.storefront.assistant.{AssistantController, AssistantProposal, AssistantSetup}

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
    val client: StorefrontFacade,
    /** Demo only: the generated OTP code, so the static showcase can display it (`None` against a real server). */
    val demoOtpCode: OtpChallengeId => UIO[Option[OtpCode]],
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
    val onRouteChange: AppRoute => UIO[Unit],
    val onLanguagePersist: Language => UIO[Unit],
    /** Persists the session token (browser glue: `localStorage`) so a reload resumes the same session. */
    val onSessionPersist: SessionToken => UIO[Unit],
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
    val orderUploads: FileUploads[OrderArtworkSlot, OrderArtworkSlot],
    /** The assistant chat (catalog, product & builder pages); `None` when the page has no assistant (production in Phase 1). */
    val assistant: Option[AssistantController]
):

  /** What the catalog page shows: the text searched for and the chosen product group (`None` = all). */
  val catalogSearch: VarRef[String]              = VarRef("")
  val catalogGroup: VarRef[Option[CatalogGroup]] = VarRef(None)

  /** Waits until every load (route data, catalog, orders, configurator quotes) has caught up with the state. */
  def settled: UIO[Unit] = loaders.settled

  /** The signed-in customer's session; `None` while browsing as a guest. */
  def authSession: StrictSignal[Option[ShopperSession]] = session.mapStrict(s => Option.when(s.isSignedIn)(s))

  def currentCustomer: StrictSignal[Option[CustomerView]] = session.mapStrict(_.customer)

  def sessionToken: UIO[SessionToken] = session.get.map(_.token)

  private def adoptSession(next: ShopperSession): UIO[Unit] =
    session.set(next) *> onSessionPersist(next.token)

  def cartItemCountSignal: Signal[Int] =
    cart.map(_.map(_.lines.map(_.copies.value).sum).getOrElse(0))

  // ── Navigation ─────────────────────────────────────────────────────────────

  def navigate(next: AppRoute, syncHash: Boolean = true): UIO[Unit] =
    for
      prev <- route.get
      _    <- mobileMenuOpen.set(false)
      // Leaving a page interrupts its running upload (nothing is claimed).
      _ <- if prev != next then draftUploads.cancelAll *> orderUploads.cancelAll else ZIO.unit
      _ <- next match
        case AppRoute.Checkout(source) =>
          CheckoutSession.init(this, source).flatMap(s => checkoutSession.set(Some(s)))
        // A product page opens on every preset's default quantity & speed, with no prices of the previous one.
        // Re-entering the route already shown (e.g. the browser's `hashchange` echo) keeps the current prices
        // because `route` does not change and `showProductDetail` will not re-run.
        case AppRoute.ProductDetail(_) if prev != next =>
          ((presetQuantities
            .set(Map.empty) *> presetSpeeds.set(Map.empty)) *> presetQuotes.set(Map.empty)) *> presetMatrices.set(
            Map.empty
          )
        case _ => ZIO.unit
      // The route's data follows `route` in the background (see `startLoaders`): navigating never waits for it.
      _ <- route.set(next)
      _ <- if syncHash then onRouteChange(next) else ZIO.unit
      _ <- next match
        // Entering the builder starts a fresh product; re-entering the route already shown (the hash echo of
        // a navigation, or a cart line just loaded into it) keeps the draft.
        case AppRoute.Builder(Some(catId), presetOpt) if prev != next =>
          configurator.clearDraftArtworks *> presetOpt.fold(configurator.selectCategory(catId))(
            configurator.applyPreset(catId, _)
          )
        case AppRoute.Account => refreshOrders
        case _                => ZIO.unit
    yield ()

  def openCatalog: UIO[Unit] = navigate(AppRoute.Catalog)

  /** The catalog with all products of `group`: an earlier search must not hide some of them. */
  def openCatalogGroup(group: CatalogGroup): UIO[Unit] =
    catalogSearch.set("") *> catalogGroup.set(Some(group)) *> openCatalog

  def openProductDetail(categoryId: CategoryId): UIO[Unit] =
    navigate(AppRoute.ProductDetail(categoryId))

  def openBuilder(categoryId: Option[CategoryId] = None, presetId: Option[PresetId] = None): UIO[Unit] =
    navigate(AppRoute.Builder(categoryId, presetId))

  def openAccount: UIO[Unit] =
    navigate(AppRoute.Account)

  // ── Language & Currency ────────────────────────────────────────────────────

  def setLanguage(lang: Language): UIO[Unit] =
    for
      _ <- i18n.setLanguage(lang)
      _ <- onLanguagePersist(lang)
    yield ()

  def setCurrency(cur: Currency): UIO[Unit] =
    for
      prev <- currency.get
      _    <-
        if prev == cur then ZIO.unit
        else
          for
            // The cart keeps its currency (carts are single-currency); new lines in another one are rejected
            _ <- currency.set(cur)
          yield ()
    yield ()

  // ── Live Catalog & Preset Quotes (Product Detail View) ─────────────────────

  /** Reloads the catalog & listings in the background; the current route's data then re-prices. */
  def refreshCatalog: UIO[Unit] =
    catalogReload.updateAndGet(_ + 1).unit

  /** Starts the loads that follow this state for as long as the enclosing `Scope` lives (the page, a test):
    *   - the catalog, whenever a reload is asked for;
    *   - the shown route's data, re-loaded when the route, currency, session, language or catalog changes — a change
    *     closes the previous value's `Scope`, interrupting everything it still had in flight;
    *   - the signed-in customer's orders, on each `refreshOrders` and session change.
    */
  private def startLoaders: URIO[Scope, Unit] =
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
    for
      _ <- loaders.latest(catalogReload)(rev => if rev == 0 then ZIO.unit else loadCatalog)
      _ <- loaders.observe(routeKey)(showRouteData)
      _ <- loaders.latest(ordersKey)(loadOrders)
      _ <- loaders.latest(linkKey) { case ((key, token), _) => loadLinkedOrder(key, token) }
      // Claims run in the background: they carry the translations themselves (for their toasts).
      _ <- draftUploads.run(loaders, uploadTransport)(sessionToken)((job, id) => claimDraftUpload(job, id))
      _ <- orderUploads.run(loaders, uploadTransport)(sessionToken)((job, id) => claimOrderUpload(job, id))
    yield ()

  /** The configurator drop zone of component `key`. */
  def draftArtworkZone(key: ComponentKey): UploadZone =
    draftUploads.zone(DraftArtworkSlot(key, None))

  /** Uploads a Visual Editor design's proof as component `key`'s artwork (in the background, like a dropped file). */
  def attachDesignArtwork(key: ComponentKey, design: DesignArtwork): UIO[Unit] =
    draftUploads.pick(DraftArtworkSlot(key, Some(design)), design.proofFile)

  private def claimDraftUpload(
      job: UploadJob[DraftArtworkSlot],
      upload: mpbuilder.artwork.UploadId
  ): IO[UploadIssue, Unit] =
    configurator
      .claimDraftArtwork(job.target, job.file, upload) *> i18n
      .now(if job.target.design.isDefined then "cfg-design-attached-toast" else "cfg-artwork-uploaded-toast")
      .flatMap(showToast)

  /** Claims an order upload — for a guest order link from any session, for an own order once signed in. */
  private def claimOrderUpload(
      job: UploadJob[OrderArtworkSlot],
      upload: mpbuilder.artwork.UploadId
  ): IO[UploadIssue, Unit] =
    for
      token <- sessionToken
      toast <- job.target match
        case OrderArtworkSlot.Revision(order, artworkId, trim, pages) =>
          val payload = ArtworkComponents.toUploadPayload(job.file, upload, trim, pages)
          client
            .reuploadOrderArtwork(token, order, artworkId, payload)
            .mapError(UploadIssue.fromStorefront)
            .as("account-artwork-reuploaded")
        case OrderArtworkSlot.Line(order, lineIndex, key, trim, pages) =>
          val payload = ArtworkComponents.toUploadPayload(job.file, upload, trim, pages)
          client
            .uploadOrderLineArtwork(token, order, lineIndex, key, payload)
            .mapError(UploadIssue.fromStorefront)
            .as("account-artwork-uploaded")
      _   <- refreshOrders
      msg <- i18n.now(toast)
      _   <- showToast(msg)
    yield ()

  private def loadCatalog: UIO[Unit] =
    for
      fetched <- client.getCatalog.zipPar(client.listShowcaseListings)
      (cat, list) = fetched
      _ <- catalogRef.set(cat)
      _ <- listingsRef.set(list.sortBy(_.sortOrder))
      _ <- configurator.updateCatalog(cat)
      _ <- catalogRevision.updateAndGet(_ + 1).unit
    yield ()

  private def showRouteData(key: StorefrontState.RouteDataKey): URIO[Scope, Unit] =
    key.route match
      case AppRoute.ProductDetail(catId) => showProductDetail(catId, key)
      case _                             => ZIO.unit

  /** Prices the product's presets — each one again whenever its quick-start quantity / speed changes — and, once
    * every preset has a first quote, their (heavier, below-the-fold) price matrices. All of it lives in the route
    * value's `Scope`, so leaving the page or changing the currency stops it.
    */
  private def showProductDetail(categoryId: CategoryId, key: StorefrontState.RouteDataKey): URIO[Scope, Unit] =
    catalogRef.get.flatMap { catalog =>
      catalog.categories.get(categoryId).filter(_.enabled) match
        case None =>
          presetQuotes.set(Map.empty) *> presetMatrices.set(Map.empty)
        case Some(cat) =>
          val available = cat.presets.filter(ConfiguratorController.isPresetAvailable(_, catalog))
          for
            _     <- presetQuotes.set(available.map(p => p.id -> QuoteStatus.Loading).toMap)
            _     <- presetMatrices.set(available.map(p => p.id -> PriceMatrixStatus.Loading).toMap)
            meter <- Semaphore.make(StorefrontState.PresetLoadConcurrency.toLong)
            // Completed once every preset has its first quote: then the price matrices load.
            pending <- Ref.make(available.size)
            quoted  <- Promise.make[Nothing, Unit]
            _       <- ZIO.when(available.isEmpty)(quoted.succeed(()))
            _       <- ZIO.foreachDiscard(available) { preset =>
              Ref.make(false).flatMap { counted =>
                loaders.latest(presetSelection(preset.id)) { (qty, speed) =>
                  for
                    _      <- presetQuotes.updateAndGet(_.updated(preset.id, QuoteStatus.Loading)).unit
                    status <- meter.withPermit(quotePreset(cat.id, preset, qty, speed, key))
                    _      <- presetQuotes.updateAndGet(_.updated(preset.id, status)).unit
                    first  <- counted.getAndSet(true)
                    _      <- ZIO.unless(first)(
                      pending.updateAndGet(_ - 1).flatMap(n => ZIO.when(n == 0)(quoted.succeed(())))
                    )
                  yield ()
                }
              }
            }
            _ <- loaders.fork(
              quoted.await *> ZIO
                .foreachParDiscard(available) { preset =>
                  quotePresetMatrix(cat, preset, key)
                    .flatMap(status => presetMatrices.updateAndGet(_.updated(preset.id, status)).unit)
                }
                .withParallelism(StorefrontState.PresetLoadConcurrency)
            )
          yield ()
    }

  /** A preset's quick-start (quantity, speed): absent quantity = the preset's default, absent speed = Standard. */
  private def presetSelection(presetId: PresetId): Signal[(Option[Quantity], ManufacturingSpeed)] =
    presetQuantities
      .combineLatest(presetSpeeds)
      .mapDistinct((qtys, speeds) => (qtys.get(presetId), speeds.getOrElse(presetId, ManufacturingSpeed.Standard)))

  /** Sets the quick-start quantity of one preset and re-prices only that preset. */
  def setPresetQuantity(categoryId: CategoryId, presetId: PresetId, qty: Quantity): UIO[Unit] =
    presetSpeeds.get.flatMap { speeds =>
      setPresetQuantityAndSpeed(categoryId, presetId, qty, speeds.getOrElse(presetId, ManufacturingSpeed.Standard))
    }

  /** Sets both quantity and production speed for a preset and re-prices only that preset. */
  def setPresetQuantityAndSpeed(
      categoryId: CategoryId,
      presetId: PresetId,
      qty: Quantity,
      speed: ManufacturingSpeed
  ): UIO[Unit] =
    // Only the selection changes here: that preset's loader re-prices it (superseding a quote still in flight).
    findAvailablePreset(categoryId, presetId).flatMap {
      case None    => ZIO.unit
      case Some(_) =>
        for
          _ <- presetQuantities.updateAndGet(_.updated(presetId, qty)).unit
          _ <- presetSpeeds.updateAndGet(_.updated(presetId, speed)).unit
        yield ()
    }

  private def quotePresetMatrix(
      cat: ProductCategory,
      preset: CategoryPreset,
      key: StorefrontState.RouteDataKey
  ): UIO[PriceMatrixStatus] =
    for
      cmd <- configurator.buildConfigureCmd(ConfiguratorController.draftFromPreset(cat, preset))
      tiers = PriceMatrixTiers.forAnchor(preset.defaultSpecs.quantity.value)
      res <- (
        client.quotePriceMatrix(cmd, tiers, key.currency, Some(key.sessionToken), promoCode = None)
      ).either
    yield ConfiguratorController.matrixStatusOf(res, "preset-matrix")

  private def quotePreset(
      categoryId: CategoryId,
      preset: CategoryPreset,
      qty: Option[Quantity],
      speed: ManufacturingSpeed,
      key: StorefrontState.RouteDataKey
  ): UIO[QuoteStatus] =
    for status <- (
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
        )
        .either
    yield ConfiguratorController.quoteStatusOf(status, "preset-quote")

  private def findAvailablePreset(
      categoryId: CategoryId,
      presetId: PresetId
  ): UIO[Option[(ProductCategory, CategoryPreset)]] =
    catalogRef.get.map { catalog =>
      catalog.categories
        .get(categoryId)
        .filter(_.enabled)
        .flatMap(cat =>
          cat.presets.find(p => p.id == presetId && ConfiguratorController.isPresetAvailable(p, catalog)).map(cat -> _)
        )
    }

  /** Preset draft with the quick-start quantity and speed applied (the backend re-prices it on add / checkout). */
  private def presetDraft(categoryId: CategoryId, presetId: PresetId): UIO[Option[DraftConfig]] =
    for
      found  <- findAvailablePreset(categoryId, presetId)
      qtys   <- presetQuantities.get
      speeds <- presetSpeeds.get
    yield found.map { (cat, preset) =>
      val d0 = ConfiguratorController.draftFromPreset(cat, preset)
      val d1 = qtys.get(presetId).fold(d0)(q => d0.copy(specs = d0.specs.copy(quantity = q)))
      speeds.get(presetId).fold(d1)(s => d1.copy(speed = s))
    }

  // ── Auth & Account ─────────────────────────────────────────────────────────

  def completeAuth(result: SignedIn): UIO[Unit] =
    for
      _ <- adoptSession(result.session)
      _ <- refreshCart // a guest cart merges into the customer's on sign-in
      _ <- authModalOpen.set(false)
      // The configurator, the route's data and the orders follow the new session by themselves.
      _ <- refreshCheckout(_.applyAccountPrefill)
      name = result.session.displayName
      msg <- result.droppedCartLines match
        case Nil     => i18n.now("auth-welcome-toast", Map("name" -> name))
        case dropped => i18n.now("auth-welcome-dropped-toast", Map("name" -> name, "count" -> dropped.size.toString))
      _ <- showToast(msg)
    yield ()

  def signOut: UIO[Unit] =
    for
      tok   <- sessionToken
      guest <- client.logout(tok)
      _     <- adoptSession(guest)
      _     <- cart.set(None)
      _     <- orders.set(Nil)
      _     <- orderArtworks.set(Map.empty)
      _     <- paymentModal.set(None)
      _     <- ZIO.foreachDiscard(assistant)(_.clear) // the conversation is in memory only and ends with the sign-in
      _     <- refreshCheckout(_.refreshPreview)
      msg   <- i18n.now("auth-signed-out-toast")
      _     <- showToast(msg)
    yield ()

  /** Refreshes the open checkout (after the session changed) without awaiting it. A late result only touches that
    * checkout session, which a new checkout replaces.
    */
  private def refreshCheckout(f: CheckoutSession => UIO[Unit]): UIO[Unit] =
    route.get.flatMap {
      case AppRoute.Checkout(_) => checkoutSession.get.flatMap(_.fold(ZIO.unit)(open => loaders.spawn(f(open))))
      case _                    => ZIO.unit
    }

  /** Reloads the signed-in customer's orders (and their artworks) in the background. */
  def refreshOrders: UIO[Unit] =
    ordersReload.updateAndGet(_ + 1).unit

  private def loadOrders(key: (Option[SessionToken], Int)): UIO[Unit] =
    key match
      case (None, _)        => orders.set(Nil) *> orderArtworks.set(Map.empty)
      case (_, 0)           => ZIO.unit // not asked for yet
      case (Some(token), _) =>
        client.listMyOrders(token).either.flatMap {
          case Right(list) =>
            for
              _        <- orders.set(list)
              artPairs <- ZIO
                .foreachPar(list)(ord =>
                  client.listOrderArtworks(token, OrderAccess.Mine(ord.id)).orElseSucceed(Nil).map(ord.id -> _)
                )
                .withParallelism(StorefrontState.PresetLoadConcurrency)
              _ <- orderArtworks.set(artPairs.toMap)
            yield ()
          case _ =>
            orders.set(Nil) *> orderArtworks.set(Map.empty)
        }

  /** Loads the guest order a link opens (with its artworks). A reload keeps the shown order until it is replaced. */
  private def loadLinkedOrder(key: Option[OrderAccessKey], token: SessionToken): UIO[Unit] =
    key match
      case None    => linkedOrder.set(LinkedOrder.Loading)
      case Some(k) =>
        val access = OrderAccess.Link(k)
        val loaded = client.getOrder(token, access).flatMap { order =>
          client.listOrderArtworks(token, access).map(LinkedOrder.Loaded(k, order, _))
        }
        loaded.either.flatMap {
          case Right(view)                                                      => linkedOrder.set(view)
          case Left(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)) =>
            linkedOrder.set(LinkedOrder.NotFound)
          case Left(err) => linkedOrder.set(LinkedOrder.Failed(err.message))
        }

  /** Replaces `updated` wherever it is shown (order history, the linked guest order). */
  private def showUpdatedOrder(updated: OrderView): UIO[Unit] =
    (orders
      .updateAndGet(_.map(o => if o.id == updated.id then updated else o)) *> linkedOrder.updateAndGet {
      case LinkedOrder.Loaded(k, o, arts) if o.id == updated.id => LinkedOrder.Loaded(k, updated, arts)
      case other                                                => other
    }).unit

  /** Links the guest order of `key` to the signed-in customer's account, opens their account (with the order
    * now in their history) and announces the link.
    */
  def linkGuestOrderToAccount(key: OrderAccessKey): UIO[Unit] =
    for
      tok <- sessionToken
      _   <- (client.linkGuestOrderToAccount(tok, key)).either.flatMap {
        case Right(linked) =>
          for
            _   <- paymentModal.set(None)
            _   <- openAccount
            msg <- i18n.now("order-link-linked-toast", Map("number" -> linked.orderNumber.value))
            _   <- showToast(msg)
          yield ()
        case Left(err) => showError(err.message)
      }
    yield ()

  /** Saves the signed-in customer's addresses, reports it in a toast and returns whether they were saved. */
  def updateMyAddresses(
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): UIO[Boolean] =
    for
      sessOpt <- authSession.current
      saved   <- sessOpt match
        case None       => ZIO.succeed(false)
        case Some(sess) =>
          (
            client
              .updateMyAddresses(sess.token, billingAddress, shippingAddresses, defaultShippingIndex)
            )
            .either
            .flatMap {
              case Right(updated) =>
                for
                  _   <- session.updateAndGet(_.copy(customer = Some(updated))).unit
                  msg <- i18n.now("account-addresses-saved")
                  _   <- showToast(msg)
                yield true
              case Left(err) => showError(err.message).as(false)
            }
    yield saved

  def openPaymentInstructions(order: OrderView, access: OrderAccess): UIO[Unit] =
    sessionToken.flatMap { token =>
      (client.getOrderPaymentInstructions(token, access)).either.flatMap {
        case Right(instr) => paymentModal.set(Some((order, instr)))
        case Left(err)    => showError(err.message)
      }
    }

  def closePaymentInstructions: UIO[Unit] =
    paymentModal.set(None)

  def notifyLinkCopied(url: String): UIO[Unit] =
    i18n.now("cfg-artwork-link-copied").flatMap(showToast)

  // ── Assistant ──────────────────────────────────────────────────────────────

  /** "Apply to configurator" on an assistant proposal: loads it into the builder, after a confirmation when that would
    * replace the shopper's own changes. Adding it to the basket stays the configurator's button.
    */
  def applyAssistantProposal(proposal: AssistantProposal): UIO[Unit] =
    ZIO.foreachDiscard(assistant) { chat =>
      configurator.hasUserEdits.flatMap { edited =>
        if !edited then loadAssistantProposal(proposal)
        else
          for
            title   <- i18n.now("assistant-replace-title")
            message <- i18n.now("assistant-replace-message")
            confirm <- i18n.now("assistant-replace-confirm")
            cancel  <- i18n.now("assistant-replace-cancel")
            _       <- chat.confirm.open(
              ConfirmDialog.Config(
                title = title,
                message = message,
                confirmLabel = confirm,
                cancelLabel = cancel,
                tone = mpbuilder.ui.kit.components.ButtonTone.Warning,
                onConfirm = _ => loadAssistantProposal(proposal)
              )
            )
          yield ()
      }
    }

  private def loadAssistantProposal(proposal: AssistantProposal): UIO[Unit] =
    for
      _   <- navigate(AppRoute.Builder(Some(proposal.cmd.categoryId)))
      _   <- configurator.applyProposal(proposal.cmd, proposal.speed)
      _   <- ZIO.foreachDiscard(assistant)(_.close)
      msg <- i18n.now("assistant-applied-toast")
      _   <- showToast(msg)
    yield ()

  // ── Shopping Cart ──────────────────────────────────────────────────────────

  /** Loads the session's cart (`None` until something is added). A failed load keeps the cart shown and reports. */
  def refreshCart: UIO[Unit] =
    cartOp(t => client.getCart(t)).unit

  /** Runs a cart operation for the session; stores the resulting cart (`None` = no cart) or the error. Returns whether
    * it succeeded.
    */
  private def cartOp(op: SessionToken => IO[StorefrontError, Option[CartView]]): UIO[Boolean] =
    sessionToken.flatMap(tok => op(tok).either).flatMap {
      case Right(updated) => (cart.set(updated) *> cartError.set(None)).as(true)
      case Left(err)      => cartError.set(Some(err.message)).as(false)
    }

  /** The configurator's main action: saves an edited cart line, otherwise adds the draft as a new line. */
  def addDraftToCart(d: DraftConfig): UIO[Boolean] =
    configurator.lineMode.get.flatMap {
      case Some(CartLineMode.Edit(lineId, returnTo)) => saveEditedCartLine(d, lineId, returnTo)
      case _                                         => addNewCartLine(d)
    }

  /** Re-opens a cart line in the configurator to change it (`returnTo`: where saving leads). */
  def editCartLine(lineId: OrderLineId, returnTo: CartLineReturn = CartLineReturn.CartDrawer): UIO[Unit] =
    openCartLine(lineId, CartLineMode.Edit(lineId, returnTo))

  /** Opens a copy of a cart line in the configurator, to add a slight alternative of it as a new line. */
  def copyCartLine(lineId: OrderLineId): UIO[Unit] =
    openCartLine(lineId, CartLineMode.Copy(lineId))

  private def openCartLine(lineId: OrderLineId, mode: CartLineMode): UIO[Unit] =
    for
      tok <- sessionToken
      res <- (client.getCartLineConfiguration(tok, lineId)).either
      _   <- res match
        case Right(cfg) =>
          for
            _ <- cartDrawerOpen.set(false)
            _ <- navigate(AppRoute.Builder(Some(cfg.cmd.categoryId)))
            _ <- configurator.loadCartLine(cfg, mode)
          yield ()
        case Left(err) => showToast(err.message)
    yield ()

  private def saveEditedCartLine(d: DraftConfig, lineId: OrderLineId, returnTo: CartLineReturn): UIO[Boolean] =
    for
      _    <- cartError.set(None)
      cmd  <- configurator.buildConfigureCmd(d)
      cur  <- currency.get
      tok  <- sessionToken
      note <- configurator.currentProductionNote
      res  <- (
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
        )
        .either
      ok <- res match
        case Right(updated) =>
          for
            _   <- cart.set(Some(updated))
            _   <- configurator.clearDraftArtworks
            msg <- i18n.now("cart-line-updated-toast")
            _   <- showToast(msg)
            _   <- returnTo match
              case CartLineReturn.CartDrawer => cartDrawerOpen.set(true)
              case CartLineReturn.Checkout   => returnToCartCheckout
          yield true
        case Left(err) => showToast(err.message).as(false)
    yield ok

  /** Back to the cart checkout the shopper left to edit a line, keeping what they already filled in. */
  private def returnToCartCheckout: UIO[Unit] =
    val target = AppRoute.Checkout(CheckoutSource.FromCart)
    checkoutSession.get.flatMap {
      case Some(open) if open.source == CheckoutSource.FromCart =>
        (route.set(target) *> onRouteChange(target)) *> open.refreshPreview
      case _ => navigate(target)
    }

  /** Adds `d` as a new cart line (opening the cart drawer); returns whether it succeeded. `fromConfigurator` is false
    * for a preset added straight from a product page, which must leave the configurator's draft alone.
    */
  private def addNewCartLine(d: DraftConfig, fromConfigurator: Boolean = true): UIO[Boolean] =
    for
      _   <- cartError.set(None)
      cmd <- configurator.buildConfigureCmd(d)
      cur <- currency.get
      tok <- sessionToken
      artIds = d.artworks.view.mapValues(_.id).toMap
      note <- if fromConfigurator then configurator.currentProductionNote else ZIO.succeed(None)
      res  <- (
        client.addConfiguredProductToCart(tok, cmd, cur, d.speed, Quantity.one, artIds, note)
      ).either
      ok <- res match
        case Right(updated) =>
          for
            _   <- cart.set(Some(updated))
            _   <- if fromConfigurator then configurator.clearDraftArtworks else ZIO.unit
            _   <- cartDrawerOpen.set(true)
            msg <- i18n.now("cfg-added-toast")
            _   <- showToast(msg)
          yield true
        case Left(err) =>
          showToast(err.message).as(false)
    yield ok

  def addPresetToCart(categoryId: CategoryId, presetId: PresetId): UIO[Unit] =
    presetDraft(categoryId, presetId).flatMap {
      case None        => ZIO.unit
      case Some(draft) => addNewCartLine(draft, fromConfigurator = false).unit
    }

  /** Starts a "buy now" checkout. Sends only the configuration; the backend re-prices it on every checkout call. */
  def startQuickOrder(d: DraftConfig): UIO[Unit] =
    for
      cmd  <- configurator.buildConfigureCmd(d)
      cur  <- currency.get
      note <- configurator.currentProductionNote
      item = QuickOrderItem(
        cmd = cmd,
        currency = cur,
        speed = d.speed,
        copies = Quantity.one,
        artworkIds = d.artworks.view.mapValues(_.id).toMap,
        productionNote = note
      )
      _ <- configurator.clearDraftArtworks
      _ <- navigate(AppRoute.Checkout(CheckoutSource.QuickSingleLine(item)))
    yield ()

  def startPresetQuickOrder(categoryId: CategoryId, presetId: PresetId): UIO[Unit] =
    presetDraft(categoryId, presetId).flatMap {
      case None        => ZIO.unit
      case Some(draft) => startQuickOrder(draft)
    }

  def startCartCheckout: UIO[Unit] =
    cart.get.flatMap {
      case Some(c) if c.lines.nonEmpty =>
        for
          _ <- cartDrawerOpen.set(false)
          _ <- navigate(AppRoute.Checkout(CheckoutSource.FromCart))
        yield ()
      case _ => ZIO.unit
    }

  def updateCartLineCopies(lineId: OrderLineId, copies: Quantity): UIO[Unit] =
    cartOp(t => client.updateCartLineCopies(t, lineId, copies).map(Some(_))).unit

  /** Saves an order line's production instructions (allowed until the order is accepted). */
  def updateOrderLineProductionNote(access: OrderAccess, lineId: OrderLineId, note: Option[String]): UIO[Boolean] =
    sessionToken.flatMap { token =>
      (client.updateOrderLineProductionNote(token, access, lineId, note)).either.flatMap {
        case Right(updated) =>
          for
            _   <- showUpdatedOrder(updated)
            msg <- i18n.now("note-production-saved")
            _   <- showToast(msg)
          yield true
        case Left(err) => showToast(err.message).as(false)
      }
    }

  def removeCartLine(lineId: OrderLineId): UIO[Unit] =
    cartOp(t => client.removeCartLine(t, lineId)).flatMap(ok =>
      if ok then configurator.onCartLineRemoved(lineId) else ZIO.unit
    )

  def clearCart: UIO[Unit] =
    for
      lines <- cart.get.map(_.toList.flatMap(_.lines.map(_.lineId)))
      ok    <- cartOp(t => client.clearCart(t).as(None))
      _     <- if ok then ZIO.foreachDiscard(lines)(configurator.onCartLineRemoved) else ZIO.unit
    yield ()

  /** Applies a promo code to the cart. Returns why the code is not accepted, for the field it was typed in; other errors
    * show as the cart's.
    */
  def applyCartPromo(code: String): UIO[Option[FieldIssue]] =
    val trimmed = code.trim
    if trimmed.isEmpty then ZIO.succeed(None)
    else
      sessionToken.flatMap(client.applyCartPromo(_, trimmed).either).flatMap {
        case Left(err) if ServerIssues.promo(err).isDefined => ZIO.succeed(ServerIssues.promo(err))
        case Right(updated)                                 => (cart.set(Some(updated)) *> cartError.set(None)).as(None)
        case Left(err)                                      => cartError.set(Some(err.message)).as(None)
      }

  def removeCartPromo: UIO[Unit] =
    cartOp(t => client.removeCartPromo(t)).unit

  def onOrderPlaced(source: CheckoutSource): UIO[Unit] =
    for
      _ <- source match
        case CheckoutSource.FromCart => cart.set(None)
        case _                       => ZIO.unit
      _ <- refreshOrders
    yield ()

  def showToast(msg: String): UIO[Unit] = toast.show(msg)

  /** For what could not be done; announced at once and shown longer. */
  def showError(msg: String): UIO[Unit] = toast.show(msg, Tone.Danger)

  def dismissToast: UIO[Unit] = toast.dismissAll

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

  def init(
      client: StorefrontFacade,
      i18n: AppI18n[Language],
      initialCurrency: Currency = Currency.CZK,
      initialRoute: AppRoute = AppRoute.Catalog,
      onRouteChange: AppRoute => UIO[Unit] = _ => ZIO.unit,
      onLanguagePersist: Language => UIO[Unit] = _ => ZIO.unit,
      theme: Option[mpbuilder.ui.kit.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise a new guest session starts. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: SessionToken => UIO[Unit] = _ => ZIO.unit,
      demoOtpCode: OtpChallengeId => UIO[Option[OtpCode]] = _ => ZIO.none,
      /** The assistant behind the chat; `None` shows no chat. */
      assistant: Option[AssistantSetup] = None
  )(
      /** Sends picked files to `client` (in-process for the static demo, HTTP against the API server). */
      uploads: UploadTransport,
      blobLinks: BlobLinks
  ): URIO[Scope, StorefrontState] =
    for
      themeCtl <- theme.fold(mpbuilder.ui.kit.theme.ThemeController.make())(t => ZIO.succeed(t))
      // Independent boot round-trips run concurrently (catalog ∥ listings ∥ session → cart), so the first paint
      // waits for the slowest one rather than their sum.
      boot <- client.getCatalog.zipPar(client.listShowcaseListings).zipPar(resumeSessionWithCart(client, savedSession))
      (catalog, listings, (resumed, savedCart)) = boot
      catalogRef   <- VarRef.make(catalog)
      listingsRef  <- VarRef.make(listings.sortBy(_.sortOrder))
      routeRef     <- VarRef.make[AppRoute](initialRoute)
      curRef       <- VarRef.make[Currency](initialCurrency)
      _            <- onSessionPersist(resumed.token)
      sessionRef   <- VarRef.make(resumed)
      cartRef      <- VarRef.make[Option[CartView]](savedCart)
      drawerRef    <- VarRef.make(false)
      authModal    <- VarRef.make(false)
      mobileMenu   <- VarRef.make(false)
      toastRef     <- ToastState.init()
      presetsRef   <- VarRef.make(Map.empty[PresetId, QuoteStatus])
      presetQtyRef <- VarRef.make(Map.empty[PresetId, Quantity])
      presetSpdRef <- VarRef.make(Map.empty[PresetId, ManufacturingSpeed])
      presetMatRef <- VarRef.make(Map.empty[PresetId, PriceMatrixStatus])
      ordersRef    <- VarRef.make(List.empty[OrderView])
      artRef       <- VarRef.make(Map.empty[OrderId, List[mpbuilder.artwork.ArtworkSubmissionView]])
      linkedRef    <- VarRef.make[LinkedOrder](LinkedOrder.Loading)
      payModalRef  <- VarRef.make[Option[(OrderView, PaymentInstructions)]](None)
      artPrevH     <- ArtworkComponents.PreviewModal.Handle.make(blobLinks)
      draftUps     <- FileUploads.make[ComponentKey, DraftArtworkSlot](_.key)
      orderUps     <- FileUploads.make[OrderArtworkSlot, OrderArtworkSlot](identity)
      cartErrRef   <- VarRef.make[Option[String]](None)
      checkoutRef  <- VarRef.make[Option[CheckoutSession]](None)
      noteEdH      <- ProductionNoteEditor.Handle.make
      loaders      <- Loaders.make
      catReload    <- VarRef.make(0)
      catRev       <- VarRef.make(0)
      ordReload    <- VarRef.make(if initialRoute == AppRoute.Account then 1 else 0)
      initCatOpt = initialRoute match
        case AppRoute.Builder(c, _)    => c
        case AppRoute.ProductDetail(c) => Some(c)
        case _                         => None
      initPreset = initialRoute match
        case AppRoute.Builder(_, p) => p
        case _                      => None
      ctrl <- ConfiguratorController.init(
        client = client,
        catalog = catalog,
        i18n = i18n,
        currency = curRef,
        sessionToken = sessionRef.mapStrict(s => Option(s.token)),
        initialCategoryId = initCatOpt,
        initialPresetId = initPreset,
        loaders = Some(loaders)
      )
      chat <- ZIO.foreach(assistant)(config =>
        AssistantController.init(config, loaders, sessionRef, curRef, i18n, routeRef, ctrl)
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
        orderUps,
        chat
      )
      _ <- initialRoute match
        case AppRoute.Checkout(source) => CheckoutSession.init(state, source).flatMap(s => checkoutRef.set(Some(s)))
        case _                         => ZIO.unit
      // Route data, orders & quotes load in the background: the UI mounts (showing loading states) without them.
      _ <- state.startLoaders
    yield state

  /** Resumes (or starts) the shopper session and loads its cart. A freshly started session has an empty cart, so
    * the cart round-trip only happens when a saved session was actually resumed.
    */
  private def resumeSessionWithCart(
      client: StorefrontFacade,
      saved: Option[SessionToken]
  ): UIO[(ShopperSession, Option[CartView])] =
    resumeOrStartSession(client, saved).flatMap { session =>
      if saved.contains(session.token) then client.getCart(session.token).option.map(r => (session, r.flatten))
      else ZIO.succeed((session, None))
    }

  private def resumeOrStartSession(client: StorefrontFacade, saved: Option[SessionToken]): UIO[ShopperSession] =
    saved match
      case None        => client.startSession
      case Some(token) =>
        client.currentSession(token).orElse(client.startSession)
