package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.ui.kit.components.ButtonTone
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.{ConfirmDialog, ToastState}
import mpbuilder.ui.shared.components.{ArtworkComponents, PriceMatrixStatus, ProductionNoteEditor}
import mpbuilder.ui.shared.files.*
import mpbuilder.ui.kit.components.SignalOps.*
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.task.Loaders
import mpbuilder.ui.storefront.assistant.{AssistantSetup, AssistantController, AssistantProposal}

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
    val demoOtpCode: OtpChallengeId => Option[OtpCode] < Async,
    val catalogRef: SignalRef[ProductCatalog],
    val listingsRef: SignalRef[List[ShowcaseListing]],
    val i18n: AppI18n[Language],
    val route: SignalRef[AppRoute],
    val currency: SignalRef[Currency],
    /** The storefront session (guest until sign-in). Every shopper call sends its token. */
    val session: SignalRef[ShopperSession],
    val cart: SignalRef[Option[CartView]],
    val cartDrawerOpen: SignalRef[Boolean],
    val authModalOpen: SignalRef[Boolean],
    val mobileMenuOpen: SignalRef[Boolean],
    val toast: ToastState,
    val configurator: ConfiguratorController,
    val presetQuotes: SignalRef[Map[PresetId, QuoteStatus]],
    /** Quantity picked per preset in the product-detail quick start (absent = the preset's default quantity). */
    val presetQuantities: SignalRef[Map[PresetId, Quantity]],
    /** Speed picked per preset in the product-detail price matrix (absent = Standard). */
    val presetSpeeds: SignalRef[Map[PresetId, ManufacturingSpeed]],
    /** Quantity × Speed price matrices for presets of the currently viewed product detail page. */
    val presetMatrices: SignalRef[Map[PresetId, PriceMatrixStatus]],
    val orders: SignalRef[List[OrderView]],
    val orderArtworks: SignalRef[Map[OrderId, List[mpbuilder.artwork.ArtworkSubmissionView]]],
    /** The guest order of the shown order link page. */
    val linkedOrder: SignalRef[LinkedOrder],
    val paymentModal: SignalRef[Option[(OrderView, PaymentInstructions)]],
    val artworkPreview: ArtworkComponents.PreviewModal.Handle,
    val cartError: SignalRef[Option[String]],
    val checkoutSession: SignalRef[Option[CheckoutSession]],
    /** Inline editor for cart / order line production instructions (one line edited at a time). */
    val noteEditor: ProductionNoteEditor.Handle,
    val onRouteChange: AppRoute => Unit < Sync,
    val onLanguagePersist: Language => Unit < Sync,
    /** Persists the session token (browser glue: `localStorage`) so a reload resumes the same session. */
    val onSessionPersist: SessionToken => Unit < Sync,
    val theme: mpbuilder.ui.kit.theme.ThemeController,
    /** Bumped to reload the catalog & listings (e.g. after a backoffice edit). */
    private val catalogReload: SignalRef[Int],
    /** Bumped whenever a reloaded catalog is published, so the route's data re-prices against it. */
    private val catalogRevision: SignalRef[Int],
    /** Bumped to reload the signed-in customer's orders (`0` = not requested yet) and the linked guest order. */
    private val ordersReload: SignalRef[Int],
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

  /** Waits until every load (route data, catalog, orders, configurator quotes) has caught up with the state. */
  def settled: Unit < Async = loaders.settled

  /** The signed-in customer's session; `None` while browsing as a guest. */
  def authSession: Signal[Option[ShopperSession]] = session.map(s => Option.when(s.isSignedIn)(s))

  def currentCustomer: Signal[Option[CustomerView]] = session.map(_.customer)

  def sessionToken: SessionToken < Sync = session.get.map(_.token)

  private def adoptSession(next: ShopperSession): Unit < Sync =
    session.set(next).andThen(onSessionPersist(next.token))

  def cartItemCountSignal: Signal[Int] =
    cart.map(_.map(_.lines.map(_.copies.value).sum).getOrElse(0))

  // ── Navigation ─────────────────────────────────────────────────────────────

  def navigate(next: AppRoute, syncHash: Boolean = true): Unit < Async =
    for
      prev <- route.get
      _    <- mobileMenuOpen.set(false)
      // Leaving a page interrupts its running upload (nothing is claimed).
      _ <- if prev != next then draftUploads.cancelAll.andThen(orderUploads.cancelAll) else Kyo.unit
      _ <- next match
        case AppRoute.Checkout(source) =>
          CheckoutSession.init(this, source).flatMap(s => checkoutSession.set(Some(s)))
        // A product page opens on every preset's default quantity & speed, with no prices of the previous one.
        // Re-entering the route already shown (e.g. the browser's `hashchange` echo) keeps the current prices
        // because `route` does not change and `showProductDetail` will not re-run.
        case AppRoute.ProductDetail(_) if prev != next =>
          presetQuantities
            .set(Map.empty)
            .andThen(presetSpeeds.set(Map.empty))
            .andThen(presetQuotes.set(Map.empty))
            .andThen(presetMatrices.set(Map.empty))
        case _ => Kyo.unit
      // The route's data follows `route` in the background (see `startLoaders`): navigating never waits for it.
      _ <- route.set(next)
      _ <- if syncHash then onRouteChange(next) else Kyo.unit
      _ <- next match
        // Entering the builder starts a fresh product; re-entering the route already shown (the hash echo of
        // a navigation, or a cart line just loaded into it) keeps the draft.
        case AppRoute.Builder(Some(catId), presetOpt) if prev != next =>
          configurator.clearDraftArtworks.andThen(
            presetOpt.fold(configurator.selectCategory(catId))(configurator.applyPreset(catId, _))
          )
        case AppRoute.Account => refreshOrders
        case _                => Kyo.unit
    yield ()

  def openCatalog: Unit < Async = navigate(AppRoute.Catalog)

  def openProductDetail(categoryId: CategoryId): Unit < Async =
    navigate(AppRoute.ProductDetail(categoryId))

  def openBuilder(categoryId: Option[CategoryId] = None, presetId: Option[PresetId] = None): Unit < Async =
    navigate(AppRoute.Builder(categoryId, presetId))

  def openAccount: Unit < Async =
    navigate(AppRoute.Account)

  // ── Language & Currency ────────────────────────────────────────────────────

  def setLanguage(lang: Language): Unit < Async =
    for
      _ <- i18n.setLanguage(lang)
      _ <- onLanguagePersist(lang)
    yield ()

  def setCurrency(cur: Currency): Unit < Async =
    for
      prev <- currency.get
      _    <-
        if prev == cur then Kyo.unit
        else
          for
            // The cart keeps its currency (carts are single-currency); new lines in another one are rejected
            _ <- currency.set(cur)
          yield ()
    yield ()

  // ── Live Catalog & Preset Quotes (Product Detail View) ─────────────────────

  /** Reloads the catalog & listings in the background; the current route's data then re-prices. */
  def refreshCatalog: Unit < Sync =
    catalogReload.updateAndGet(_ + 1).unit

  /** Starts the loads that follow this state for as long as the enclosing `Scope` lives (the page, a test):
    *   - the catalog, whenever a reload is asked for;
    *   - the shown route's data, re-loaded when the route, currency, session, language or catalog changes — a change
    *     closes the previous value's `Scope`, interrupting everything it still had in flight;
    *   - the signed-in customer's orders, on each `refreshOrders` and session change.
    */
  private def startLoaders(using Frame): Unit < (Sync & Scope) =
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
      _ <- loaders.latest(catalogReload)(rev => if rev == 0 then Kyo.unit else loadCatalog)
      _ <- loaders.observe(routeKey)(showRouteData)
      _ <- loaders.latest(ordersKey)(loadOrders)
      _ <- loaders.latest(linkKey) { case ((key, token), _) => loadLinkedOrder(key, token) }
      // Claims run in the background: they carry the translations themselves (for their toasts).
      _ <- draftUploads.run(loaders, uploadTransport)(sessionToken)((job, id) =>
        I18n.let(i18n.handle)(claimDraftUpload(job, id))
      )
      _ <- orderUploads.run(loaders, uploadTransport)(sessionToken)((job, id) =>
        I18n.let(i18n.handle)(claimOrderUpload(job, id))
      )
    yield ()

  /** The configurator drop zone of component `key`. */
  def draftArtworkZone(key: ComponentKey): UploadZone =
    draftUploads.zone(DraftArtworkSlot(key, None))

  /** Uploads a Visual Editor design's proof as component `key`'s artwork (in the background, like a dropped file). */
  def attachDesignArtwork(key: ComponentKey, design: DesignArtwork): Unit < Sync =
    draftUploads.pick(DraftArtworkSlot(key, Some(design)), design.proofFile)

  private def claimDraftUpload(
      job: UploadJob[DraftArtworkSlot],
      upload: mpbuilder.artwork.UploadId
  ): Unit < (Async & Abort[UploadIssue]) =
    configurator
      .claimDraftArtwork(job.target, job.file, upload)
      .andThen(
        i18n
          .now(if job.target.design.isDefined then "cfg-design-attached-toast" else "cfg-artwork-uploaded-toast")
          .flatMap(showToast)
      )

  /** Claims an order upload — for a guest order link from any session, for an own order once signed in. */
  private def claimOrderUpload(
      job: UploadJob[OrderArtworkSlot],
      upload: mpbuilder.artwork.UploadId
  ): Unit < (Async & Abort[UploadIssue]) =
    for
      token <- sessionToken
      toast <- job.target match
        case OrderArtworkSlot.Revision(order, artworkId, trim, pages) =>
          val payload = ArtworkComponents.toUploadPayload(job.file, upload, trim, pages)
          client
            .reuploadOrderArtwork(token, order, artworkId, payload)
            .mapAbort(UploadIssue.fromStorefront)
            .as("account-artwork-reuploaded")
        case OrderArtworkSlot.Line(order, lineIndex, key, trim, pages) =>
          val payload = ArtworkComponents.toUploadPayload(job.file, upload, trim, pages)
          client
            .uploadOrderLineArtwork(token, order, lineIndex, key, payload)
            .mapAbort(UploadIssue.fromStorefront)
            .as("account-artwork-uploaded")
      _   <- refreshOrders
      msg <- i18n.now(toast)
      _   <- showToast(msg)
    yield ()

  private def loadCatalog: Unit < Async =
    for
      fetched <- Async.zip(client.getCatalog, client.listShowcaseListings)
      (cat, list) = fetched
      _ <- catalogRef.set(cat)
      _ <- listingsRef.set(list.sortBy(_.sortOrder))
      _ <- configurator.updateCatalog(cat)
      _ <- catalogRevision.updateAndGet(_ + 1).unit
    yield ()

  private def showRouteData(key: StorefrontState.RouteDataKey)(using Frame): Unit < (Async & Scope) =
    key.route match
      case AppRoute.ProductDetail(catId) => showProductDetail(catId, key)
      case _                             => Kyo.unit

  /** Prices the product's presets — each one again whenever its quick-start quantity / speed changes — and, once
    * every preset has a first quote, their (heavier, below-the-fold) price matrices. All of it lives in the route
    * value's `Scope`, so leaving the page or changing the currency stops it.
    */
  private def showProductDetail(categoryId: CategoryId, key: StorefrontState.RouteDataKey)(using
      Frame
  ): Unit < (Async & Scope) =
    catalogRef.get.map { catalog =>
      catalog.categories.get(categoryId).filter(_.enabled) match
        case None =>
          presetQuotes.set(Map.empty).andThen(presetMatrices.set(Map.empty))
        case Some(cat) =>
          val available = cat.presets.filter(ConfiguratorController.isPresetAvailable(_, catalog))
          for
            _      <- presetQuotes.set(available.map(p => p.id -> QuoteStatus.Loading).toMap)
            _      <- presetMatrices.set(available.map(p => p.id -> PriceMatrixStatus.Loading).toMap)
            meter  <- Meter.initSemaphore(StorefrontState.PresetLoadConcurrency)
            quoted <- Latch.init(available.size)
            _      <- Kyo.foreachDiscard(available) { preset =>
              AtomicBoolean.init(false).map { counted =>
                loaders.latest(presetSelection(preset.id)) { (qty, speed) =>
                  for
                    _   <- presetQuotes.updateAndGet(_.updated(preset.id, QuoteStatus.Loading)).unit
                    res <- Abort.run[Closed](meter.run(quotePreset(cat.id, preset, qty, speed, key)))
                    _   <- res match
                      case Result.Success(status) =>
                        for
                          _     <- presetQuotes.updateAndGet(_.updated(preset.id, status)).unit
                          first <- counted.getAndSet(true)
                          _     <- if first then Kyo.unit else quoted.release
                        yield ()
                      case _ => Kyo.unit // the route's scope is closing: this load is being torn down
                  yield ()
                }
              }
            }
            _ <- loaders.fork(
              quoted.await.andThen(Async.foreachDiscard(available, StorefrontState.PresetLoadConcurrency) { preset =>
                quotePresetMatrix(cat, preset, key).map(status =>
                  presetMatrices.updateAndGet(_.updated(preset.id, status)).unit
                )
              })
            )
          yield ()
    }

  /** A preset's quick-start (quantity, speed): absent quantity = the preset's default, absent speed = Standard. */
  private def presetSelection(presetId: PresetId): Signal[(Option[Quantity], ManufacturingSpeed)] =
    presetQuantities
      .combineLatest(presetSpeeds)
      .mapDistinct((qtys, speeds) => (qtys.get(presetId), speeds.getOrElse(presetId, ManufacturingSpeed.Standard)))

  /** Sets the quick-start quantity of one preset and re-prices only that preset. */
  def setPresetQuantity(categoryId: CategoryId, presetId: PresetId, qty: Quantity): Unit < Async =
    presetSpeeds.get.flatMap { speeds =>
      setPresetQuantityAndSpeed(categoryId, presetId, qty, speeds.getOrElse(presetId, ManufacturingSpeed.Standard))
    }

  /** Sets both quantity and production speed for a preset and re-prices only that preset. */
  def setPresetQuantityAndSpeed(
      categoryId: CategoryId,
      presetId: PresetId,
      qty: Quantity,
      speed: ManufacturingSpeed
  ): Unit < Async =
    // Only the selection changes here: that preset's loader re-prices it (superseding a quote still in flight).
    findAvailablePreset(categoryId, presetId).flatMap {
      case None    => Kyo.unit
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
  ): PriceMatrixStatus < Async =
    for
      cmd <- configurator.buildConfigureCmd(ConfiguratorController.draftFromPreset(cat, preset))
      tiers = PriceMatrixTiers.forAnchor(preset.defaultSpecs.quantity.value)
      res <- Abort.run[StorefrontError](
        client.quotePriceMatrix(cmd, tiers, key.currency, Some(key.sessionToken), promoCode = None)
      )
    yield ConfiguratorController.matrixStatusOf(res, "preset-matrix")

  private def quotePreset(
      categoryId: CategoryId,
      preset: CategoryPreset,
      qty: Option[Quantity],
      speed: ManufacturingSpeed,
      key: StorefrontState.RouteDataKey
  ): QuoteStatus < Async =
    for status <- Abort
        .run[StorefrontError](
          client.pricePreset(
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
    yield ConfiguratorController.quoteStatusOf(status, "preset-quote")

  private def findAvailablePreset(
      categoryId: CategoryId,
      presetId: PresetId
  ): Option[(ProductCategory, CategoryPreset)] < Async =
    catalogRef.get.map { catalog =>
      catalog.categories
        .get(categoryId)
        .filter(_.enabled)
        .flatMap(cat =>
          cat.presets.find(p => p.id == presetId && ConfiguratorController.isPresetAvailable(p, catalog)).map(cat -> _)
        )
    }

  /** Preset draft with the quick-start quantity and speed applied (the backend re-prices it on add / checkout). */
  private def presetDraft(categoryId: CategoryId, presetId: PresetId): Option[DraftConfig] < Async =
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

  def completeAuth(result: SignedIn): Unit < Async =
    for
      _ <- adoptSession(result.session)
      _ <- refreshCart // a guest cart merges into the customer's on sign-in
      _ <- authModalOpen.set(false)
      // The configurator, the route's data and the orders follow the new session by themselves.
      _ <- refreshCheckout(_.applyAccountPrefill(this))
      name = result.session.displayName
      msg <- result.droppedCartLines match
        case Nil     => i18n.now("auth-welcome-toast", Dict("name" -> name))
        case dropped => i18n.now("auth-welcome-dropped-toast", Dict("name" -> name, "count" -> dropped.size.toString))
      _ <- showToast(msg)
    yield ()

  def signOut: Unit < Async =
    for
      tok   <- sessionToken
      guest <- client.logout(tok)
      _     <- adoptSession(guest)
      _     <- cart.set(None)
      _     <- orders.set(Nil)
      _     <- orderArtworks.set(Map.empty)
      _     <- paymentModal.set(None)
      _     <- assistant.fold(Kyo.unit)(_.clear) // the conversation is in memory only and ends with the sign-in
      _     <- refreshCheckout(_.refreshPreview(this))
      msg   <- i18n.now("auth-signed-out-toast")
      _     <- showToast(msg)
    yield ()

  /** Refreshes the open checkout (after the session changed) without awaiting it. A late result only touches that
    * checkout session, which a new checkout replaces.
    */
  private def refreshCheckout(f: CheckoutSession => Unit < Async): Unit < Sync =
    route.get.map {
      case AppRoute.Checkout(_) => checkoutSession.get.map(_.fold(Kyo.unit)(open => loaders.spawn(f(open))))
      case _                    => Kyo.unit
    }

  /** Reloads the signed-in customer's orders (and their artworks) in the background. */
  def refreshOrders: Unit < Sync =
    ordersReload.updateAndGet(_ + 1).unit

  private def loadOrders(key: (Option[SessionToken], Int)): Unit < Async =
    key match
      case (None, _)        => orders.set(Nil).andThen(orderArtworks.set(Map.empty))
      case (_, 0)           => Kyo.unit // not asked for yet
      case (Some(token), _) =>
        Abort.run[StorefrontError](client.listMyOrders(token)).map {
          case Result.Success(list) =>
            for
              _        <- orders.set(list)
              artPairs <- Async.foreach(list, StorefrontState.PresetLoadConcurrency) { ord =>
                Abort.run[StorefrontError](client.listOrderArtworks(token, OrderAccess.Mine(ord.id))).map {
                  case Result.Success(arts) => ord.id -> arts
                  case _                    => ord.id -> Nil
                }
              }
              _ <- orderArtworks.set(artPairs.toMap)
            yield ()
          case _ =>
            orders.set(Nil).andThen(orderArtworks.set(Map.empty))
        }

  /** Loads the guest order a link opens (with its artworks). A reload keeps the shown order until it is replaced. */
  private def loadLinkedOrder(key: Option[OrderAccessKey], token: SessionToken): Unit < Async =
    key match
      case None    => linkedOrder.set(LinkedOrder.Loading)
      case Some(k) =>
        val access = OrderAccess.Link(k)
        val loaded = client.getOrder(token, access).map { order =>
          client.listOrderArtworks(token, access).map(LinkedOrder.Loaded(k, order, _))
        }
        Abort.run[StorefrontError](loaded).map {
          case Result.Success(view)                                                       => linkedOrder.set(view)
          case Result.Failure(StorefrontError.OrderFailure(OrderError.OrderLinkNotFound)) =>
            linkedOrder.set(LinkedOrder.NotFound)
          case Result.Failure(err) => linkedOrder.set(LinkedOrder.Failed(err.message))
          case Result.Panic(ex)    => linkedOrder.set(LinkedOrder.Failed(Option(ex.getMessage).getOrElse("Error")))
        }

  /** Replaces `updated` wherever it is shown (order history, the linked guest order). */
  private def showUpdatedOrder(updated: OrderView): Unit < Sync =
    orders
      .updateAndGet(_.map(o => if o.id == updated.id then updated else o))
      .andThen(linkedOrder.updateAndGet {
        case LinkedOrder.Loaded(k, o, arts) if o.id == updated.id => LinkedOrder.Loaded(k, updated, arts)
        case other                                                => other
      })
      .unit

  /** Links the guest order of `key` to the signed-in customer's account, opens their account (with the order
    * now in their history) and announces the link.
    */
  def linkGuestOrderToAccount(key: OrderAccessKey): Unit < Async =
    for
      tok <- sessionToken
      _   <- Abort.run[StorefrontError](client.linkGuestOrderToAccount(tok, key)).flatMap {
        case Result.Success(linked) =>
          for
            _   <- paymentModal.set(None)
            _   <- openAccount
            msg <- i18n.now("order-link-linked-toast", Dict("number" -> linked.orderNumber.value))
            _   <- showToast(msg)
          yield ()
        case Result.Failure(err) => showToast(err.message)
        case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Error"))
      }
    yield ()

  /** Saves the signed-in customer's addresses, reports it in a toast and returns whether they were saved. */
  def updateMyAddresses(
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int]
  ): Boolean < Async =
    for
      sessOpt <- authSession.current
      saved   <- sessOpt match
        case None       => Kyo.lift(false)
        case Some(sess) =>
          Abort
            .run[StorefrontError](
              client.updateMyAddresses(sess.token, billingAddress, shippingAddresses, defaultShippingIndex)
            )
            .flatMap {
              case Result.Success(updated) =>
                for
                  _   <- session.updateAndGet(_.copy(customer = Some(updated))).unit
                  msg <- i18n.now("account-addresses-saved")
                  _   <- showToast(msg)
                yield true
              case Result.Failure(err) => showToast(err.message).andThen(false)
              case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Error")).andThen(false)
            }
    yield saved

  def openPaymentInstructions(order: OrderView, access: OrderAccess): Unit < Async =
    sessionToken.map { token =>
      Abort.run[StorefrontError](client.getOrderPaymentInstructions(token, access)).flatMap {
        case Result.Success(instr) => paymentModal.set(Some((order, instr)))
        case Result.Failure(err)   => showToast(err.message)
        case Result.Panic(ex)      => showToast(Option(ex.getMessage).getOrElse("Error"))
      }
    }

  def closePaymentInstructions: Unit < Sync =
    paymentModal.set(None)

  def notifyLinkCopied(url: String): Unit < Async =
    i18n.now("cfg-artwork-link-copied").flatMap(showToast)

  // ── Assistant ──────────────────────────────────────────────────────────────

  /** "Apply to configurator" on an assistant proposal: loads it into the builder, after a confirmation when that would
    * replace the shopper's own changes. Adding it to the basket stays the configurator's button.
    */
  def applyAssistantProposal(proposal: AssistantProposal): Unit < Async =
    assistant match
      case None       => Kyo.unit
      case Some(chat) =>
        configurator.hasUserEdits.map { edited =>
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
                  tone = ButtonTone.Warning,
                  onConfirm = _ => loadAssistantProposal(proposal)
                )
              )
            yield ()
        }

  private def loadAssistantProposal(proposal: AssistantProposal): Unit < Async =
    for
      _   <- navigate(AppRoute.Builder(Some(proposal.cmd.categoryId)))
      _   <- configurator.applyProposal(proposal.cmd, proposal.speed)
      _   <- assistant.fold(Kyo.unit)(_.close)
      msg <- i18n.now("assistant-applied-toast")
      _   <- showToast(msg)
    yield ()

  // ── Shopping Cart ──────────────────────────────────────────────────────────

  /** Loads the session's cart (`None` until something is added). A failed load keeps the cart shown and reports. */
  def refreshCart: Unit < Async =
    cartOp(client.getCart).unit

  /** Runs a cart operation for the session; stores the resulting cart (`None` = no cart) or the error. Returns whether
    * it succeeded.
    */
  private def cartOp(op: SessionToken => Option[CartView] < (Async & Abort[StorefrontError])): Boolean < Async =
    sessionToken.map(tok => Abort.run[StorefrontError](op(tok))).map(adoptCart)

  private def adoptCart(result: Result[StorefrontError, Option[CartView]]): Boolean < Sync = result match
    case Result.Success(updated) => cart.set(updated).andThen(cartError.set(None)).andThen(true)
    case Result.Failure(err)     => cartError.set(Some(err.message)).andThen(false)
    case Result.Panic(ex)        => cartError.set(Some(Option(ex.getMessage).getOrElse("Cart error"))).andThen(false)

  /** The configurator's main action: saves an edited cart line, otherwise adds the draft as a new line. */
  def addDraftToCart(d: DraftConfig): Boolean < Async =
    configurator.lineMode.get.flatMap {
      case Some(CartLineMode.Edit(lineId, returnTo)) => saveEditedCartLine(d, lineId, returnTo)
      case _                                         => addNewCartLine(d)
    }

  /** Re-opens a cart line in the configurator to change it (`returnTo`: where saving leads). */
  def editCartLine(lineId: OrderLineId, returnTo: CartLineReturn = CartLineReturn.CartDrawer): Unit < Async =
    openCartLine(lineId, CartLineMode.Edit(lineId, returnTo))

  /** Opens a copy of a cart line in the configurator, to add a slight alternative of it as a new line. */
  def copyCartLine(lineId: OrderLineId): Unit < Async =
    openCartLine(lineId, CartLineMode.Copy(lineId))

  private def openCartLine(lineId: OrderLineId, mode: CartLineMode): Unit < Async =
    for
      tok <- sessionToken
      res <- Abort.run[StorefrontError](client.getCartLineConfiguration(tok, lineId))
      _   <- res match
        case Result.Success(cfg) =>
          for
            _ <- cartDrawerOpen.set(false)
            _ <- navigate(AppRoute.Builder(Some(cfg.cmd.categoryId)))
            _ <- configurator.loadCartLine(cfg, mode)
          yield ()
        case Result.Failure(err) => showToast(err.message)
        case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Cart error"))
    yield ()

  private def saveEditedCartLine(d: DraftConfig, lineId: OrderLineId, returnTo: CartLineReturn): Boolean < Async =
    for
      _    <- cartError.set(None)
      cmd  <- configurator.buildConfigureCmd(d)
      cur  <- currency.get
      tok  <- sessionToken
      note <- configurator.currentProductionNote
      res  <- Abort.run[StorefrontError](
        client.updateCartLineConfiguration(tok, lineId, cmd, cur, d.speed, d.artworks.view.mapValues(_.id).toMap, note)
      )
      ok <- res match
        case Result.Success(updated) =>
          for
            _   <- cart.set(Some(updated))
            _   <- configurator.clearDraftArtworks
            msg <- i18n.now("cart-line-updated-toast")
            _   <- showToast(msg)
            _   <- returnTo match
              case CartLineReturn.CartDrawer => cartDrawerOpen.set(true)
              case CartLineReturn.Checkout   => returnToCartCheckout
          yield true
        case Result.Failure(err) => showToast(err.message).andThen(false)
        case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Cart error")).andThen(false)
    yield ok

  /** Back to the cart checkout the shopper left to edit a line, keeping what they already filled in. */
  private def returnToCartCheckout: Unit < Async =
    val target = AppRoute.Checkout(CheckoutSource.FromCart)
    checkoutSession.get.flatMap {
      case Some(open) if open.source == CheckoutSource.FromCart =>
        route.set(target).andThen(onRouteChange(target)).andThen(open.refreshPreview(this))
      case _ => navigate(target)
    }

  /** Adds `d` as a new cart line (opening the cart drawer); returns whether it succeeded. `fromConfigurator` is false
    * for a preset added straight from a product page, which must leave the configurator's draft alone.
    */
  private def addNewCartLine(d: DraftConfig, fromConfigurator: Boolean = true): Boolean < Async =
    for
      _   <- cartError.set(None)
      cmd <- configurator.buildConfigureCmd(d)
      cur <- currency.get
      tok <- sessionToken
      artIds = d.artworks.view.mapValues(_.id).toMap
      note <- if fromConfigurator then configurator.currentProductionNote else Kyo.lift(None)
      res  <- Abort.run[StorefrontError](
        client.addConfiguredProductToCart(tok, cmd, cur, d.speed, Quantity.one, artIds, note)
      )
      ok <- res match
        case Result.Success(updated) =>
          for
            _   <- cart.set(Some(updated))
            _   <- if fromConfigurator then configurator.clearDraftArtworks else Kyo.unit
            _   <- cartDrawerOpen.set(true)
            msg <- i18n.now("cfg-added-toast")
            _   <- showToast(msg)
          yield true
        case Result.Failure(err) =>
          showToast(err.message).andThen(false)
        case Result.Panic(ex) =>
          showToast(Option(ex.getMessage).getOrElse("Cart error")).andThen(false)
    yield ok

  def addPresetToCart(categoryId: CategoryId, presetId: PresetId): Unit < Async =
    presetDraft(categoryId, presetId).flatMap {
      case None        => Kyo.unit
      case Some(draft) => addNewCartLine(draft, fromConfigurator = false).unit
    }

  /** Starts a "buy now" checkout. Sends only the configuration; the backend re-prices it on every checkout call. */
  def startQuickOrder(d: DraftConfig): Unit < Async =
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

  def startPresetQuickOrder(categoryId: CategoryId, presetId: PresetId): Unit < Async =
    presetDraft(categoryId, presetId).flatMap {
      case None        => Kyo.unit
      case Some(draft) => startQuickOrder(draft)
    }

  def startCartCheckout: Unit < Async =
    cart.get.flatMap {
      case Some(c) if c.lines.nonEmpty =>
        for
          _ <- cartDrawerOpen.set(false)
          _ <- navigate(AppRoute.Checkout(CheckoutSource.FromCart))
        yield ()
      case _ => Kyo.unit
    }

  def updateCartLineCopies(lineId: OrderLineId, copies: Int): Unit < Async =
    if copies < 1 then removeCartLine(lineId)
    else cartOp(client.updateCartLineCopies(_, lineId, Quantity.unsafe(copies)).map(Some(_))).unit

  /** Saves an order line's production instructions (allowed until the order is accepted). */
  def updateOrderLineProductionNote(access: OrderAccess, lineId: OrderLineId, note: Option[String]): Boolean < Async =
    sessionToken.map { token =>
      Abort.run[StorefrontError](client.updateOrderLineProductionNote(token, access, lineId, note)).flatMap {
        case Result.Success(updated) =>
          for
            _   <- showUpdatedOrder(updated)
            msg <- i18n.now("note-production-saved")
            _   <- showToast(msg)
          yield true
        case Result.Failure(err) => showToast(err.message).andThen(false)
        case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Error")).andThen(false)
      }
    }

  def removeCartLine(lineId: OrderLineId): Unit < Async =
    cartOp(client.removeCartLine(_, lineId)).flatMap(ok =>
      if ok then configurator.onCartLineRemoved(lineId) else Kyo.unit
    )

  def clearCart: Unit < Async =
    for
      lines <- cart.get.map(_.toList.flatMap(_.lines.map(_.lineId)))
      ok    <- cartOp(client.clearCart(_).as(None))
      _     <- if ok then Kyo.foreachDiscard(lines)(configurator.onCartLineRemoved) else Kyo.unit
    yield ()

  /** Applies a promo code to the cart. Returns why the code is not accepted, for the field it was typed in; other errors
    * show as the cart's.
    */
  def applyCartPromo(code: String): Option[FieldIssue] < Async =
    val trimmed = code.trim
    if trimmed.isEmpty then None
    else
      sessionToken.map(tok => Abort.run[StorefrontError](client.applyCartPromo(tok, trimmed))).map {
        case Result.Failure(err) if ServerIssues.promo(err).isDefined => ServerIssues.promo(err)
        case other                                                    => adoptCart(other.map(Some(_))).andThen(None)
      }

  def removeCartPromo: Unit < Async =
    cartOp(client.removeCartPromo).unit

  def onOrderPlaced(source: CheckoutSource): Unit < Async =
    for
      _ <- source match
        case CheckoutSource.FromCart => cart.set(None)
        case _                       => Kyo.unit
      _ <- refreshOrders
    yield ()

  def showToast(msg: String): Unit < Sync =
    toast.show(msg)

  def dismissToast: Unit < Sync =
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

  def init(
      client: StorefrontFacade,
      i18n: AppI18n[Language],
      initialCurrency: Currency = Currency.CZK,
      initialRoute: AppRoute = AppRoute.Catalog,
      onRouteChange: AppRoute => Unit < Sync = _ => Kyo.unit,
      onLanguagePersist: Language => Unit < Sync = _ => Kyo.unit,
      theme: Option[mpbuilder.ui.kit.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise a new guest session starts. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: SessionToken => Unit < Sync = _ => Kyo.unit,
      demoOtpCode: OtpChallengeId => Option[OtpCode] < Async = _ => None,
      /** The assistant behind the chat; `None` shows no chat. */
      assistant: Option[AssistantSetup] = None
  )(
      /** Sends picked files to `client` (in-process for the static demo, HTTP against the API server). */
      uploads: UploadTransport,
      blobLinks: BlobLinks
  )(using Frame): StorefrontState < (Async & Scope) =
    for
      themeCtl <- theme.fold(mpbuilder.ui.kit.theme.ThemeController.init())(t => Sync.defer(t))
      // Independent boot round-trips run concurrently (catalog ∥ listings ∥ session → cart), so the first paint
      // waits for the slowest one rather than their sum.
      boot <- Async.zip(client.getCatalog, client.listShowcaseListings, resumeSessionWithCart(client, savedSession))
      (catalog, listings, (resumed, savedCart)) = boot
      catalogRef   <- Signal.initRef(catalog)
      listingsRef  <- Signal.initRef(listings.sortBy(_.sortOrder))
      routeRef     <- Signal.initRef[AppRoute](initialRoute)
      curRef       <- Signal.initRef[Currency](initialCurrency)
      _            <- onSessionPersist(resumed.token)
      sessionRef   <- Signal.initRef(resumed)
      cartRef      <- Signal.initRef[Option[CartView]](savedCart)
      drawerRef    <- Signal.initRef(false)
      authModal    <- Signal.initRef(false)
      mobileMenu   <- Signal.initRef(false)
      toastRef     <- ToastState.init()
      presetsRef   <- Signal.initRef(Map.empty[PresetId, QuoteStatus])
      presetQtyRef <- Signal.initRef(Map.empty[PresetId, Quantity])
      presetSpdRef <- Signal.initRef(Map.empty[PresetId, ManufacturingSpeed])
      presetMatRef <- Signal.initRef(Map.empty[PresetId, PriceMatrixStatus])
      ordersRef    <- Signal.initRef(List.empty[OrderView])
      artRef       <- Signal.initRef(Map.empty[OrderId, List[mpbuilder.artwork.ArtworkSubmissionView]])
      linkedRef    <- Signal.initRef[LinkedOrder](LinkedOrder.Loading)
      payModalRef  <- Signal.initRef[Option[(OrderView, PaymentInstructions)]](None)
      artPrevH     <- ArtworkComponents.PreviewModal.Handle.make(blobLinks)
      draftUps     <- FileUploads.init[ComponentKey, DraftArtworkSlot](_.key)
      orderUps     <- FileUploads.init[OrderArtworkSlot, OrderArtworkSlot](identity)
      cartErrRef   <- Signal.initRef[Option[String]](None)
      checkoutRef  <- Signal.initRef[Option[CheckoutSession]](None)
      noteEdH      <- ProductionNoteEditor.Handle.make
      loaders      <- Loaders.init
      catReload    <- Signal.initRef(0)
      catRev       <- Signal.initRef(0)
      ordReload    <- Signal.initRef(if initialRoute == AppRoute.Account then 1 else 0)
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
        sessionToken = sessionRef.map(s => Some(s.token)),
        initialCategoryId = initCatOpt,
        initialPresetId = initPreset,
        loaders = Present(loaders)
      )
      chat <- assistant match
        case Some(config) =>
          AssistantController.init(config, loaders, sessionRef, curRef, i18n, routeRef, ctrl).map(Some(_))
        case None => Kyo.lift(Option.empty[AssistantController])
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
        case _                         => Kyo.unit
      // Route data, orders & quotes load in the background: the UI mounts (showing loading states) without them.
      _ <- state.startLoaders
    yield state

  /** Resumes (or starts) the shopper session and loads its cart. A freshly started session has an empty cart, so
    * the cart round-trip only happens when a saved session was actually resumed.
    */
  private def resumeSessionWithCart(
      client: StorefrontFacade,
      saved: Option[SessionToken]
  ): (ShopperSession, Option[CartView]) < Async =
    resumeOrStartSession(client, saved).map { session =>
      val withCart: (ShopperSession, Option[CartView]) < Async =
        if saved.contains(session.token) then
          Abort.run[StorefrontError](client.getCart(session.token)).map(r => (session, r.toMaybe.toOption.flatten))
        else (session, None)
      withCart
    }

  private def resumeOrStartSession(client: StorefrontFacade, saved: Option[SessionToken]): ShopperSession < Async =
    saved match
      case None        => client.startSession
      case Some(token) =>
        Abort.run[StorefrontError](client.currentSession(token)).map {
          case Result.Success(s) => Kyo.lift(s)
          case _                 => client.startSession
        }
