package mpbuilder.ui.storefront

import kyo.*
import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.components.{ArtworkComponents, BrowserPickedFile, PriceMatrixStatus, ProductionNoteEditor, ToastState}
import mpbuilder.ui.configurator.*
import mpbuilder.ui.i18n.AppI18n
import mpbuilder.ui.task.BackgroundTasks

enum AppRoute:
  case Catalog
  case ProductDetail(categoryId: CategoryId)
  case Builder(categoryId: Option[CategoryId] = None, presetId: Option[PresetId] = None)
  case Checkout(source: CheckoutSource)
  case Account

object AppRoute:
  def toHash(route: AppRoute): String = route match
    case Catalog               => "#/catalog"
    case ProductDetail(catId)  => s"#/product/${catId.value}"
    case Builder(Some(c), Some(p)) => s"#/builder/${c.value}/${p.value}"
    case Builder(Some(c), None)    => s"#/builder/${c.value}"
    case Builder(None, _)          => "#/builder"
    case Checkout(_)           => "#/checkout"
    case Account               => "#/account"

  def fromHash(hash: String): Option[AppRoute] =
    val clean = hash.stripPrefix("#").stripPrefix("/")
    clean.split("/").toList.filter(_.nonEmpty) match
      case Nil | List("catalog")            => Some(Catalog)
      case List("product", catId)           => Some(ProductDetail(CategoryId.unsafe(catId)))
      case List("builder")                  => Some(Builder(None, None))
      case List("builder", catId)           => Some(Builder(Some(CategoryId.unsafe(catId)), None))
      case List("builder", catId, presetId) => Some(Builder(Some(CategoryId.unsafe(catId)), Some(PresetId.unsafe(presetId))))
      case List("account")                  => Some(Account)
      case _                                => None

/** Background load slots of the storefront (each one latest-wins, see [[BackgroundTasks]]). */
enum StorefrontTask derives CanEqual:
  /** The data of the route shown: product-detail preset quotes & matrices, checkout prefill. */
  case RouteData
  case Catalog
  case Orders
  /** Re-pricing of one product-detail preset after its quantity / speed changed. */
  case PresetQuote(presetId: PresetId)

/** Reactive storefront coordinator holding navigation, currency, auth, cart, configurator & account state. */
final class StorefrontState(
    val client: StorefrontFacade,
    /** Demo only: the generated OTP code, so the static showcase can display it (`None` against a real server). */
    val demoOtpCode: OtpChallengeId => Option[OtpCode] < Async,
    val catalogRef: SignalRef[ProductCatalog],
    val listingsRef: SignalRef[List[ShowcaseListing]],
    val i18n: AppI18n,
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
    val theme: mpbuilder.ui.theme.ThemeController,
    /** Network loads forked out of event handlers (Kyo UI runs handlers one at a time on a single drain fiber). */
    private val tasks: BackgroundTasks[StorefrontTask],
):

  /** Waits until every background load (route data, catalog, orders, configurator quotes) has settled. */
  def settled: Unit < Async =
    tasks.settled.andThen(configurator.settled).andThen(tasks.settled)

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
      _ <- mobileMenuOpen.set(false)
      _ <- next match
             case AppRoute.Checkout(source) =>
               CheckoutSession.init(this, source).flatMap(s => checkoutSession.set(Some(s)))
             case _ => Kyo.unit
      _ <- route.set(next)
      _ <- if syncHash then onRouteChange(next) else Kyo.unit
      _ <- next match
             case AppRoute.ProductDetail(_) => presetQuantities.set(Map.empty).andThen(presetSpeeds.set(Map.empty))
             // Entering the builder starts a fresh product; re-entering the route already shown (the hash echo of
             // a navigation, or a cart line just loaded into it) keeps the draft.
             case AppRoute.Builder(Some(catId), presetOpt) if prev != next =>
               configurator.clearDraftArtworks.andThen(
                 presetOpt.fold(configurator.selectCategory(catId))(configurator.applyPreset(catId, _))
               )
             case _ => Kyo.unit
      // Route data loads in the background: navigating never waits for the network, and a newer navigation
      // supersedes the previous route's load.
      _ <- loadRouteData(next)
    yield ()

  /** Starts (in the background) loading what `r` shows, superseding the previous route's load. */
  private def loadRouteData(r: AppRoute): Unit < Sync =
    r match
      case AppRoute.ProductDetail(catId) => refreshPresetQuotes(catId)
      case AppRoute.Account              => tasks.cancel(StorefrontTask.RouteData).andThen(refreshOrders)
      case _                             => tasks.cancel(StorefrontTask.RouteData)

  /** Reloads the current route's data after a change it depends on (language, currency, session, catalog). */
  private def reloadRouteData: Unit < Sync =
    route.get.map(loadRouteData)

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
      _ <- configurator.recompute
      _ <- reloadRouteData
    yield ()

  def setCurrency(cur: Currency): Unit < Async =
    for
      prev <- currency.get
      _ <- if prev == cur then Kyo.unit
           else
             for
               // The cart keeps its currency (carts are single-currency); new lines in another one are rejected
               _ <- currency.set(cur)
               _ <- configurator.recompute
               _ <- reloadRouteData
             yield ()
    yield ()

  // ── Live Catalog & Preset Quotes (Product Detail View) ─────────────────────

  /** Reloads the catalog & listings in the background, then the current route's data. */
  def refreshCatalog: Unit < Sync =
    tasks.start(StorefrontTask.Catalog) { run =>
      for
        cat  <- client.getCatalog
        list <- client.listShowcaseListings
        _ <- run.publish {
               for
                 _ <- catalogRef.set(cat)
                 _ <- listingsRef.set(list.sortBy(_.sortOrder))
                 _ <- configurator.updateCatalog(cat)
                 _ <- reloadRouteData
               yield ()
             }
      yield ()
    }

  /** Marks the product's presets as loading and prices them in the background (superseding a previous load). */
  def refreshPresetQuotes(categoryId: CategoryId): Unit < Sync =
    catalogRef.get.map { catalog =>
      catalog.categories.get(categoryId).filter(_.enabled) match
        case None =>
          tasks.cancel(StorefrontTask.RouteData).andThen(presetQuotes.set(Map.empty)).andThen(presetMatrices.set(Map.empty))
        case Some(cat) =>
          val available = cat.presets.filter(ConfiguratorController.isPresetAvailable(_, catalog))
          for
            _ <- presetQuotes.set(available.map(p => p.id -> QuoteStatus.Loading).toMap)
            _ <- presetMatrices.set(available.map(p => p.id -> PriceMatrixStatus.Loading).toMap)
            _ <- tasks.start(StorefrontTask.RouteData)(loadPresetQuotes(cat, available, _))
          yield ()
    }

  /** Prices the presets concurrently, publishing each quote as it arrives; the (heavier, below-the-fold) price
    * matrices follow once every quote is in.
    */
  private def loadPresetQuotes(cat: ProductCategory, presets: List[CategoryPreset], run: BackgroundTasks.Run): Unit < Async =
    for
      qtys   <- presetQuantities.get
      speeds <- presetSpeeds.get
      _ <- Async.foreachDiscard(presets, StorefrontState.PresetLoadConcurrency) { preset =>
             val qty   = qtys.get(preset.id)
             val speed = speeds.getOrElse(preset.id, ManufacturingSpeed.Standard)
             quotePreset(cat.id, preset, qty, speed).map(status => run.publish(publishPresetQuote(preset.id, qty, speed, status)))
           }
      _ <- Async.foreachDiscard(presets, StorefrontState.PresetLoadConcurrency) { preset =>
             quotePresetMatrix(cat, preset).map(status => run.publish(presetMatrices.updateAndGet(_.updated(preset.id, status)).unit))
           }
    yield ()

  /** Stores a preset quote unless the shopper has since picked another quantity / speed for it (out-of-order guard). */
  private def publishPresetQuote(
      presetId: PresetId,
      qty: Option[Quantity],
      speed: ManufacturingSpeed,
      status: QuoteStatus,
  ): Unit < Sync =
    for
      latestQ <- presetQuantities.get
      latestS <- presetSpeeds.get
      current = latestQ.get(presetId) == qty && latestS.getOrElse(presetId, ManufacturingSpeed.Standard) == speed
      _ <- if current then presetQuotes.updateAndGet(_.updated(presetId, status)).unit else Kyo.unit
    yield ()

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
      speed: ManufacturingSpeed,
  ): Unit < Async =
    findAvailablePreset(categoryId, presetId).flatMap {
      case None => Kyo.unit
      case Some((_, preset)) =>
        for
          _ <- presetQuantities.updateAndGet(_.updated(presetId, qty)).unit
          _ <- presetSpeeds.updateAndGet(_.updated(presetId, speed)).unit
          _ <- presetQuotes.updateAndGet(_.updated(presetId, QuoteStatus.Loading)).unit
          _ <- tasks.start(StorefrontTask.PresetQuote(presetId)) { run =>
                 quotePreset(categoryId, preset, Some(qty), speed)
                   .map(status => run.publish(publishPresetQuote(presetId, Some(qty), speed, status)))
               }
        yield ()
    }

  private def quotePresetMatrix(cat: ProductCategory, preset: CategoryPreset): PriceMatrixStatus < Async =
    for
      cur <- currency.get
      tok <- sessionToken.map(Some(_))
      d    = ConfiguratorController.draftFromPreset(cat, preset)
      cmd <- configurator.buildConfigureCmd(d)
      tiers = PriceMatrixTiers.forAnchor(preset.defaultSpecs.quantity.value)
      res <- Abort.run[StorefrontError](client.quotePriceMatrix(cmd, tiers, cur, tok, promoCode = None))
    yield ConfiguratorController.matrixStatusOf(res, "preset-matrix")

  private def quotePreset(
      categoryId: CategoryId,
      preset: CategoryPreset,
      qty: Option[Quantity],
      speed: ManufacturingSpeed,
  ): QuoteStatus < Async =
    for
      cur  <- currency.get
      tok  <- sessionToken.map(Some(_))
      lang <- i18n.currentLanguage
      status <- Abort
                  .run[StorefrontError](
                    client.pricePreset(
                      categoryId = categoryId,
                      presetId = preset.id,
                      currency = cur,
                      speed = speed,
                      specsOverride = qty.filter(_ != preset.defaultSpecs.quantity).map(q => preset.defaultSpecs.copy(quantity = q)),
                      sessionToken = tok,
                      lang = lang,
                    )
                  )
    yield ConfiguratorController.quoteStatusOf(status, "preset-quote")

  private def findAvailablePreset(categoryId: CategoryId, presetId: PresetId): Option[(ProductCategory, CategoryPreset)] < Async =
    catalogRef.get.map { catalog =>
      catalog.categories
        .get(categoryId)
        .filter(_.enabled)
        .flatMap(cat => cat.presets.find(p => p.id == presetId && ConfiguratorController.isPresetAvailable(p, catalog)).map(cat -> _))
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
      _ <- configurator.recompute
      r <- route.get
      _ <- r match
             case AppRoute.Checkout(_) => refreshCheckout(_.applyAccountPrefill(this))
             case other                => loadRouteData(other)
      name = result.session.displayName
      msg <- result.droppedCartLines match
               case Nil     => i18n.now("auth-welcome-toast", Dict("name" -> name))
               case dropped => i18n.now("auth-welcome-dropped-toast", Dict("name" -> name, "count" -> dropped.size.toString))
      _   <- showToast(msg)
    yield ()

  def signOut: Unit < Async =
    for
      tok   <- sessionToken
      guest <- client.logout(tok)
      _     <- adoptSession(guest)
      _ <- cart.set(None)
      _ <- orders.set(Nil)
      _ <- orderArtworks.set(Map.empty)
      _ <- paymentModal.set(None)
      _ <- configurator.recompute
      r <- route.get
      _ <- r match
             case AppRoute.Checkout(_) => refreshCheckout(_.refreshPreview(this))
             case other                => loadRouteData(other)
      msg <- i18n.now("auth-signed-out-toast")
      _   <- showToast(msg)
    yield ()

  /** Refreshes the open checkout (after the session changed) in the background. */
  private def refreshCheckout(f: CheckoutSession => Unit < Async): Unit < Sync =
    checkoutSession.get.map {
      case None       => tasks.cancel(StorefrontTask.RouteData)
      case Some(open) => tasks.start(StorefrontTask.RouteData)(run => run.isCurrent.map(ok => if ok then f(open) else Kyo.unit))
    }

  /** Reloads the signed-in customer's orders (and their artworks) in the background. */
  def refreshOrders: Unit < Sync =
    tasks.start(StorefrontTask.Orders)(loadOrders)

  private def loadOrders(run: BackgroundTasks.Run): Unit < Async =
    authSession.current.map {
      case None => run.publish(orders.set(Nil).andThen(orderArtworks.set(Map.empty)))
      case Some(sess) =>
        Abort.run[StorefrontError](client.listMyOrders(sess.token)).map {
          case Result.Success(list) =>
            for
              _ <- run.publish(orders.set(list))
              artPairs <- Async.foreach(list, StorefrontState.PresetLoadConcurrency) { ord =>
                            Abort.run[StorefrontError](client.listOrderArtworks(sess.token, ord.id)).map {
                              case Result.Success(arts) => ord.id -> arts
                              case _                    => ord.id -> Nil
                            }
                          }
              _ <- run.publish(orderArtworks.set(artPairs.toMap))
            yield ()
          case _ =>
            run.publish(orders.set(Nil).andThen(orderArtworks.set(Map.empty)))
        }
    }

  def updateMyAddresses(
      billingAddress: Address,
      shippingAddresses: List[Address],
      defaultShippingIndex: Option[Int],
  ): Unit < Async =
    for
      sessOpt <- authSession.current
      _ <- sessOpt match
             case None => Kyo.unit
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
                     yield ()
                   case Result.Failure(err) => showToast(err.message)
                   case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Error"))
                 }
    yield ()

  def openPaymentInstructions(order: OrderView): Unit < Async =
    for
      sessOpt <- authSession.current
      _ <- sessOpt match
             case None => Kyo.unit
             case Some(sess) =>
               Abort.run[StorefrontError](client.getOrderPaymentInstructions(sess.token, order.id)).flatMap {
                 case Result.Success(instr) => paymentModal.set(Some((order, instr)))
                 case Result.Failure(err)   => showToast(err.message)
                 case Result.Panic(ex)      => showToast(Option(ex.getMessage).getOrElse("Error"))
               }
    yield ()

  def closePaymentInstructions: Unit < Sync =
    paymentModal.set(None)

  def reuploadOrderArtwork(
      orderId: OrderId,
      artworkId: ArtworkId,
      fileName: NonEmptyString,
  ): Unit < Async =
    for
      sessOpt <- authSession.current
      _ <- sessOpt match
             case None => Kyo.unit
             case Some(sess) =>
               Abort
                 .run[StorefrontError](
                   client.reuploadOrderArtwork(
                     sessionToken = sess.token,
                     orderId = orderId,
                     artworkId = artworkId,
                     fileName = fileName,
                     resolutionDpi = 300,
                     bleedMm = 3,
                     colorSpace = mpbuilder.artwork.ColorSpace.CMYK,
                   )
                 )
                 .flatMap {
                   case Result.Success(_) =>
                     for
                       _   <- refreshOrders
                       msg <- i18n.now("account-artwork-reuploaded")
                       _   <- showToast(msg)
                     yield ()
                   case Result.Failure(err) => showToast(err.message)
                   case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Error"))
                 }
    yield ()

  def uploadOrderLineArtwork(
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      expectedTrim: Dimension2D,
      expectedPages: Option[Int],
      file: BrowserPickedFile,
  ): Unit < Async =
    for
      sessOpt <- authSession.current
      _ <- sessOpt match
             case None => Kyo.unit
             case Some(sess) =>
               val payload = ArtworkComponents.toUploadPayload(file, expectedTrim, expectedPages)
               Abort
                 .run[StorefrontError](
                   client.uploadOrderLineArtwork(sess.token, orderId, lineIndex, componentKey, payload)
                 )
                 .flatMap {
                   case Result.Success(_) =>
                     for
                       _   <- refreshOrders
                       msg <- i18n.now("account-artwork-uploaded")
                       _   <- showToast(msg)
                     yield ()
                   case Result.Failure(err) => showToast(err.message)
                   case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Error"))
                 }
    yield ()

  def reuploadOrderArtworkFile(
      orderId: OrderId,
      artworkId: ArtworkId,
      expectedTrim: Dimension2D,
      expectedPages: Option[Int],
      file: BrowserPickedFile,
  ): Unit < Async =
    for
      sessOpt <- authSession.current
      _ <- sessOpt match
             case None => Kyo.unit
             case Some(sess) =>
               val payload = ArtworkComponents.toUploadPayload(file, expectedTrim, expectedPages)
               Abort
                 .run[StorefrontError](
                   client.reuploadOrderArtworkPayload(sess.token, orderId, artworkId, payload)
                 )
                 .flatMap {
                   case Result.Success(_) =>
                     for
                       _   <- refreshOrders
                       msg <- i18n.now("account-artwork-reuploaded")
                       _   <- showToast(msg)
                     yield ()
                   case Result.Failure(err) => showToast(err.message)
                   case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Error"))
                 }
    yield ()

  def notifyLinkCopied(url: String): Unit < Async =
    i18n.now("cfg-artwork-link-copied").flatMap(showToast)

  // ── Shopping Cart ──────────────────────────────────────────────────────────

  /** Loads the session's cart (`None` until something is added). A failed load keeps the cart shown and reports. */
  def refreshCart: Unit < Async =
    cartOp(client.getCart).unit

  /** Runs a cart operation for the session; stores the resulting cart (`None` = no cart) or the error. Returns whether
    * it succeeded.
    */
  private def cartOp(op: SessionToken => Option[CartView] < (Async & Abort[StorefrontError])): Boolean < Async =
    sessionToken.map(tok => Abort.run[StorefrontError](op(tok))).map {
      case Result.Success(updated) => cart.set(updated).andThen(cartError.set(None)).andThen(true)
      case Result.Failure(err)     => cartError.set(Some(err.message)).andThen(false)
      case Result.Panic(ex)        => cartError.set(Some(Option(ex.getMessage).getOrElse("Cart error"))).andThen(false)
    }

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
      _ <- res match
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
      res <- Abort.run[StorefrontError](client.addConfiguredProductToCart(tok, cmd, cur, d.speed, Quantity.one, artIds, note))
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
      item  = QuickOrderItem(
                cmd = cmd,
                currency = cur,
                speed = d.speed,
                copies = Quantity.one,
                artworkIds = d.artworks.view.mapValues(_.id).toMap,
                productionNote = note,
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
  def updateOrderLineProductionNote(orderId: OrderId, lineId: OrderLineId, note: Option[String]): Boolean < Async =
    authSession.current.flatMap {
      case None => false
      case Some(sess) =>
        Abort.run[StorefrontError](client.updateMyOrderLineProductionNote(sess.token, orderId, lineId, note)).flatMap {
          case Result.Success(updated) =>
            for
              _   <- orders.updateAndGet(_.map(o => if o.id == updated.id then updated else o)).unit
              msg <- i18n.now("note-production-saved")
              _   <- showToast(msg)
            yield true
          case Result.Failure(err) => showToast(err.message).andThen(false)
          case Result.Panic(ex)    => showToast(Option(ex.getMessage).getOrElse("Error")).andThen(false)
        }
    }

  def removeCartLine(lineId: OrderLineId): Unit < Async =
    cartOp(client.removeCartLine(_, lineId)).flatMap(ok => if ok then configurator.onCartLineRemoved(lineId) else Kyo.unit)

  def clearCart: Unit < Async =
    for
      lines <- cart.get.map(_.toList.flatMap(_.lines.map(_.lineId)))
      ok    <- cartOp(client.clearCart(_).as(None))
      _     <- if ok then Kyo.foreachDiscard(lines)(configurator.onCartLineRemoved) else Kyo.unit
    yield ()

  def applyCartPromo(code: String): Unit < Async =
    val trimmed = code.trim
    if trimmed.isEmpty then Kyo.unit
    else cartOp(client.applyCartPromo(_, trimmed).map(Some(_))).unit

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

  def init(
      client: StorefrontFacade,
      i18n: AppI18n,
      initialCurrency: Currency = Currency.CZK,
      initialRoute: AppRoute = AppRoute.Catalog,
      onRouteChange: AppRoute => Unit < Sync = _ => Kyo.unit,
      onLanguagePersist: Language => Unit < Sync = _ => Kyo.unit,
      theme: Option[mpbuilder.ui.theme.ThemeController] = None,
      /** Token saved by a previous visit; resumed when still valid, otherwise a new guest session starts. */
      savedSession: Option[SessionToken] = None,
      onSessionPersist: SessionToken => Unit < Sync = _ => Kyo.unit,
      demoOtpCode: OtpChallengeId => Option[OtpCode] < Async = _ => None,
  ): StorefrontState < Async =
    for
      themeCtl    <- theme.fold(mpbuilder.ui.theme.ThemeController.init())(t => Sync.defer(t))
      // Independent boot round-trips run concurrently (catalog ∥ listings ∥ session → cart), so the first paint
      // waits for the slowest one rather than their sum.
      boot        <- Async.zip(client.getCatalog, client.listShowcaseListings, resumeSessionWithCart(client, savedSession))
      (catalog, listings, (resumed, savedCart)) = boot
      catalogRef  <- Signal.initRef(catalog)
      listingsRef <- Signal.initRef(listings.sortBy(_.sortOrder))
      routeRef    <- Signal.initRef[AppRoute](initialRoute)
      curRef      <- Signal.initRef[Currency](initialCurrency)
      _           <- onSessionPersist(resumed.token)
      sessionRef  <- Signal.initRef(resumed)
      cartRef     <- Signal.initRef[Option[CartView]](savedCart)
      drawerRef   <- Signal.initRef(false)
      authModal   <- Signal.initRef(false)
      mobileMenu  <- Signal.initRef(false)
      toastRef    <- ToastState.init()
      presetsRef  <- Signal.initRef(Map.empty[PresetId, QuoteStatus])
      presetQtyRef <- Signal.initRef(Map.empty[PresetId, Quantity])
      presetSpdRef <- Signal.initRef(Map.empty[PresetId, ManufacturingSpeed])
      presetMatRef <- Signal.initRef(Map.empty[PresetId, PriceMatrixStatus])
      ordersRef   <- Signal.initRef(List.empty[OrderView])
      artRef      <- Signal.initRef(Map.empty[OrderId, List[mpbuilder.artwork.ArtworkSubmissionView]])
      payModalRef <- Signal.initRef[Option[(OrderView, PaymentInstructions)]](None)
      artPrevH    <- ArtworkComponents.PreviewModal.Handle.make
      cartErrRef  <- Signal.initRef[Option[String]](None)
      checkoutRef <- Signal.initRef[Option[CheckoutSession]](None)
      noteEdH     <- ProductionNoteEditor.Handle.make
      tasks       <- BackgroundTasks.init[StorefrontTask]
      initCatOpt   = initialRoute match
                       case AppRoute.Builder(c, _) => c
                       case AppRoute.ProductDetail(c) => Some(c)
                       case _ => None
      initPreset   = initialRoute match
                       case AppRoute.Builder(_, p) => p
                       case _ => None
      ctrl        <- ConfiguratorController.init(
                       client = client,
                       catalog = catalog,
                       i18n = i18n,
                       currency = curRef,
                       sessionToken = sessionRef.map(s => Some(s.token)),
                       initialCategoryId = initCatOpt,
                       initialPresetId = initPreset,
                     )
      state        = new StorefrontState(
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
                       payModalRef,
                       artPrevH,
                       cartErrRef,
                       checkoutRef,
                       noteEdH,
                       onRouteChange,
                       onLanguagePersist,
                       onSessionPersist,
                       themeCtl,
                       tasks,
                     )
      // Route data loads in the background: the UI mounts (and shows loading states) without waiting for it.
      _ <- initialRoute match
             case AppRoute.Checkout(source) => CheckoutSession.init(state, source).flatMap(s => checkoutRef.set(Some(s)))
             case other                     => state.loadRouteData(other)
    yield state

  /** Resumes (or starts) the shopper session and loads its cart. A freshly started session has an empty cart, so
    * the cart round-trip only happens when a saved session was actually resumed.
    */
  private def resumeSessionWithCart(
      client: StorefrontFacade,
      saved: Option[SessionToken],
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
      case None => client.startSession
      case Some(token) =>
        Abort.run[StorefrontError](client.currentSession(token)).map {
          case Result.Success(s) => Kyo.lift(s)
          case _                 => client.startSession
        }
