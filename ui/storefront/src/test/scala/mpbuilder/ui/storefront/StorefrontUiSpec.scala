package mpbuilder.ui.storefront

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.testkit.Dom
import mpbuilder.ui.kit.reactive.*

import mpbuilder.catalog.*
import mpbuilder.identity.*
import mpbuilder.identity.memory.InMemoryOtpInbox
import mpbuilder.ordering.*
import mpbuilder.sample.{SampleShowcaseRuntime, ShowcaseRuntime}
import mpbuilder.shared.*
import mpbuilder.shared.ByteSize
import mpbuilder.storefront.*
import mpbuilder.ui.kit.components.{LoadingIndicators, NetworkActivity, SplitRatio}
import mpbuilder.ui.shared.components.{CompanyLookup, PriceMatrixView}
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.storefront.assistant.{AssistantRole, AssistantSetup, AssistantStatus, ScriptedAssistant}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations

object StorefrontUiSpec extends ZSpec:

  /** Boots a fresh isolated in-memory SampleShowcaseRuntime for a single test and hands over its storefront. */
  private def withRuntime[A](f: ShowcaseRuntime => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    SampleShowcaseRuntime.make().flatMap(f)

  /** Polls `ref` until it holds a non-empty map (for state a background load is still filling in). */
  private def awaitNonEmpty[K, V](ref: VarRef[Map[K, V]]): UIO[Map[K, V]] =
    ref.get.flatMap(m => if m.nonEmpty then ZIO.succeed(m) else ZIO.sleep(1.millis) *> awaitNonEmpty(ref))

  /** Picks `file` for the configurator's main component and waits for the background upload & claim. */
  private def uploadDraft(
      state: StorefrontState,
      file: mpbuilder.ui.files.BrowserPickedFile
  ): UIO[Option[mpbuilder.artwork.ArtworkSubmissionView]] =
    (state.draftArtworkZone(ComponentKey.Main).pick(file) *> state.settled *> mainUploadState(state))
      .flatMap {
        case mpbuilder.ui.shared.files.UploadState.Done =>
          state.configurator.draft.get.map(_.artworks.get(ComponentKey.Main))
        case _ => ZIO.succeed(Option.empty[mpbuilder.artwork.ArtworkSubmissionView])
      }

  private def mainUploadState(state: StorefrontState): UIO[mpbuilder.ui.shared.files.UploadState] =
    Dom.current(state.draftArtworkZone(ComponentKey.Main).state)

  /** Polls the main component's upload state until `p` holds (a background upload is still running). */
  private def awaitState(state: StorefrontState)(
      p: mpbuilder.ui.shared.files.UploadState => Boolean
  ): UIO[mpbuilder.ui.shared.files.UploadState] =
    mainUploadState(state).flatMap(s => if p(s) then ZIO.succeed(s) else ZIO.sleep(1.millis) *> awaitState(state)(p))

  private def withClient[A](f: StorefrontFacade => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    withRuntime(rt => f(rt.storefront))

  /** A storefront with the scripted demo assistant (no typing delay), as the static demo boots it. */
  private def withAssistant(
      client: StorefrontFacade,
      i18n: AppI18n[Language],
      route: AppRoute = AppRoute.Catalog,
      requiresSignIn: Boolean = false
  ): URIO[Scope, StorefrontState] =
    StorefrontState.init(
      client,
      i18n,
      initialRoute = route,
      assistant = Some(AssistantSetup(ScriptedAssistant(client, typingDelay = Duration.Zero), requiresSignIn))
    )(TestFiles.storefront(client), TestFiles.links)

  private def signInJan(state: StorefrontState, client: StorefrontFacade): IO[StorefrontError, Unit] =
    state.sessionToken
      .flatMap(
        client.loginWithPassword(_, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
      )
      .flatMap(state.completeAuth)

  "Laminar UI Storefront Spec" - {
    "Theme stylesheets emit responsive tablet (960px) and mobile (640px) media queries" in {
      val storefrontCss = StorefrontTheme.pageCss
      assert(storefrontCss.contains("@media (max-width: 960px)"))
      assert(storefrontCss.contains("@media (max-width: 640px)"))
      assert(storefrontCss.contains(".mp-split-layout"))
      assert(storefrontCss.contains(".mp-header"))
      // Compact desktop: the header nav collapses to icon-only buttons
      assert(storefrontCss.contains("@media (max-width: 1200px)") && storefrontCss.contains(".mp-nav-label"))
    }

    "Tablet/phone breakpoint keeps generic split asides visible, hides docked asides, and pins the bottom dock & cart drawer footer" in {
      val css = StorefrontTheme.pageCss
      // Every UI library contributes its own tablet block: check all of them together.
      val tablet = css
        .split("@media")
        .filter(_.startsWith(" (max-width: 960px)"))
        .mkString("@media")
      val asideAt     = tablet.indexOf(".mp-split-aside")
      val dockAsideAt = tablet.indexOf(".mp-dock-aside")
      val dockAt      = tablet.indexOf(".mp-dock{") match { case -1 => tablet.indexOf(".mp-dock "); case i => i }
      assert(asideAt >= 0 && dockAsideAt >= 0 && dockAt >= 0)
      assert(!tablet.substring(asideAt, tablet.indexOf("}", asideAt)).contains("display: none"))
      assert(!tablet.substring(asideAt, tablet.indexOf("}", asideAt)).contains("display:none"))
      assert(tablet.substring(dockAsideAt, tablet.indexOf("}", dockAsideAt)).replace(" ", "").contains("display:none"))
      assert(tablet.substring(dockAt, tablet.indexOf("}", dockAt)).replace(" ", "").contains("position:sticky"))

      // Basket drawer pins header & footer around a scrollable body
      val drawerAt = css.indexOf(".mp-drawer{") match { case -1 => css.indexOf(".mp-drawer "); case i => i }
      val bodyAt   = css.indexOf(".mp-drawer-body")
      val footerAt = css.indexOf(".mp-drawer-footer")
      assert(drawerAt >= 0 && bodyAt >= 0 && footerAt >= 0)
      assert(css.substring(drawerAt, css.indexOf("}", drawerAt)).replace(" ", "").contains("overflow:hidden"))
      assert(css.substring(bodyAt, css.indexOf("}", bodyAt)).replace(" ", "").contains("overflow-y:auto"))
      assert(css.substring(footerAt, css.indexOf("}", footerAt)).replace(" ", "").contains("flex-shrink:0"))
    }

    "Admin link is a plain href (`admin/` in production, `#/admin` in the demo) and the client-side note is demo-only" in {
      withClient { client =>
        for
          appI18n  <- StorefrontTranslations.init(Language.En)
          state    <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          prodUi   <- ZIO.succeed(StorefrontApp.render(state, adminHref = Some("admin/")))
          prodHtml <- Dom.renderHtml(prodUi)
          demoUi   <- ZIO.succeed(StorefrontApp.render(state, adminHref = Some("#/admin"), showDemoNote = true))
          demoHtml <- Dom.renderHtml(demoUi)
          bareUi   <- ZIO.succeed(StorefrontApp.render(state))
          bareHtml <- Dom.renderHtml(bareUi)
          note     <- appI18n.now("footer-static-note")
        yield
          assert(note.startsWith("Running 100% client-side"))
          assert(prodHtml.contains("href=\"admin/\""))
          assert(!prodHtml.contains(note))
          assert(demoHtml.contains("href=\"#/admin\""))
          assert(demoHtml.contains(note))
          assert(!bareHtml.contains("admin/") && !bareHtml.contains("#/admin"))
        end for
      }
    }

    "CartDrawer pins checkout CTA in a dedicated footer and CheckoutView renders a sticky mobile dock with expandable summary" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          catalog <- state.catalogRef.get
          cat    = catalog.categories.values.find(c => c.enabled && c.presets.nonEmpty).get
          preset = cat.presets.head
          _        <- state.addPresetToCart(cat.id, preset.id)
          drawerUi <- ZIO.succeed(CartDrawer.render(state))
          cartHtml <- Dom.renderHtml(drawerUi)
          _        <- appI18n.setLanguage(Language.Cs)
          cartCs   <- Dom.renderHtml(drawerUi)
          _        <- appI18n.setLanguage(Language.En)
          _        <- state.startCartCheckout
          sess     <- state.checkoutSession.get.map(_.get)
          coHtml   <- Dom.renderHtml(CheckoutView.render(state, sess))
          _        <- sess.toggleDock
          coOpen   <- Dom.renderHtml(CheckoutView.render(state, sess))
          _        <- sess.submitOrder(state)
          coErr    <- Dom.renderHtml(CheckoutView.render(state, sess))
          _        <- appI18n.setLanguage(Language.Cs)
          coCs     <- Dom.renderHtml(CheckoutView.render(state, sess))
        yield {
          // Cart drawer structure: pinned header, scrollable body, pinned footer with Checkout CTA
          assert(cartHtml.contains("mp-drawer-grabber"))
          assert(cartHtml.contains("mp-drawer-header"))
          assert(cartHtml.contains("mp-drawer-body"))
          assert(cartHtml.contains("mp-drawer-footer"))
          assert(cartHtml.contains("Proceed to Checkout"))
          assert(cartHtml.indexOf("mp-drawer-body") < cartHtml.indexOf("mp-drawer-footer"))
          assert(cartHtml.indexOf("mp-drawer-footer") < cartHtml.indexOf("Proceed to Checkout"))
          assert(!cartHtml.contains("‹") && !cartHtml.contains("›"))
          assert(cartCs.contains("Přejít k pokladně"))
          assert(!cartCs.contains("‹") && !cartCs.contains("›"))

          // Checkout view: desktop aside uses mp-dock-aside, mobile dock renders Place Order & expands on toggle
          assert(coHtml.contains("mp-split-aside mp-dock-aside"))
          assert(coHtml.contains("mp-dock-bar"))
          assert(coHtml.contains("mp-dock-cta"))
          assert(coHtml.contains("Place Order"))
          assert(!coHtml.contains("mp-dock-sheet"))
          assert(coOpen.contains("mp-dock-sheet"))
          assert(coOpen.contains("mp-dock-backdrop"))
          // Validation error collapses the dock and echoes the alert right above the dock bar
          assert(coErr.contains("mp-dock-error"))
          assert(!coErr.contains("mp-dock-sheet"))
          assert(!coHtml.contains("‹") && !coHtml.contains("›"))
          assert(coCs.contains("Odeslat objednávku"))
          assert(!coCs.contains("‹") && !coCs.contains("›"))
        }
      }
    }

    "AppRoute hash routing round-trips all primary routes" in {
      val catId    = CategoryId.unsafe("business-cards")
      val presetId = PresetId.unsafe("bc-standard")
      val routes   = List(
        AppRoute.Catalog,
        AppRoute.ProductDetail(catId),
        AppRoute.Builder(None, None),
        AppRoute.Builder(Some(catId), None),
        AppRoute.Builder(Some(catId), Some(presetId)),
        AppRoute.Account,
        AppRoute.OrderLink(OrderAccessKey.unsafe("demo-guest-order-0901"))
      )
      assert(routes.forall(r => AppRoute.fromHash(AppRoute.toHash(r)).contains(r)))
      assert(AppRoute.fromHash("").contains(AppRoute.Catalog))
      assert(AppRoute.fromHash("#/").contains(AppRoute.Catalog))
      assert(AppRoute.fromHash("#/order/short").isEmpty, "a malformed order key is no route")
    }

    "i18n bundles render EN and CS cleanly without missing-key markers and switch reactively" in {
      locally {
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          enTitle <- appI18n.now("catalog-hero-title")
          enBrand <- appI18n.now("brand-name")
          _       <- appI18n.setLanguage(Language.Cs)
          csTitle <- appI18n.now("catalog-hero-title")
          csCart  <- appI18n.now("nav-cart")
          lang    <- appI18n.currentLanguage
        yield {
          assert(enBrand == "PrintCraft Studio")
          assert(enTitle.nonEmpty && !enTitle.contains("‹") && !enTitle.contains("›"))
          assert(csTitle.nonEmpty && !csTitle.contains("‹") && !csTitle.contains("›"))
          assert(enTitle != csTitle)
          assert(csCart == "Košík")
          assert(lang == Language.Cs)
        }
      }
    }

    "StorefrontApp renders full catalog in EN and CS with all 15 sample showcase listings" in {
      withClient { client =>
        for
          appI18n  <- StorefrontTranslations.init(Language.En)
          state    <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          ui       <- ZIO.succeed(StorefrontApp.render(state))
          enHtml   <- Dom.renderHtml(ui)
          _        <- state.setLanguage(Language.Cs)
          csHtml   <- Dom.renderHtml(ui)
          listings <- state.listingsRef.get
          // The card's own buttons stop propagation: "Configure" opens the builder, not the card's product page.
          page  <- Dom.mount(ui)
          _     <- page.click("[data-mp-product-card] .mp-btn-primary")
          route <- state.route.get
        yield {
          assert(listings.size == 15)
          assert(enHtml.contains("PrintCraft Studio"))
          assert(enHtml.contains("Business Cards"))
          assert(enHtml.contains("https://images.unsplash.com/photo-1628891439478-c613e85af7d6"))
          assert(enHtml.contains("mp-product-img"))
          // Whole product card is clickable; its inner buttons stop propagation (Details + Configure per card).
          assert(listings.forall(l => enHtml.contains(s"""data-mp-product-card="${l.categoryId.value}"""")))
          assert(route.isInstanceOf[AppRoute.Builder], s"the card swallowed the button click: $route")
          assert(!enHtml.contains("‹") && !enHtml.contains("›"))
          assert(csHtml.contains("Vizitky"))
          assert(csHtml.contains("Košík"))
          assert(!csHtml.contains("‹") && !csHtml.contains("›"))
        }
      }
    }

    "ProductDetailView fetches live quotes for all presets in a category" in {
      withClient { client =>
        for
          appI18n  <- StorefrontTranslations.init(Language.En)
          state    <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          listings <- state.listingsRef.get
          catalog  <- state.catalogRef.get
          catId = listings.head.categoryId
          cat   = catalog.categories(catId)
          _      <- state.openProductDetail(catId)
          _      <- state.settled
          quotes <- state.presetQuotes.get
          ui     <- ZIO.succeed(StorefrontApp.render(state))
          html   <- Dom.renderHtml(ui)
          _      <- appI18n.setLanguage(Language.Cs)
          uiCs   <- ZIO.succeed(StorefrontApp.render(state))
          htmlCs <- Dom.renderHtml(uiCs)
        yield {
          assert(cat.presets.nonEmpty)
          // Custom configuration leads; presets are a secondary quick start with their own order actions.
          assert(html.contains("mp-pd-path-primary"))
          assert(html.contains("Configure your own"))
          assert(html.contains("mp-pd-quick"))
          assert(html.contains("Add to Cart"))
          assert(html.indexOf("mp-pd-path-primary") < html.indexOf("mp-pd-quick"))
          assert(htmlCs.contains("Vlastní konfigurace"))
          assert(!htmlCs.contains("‹") && !htmlCs.contains("›"))
          assert(quotes.size == cat.presets.size)
          assert(quotes.values.forall {
            case QuoteStatus.Ready(res) => res.pricing.effectiveQuote.grossTotal.value > 0
            case _                      => false
          })
          assert(html.contains(cat.name(Language.En)))
          assert(!html.contains("‹") && !html.contains("›"))
        }
      }
    }

    "Navigation never waits for route loads, and a superseded product page's late quotes never overwrite the newer one" in {
      withClient { base =>
        for
          gate     <- Promise.make[Nothing, Unit]
          appI18n  <- StorefrontTranslations.init(Language.En)
          catalog  <- base.getCatalog
          listings <- base.listShowcaseListings
          withPresets = listings
            .map(_.categoryId)
            .distinct
            .filter(id =>
              catalog.categories
                .get(id)
                .exists(c => c.enabled && c.presets.exists(ConfiguratorController.isPresetAvailable(_, catalog)))
            )
          slowId  = withPresets(0)
          fastId  = withPresets(1)
          fastIds = catalog
            .categories(fastId)
            .presets
            .filter(ConfiguratorController.isPresetAvailable(_, catalog))
            .map(_.id)
            .toSet
          state <- StorefrontState.init(GatedStorefrontFacade(base, slowId, gate), appI18n)(
            TestFiles.storefront(base),
            TestFiles.links
          )
          // The slow product's quotes are held by the gate: navigating there must still return at once, and its
          // presets show as loading …
          _ <- (state
            .openProductDetail(slowId))
            .timeoutFail(new java.util.concurrent.TimeoutException("timed out"))(2.seconds)
          slowView <- (awaitNonEmpty(state.presetQuotes)).timeoutFail(
            new java.util.concurrent.TimeoutException("timed out")
          )(2.seconds)
          // … and so must the next navigation, which supersedes the slow page's load.
          _ <- (state
            .openProductDetail(fastId))
            .timeoutFail(new java.util.concurrent.TimeoutException("timed out"))(2.seconds)
          _        <- (state.settled).timeoutFail(new java.util.concurrent.TimeoutException("timed out"))(10.seconds)
          route    <- state.route.get
          fastView <- state.presetQuotes.get
          matrices <- state.presetMatrices.get
          // Releasing the slow product's requests must not bring its quotes back.
          _     <- gate.succeed(())
          _     <- state.settled
          after <- state.presetQuotes.get
        yield
          assert(slowView.nonEmpty && slowView.values.forall(_ == QuoteStatus.Loading))
          assert(route == AppRoute.ProductDetail(fastId))
          assert(fastView.keySet == fastIds)
          assert(fastView.values.forall { case QuoteStatus.Ready(_) => true; case _ => false })
          assert(matrices.keySet == fastIds)
          assert(matrices.values.forall(_ != mpbuilder.ui.shared.components.PriceMatrixStatus.Loading))
          assert(after == fastView)
      }
    }

    "ProductDetailView quick-start quantity re-prices the preset and flows into the cart" in {
      withClient { client =>
        for
          appI18n  <- StorefrontTranslations.init(Language.En)
          state    <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          listings <- state.listingsRef.get
          catalog  <- state.catalogRef.get
          catId  = listings.head.categoryId
          preset = catalog.categories(catId).presets.head
          newQty = Quantity.unsafe(preset.defaultSpecs.quantity.value * 4)
          _      <- state.openProductDetail(catId)
          _      <- state.settled
          before <- state.presetQuotes.get
          _      <- state.setPresetQuantity(catId, preset.id, newQty)
          _      <- state.settled
          after  <- state.presetQuotes.get
          ui     <- ZIO.succeed(StorefrontApp.render(state))
          html   <- Dom.renderHtml(ui)
          _      <- state.addPresetToCart(catId, preset.id)
          cart   <- state.cart.get
          // A same-route hashchange echo must not wipe the loaded quotes/matrices or quick-start selection.
          matricesBefore <- state.presetMatrices.get
          _              <- state.navigate(AppRoute.ProductDetail(catId), syncHash = false)
          quotesEcho     <- state.presetQuotes.get
          matricesEcho   <- state.presetMatrices.get
          qtysEcho       <- state.presetQuantities.get
          // Leaving and re-entering the product page resets quick-start quantities.
          _     <- state.openCatalog
          _     <- state.openProductDetail(catId)
          reset <- state.presetQuantities.get
        yield
          def gross(m: Map[PresetId, QuoteStatus]) =
            m.get(preset.id).collect { case QuoteStatus.Ready(r) => r.pricing.effectiveQuote.grossTotal.value }
          assert(gross(before).isDefined && gross(after).isDefined)
          assert(gross(after).get > gross(before).get)
          assert(html.contains("mp-pd-qty"))
          assert(html.contains(s"${newQty.value} pcs"))
          assert(cart.exists(_.lines.exists(_.runQuantity == newQty)))
          assert(quotesEcho == after)
          assert(matricesEcho == matricesBefore && matricesEcho.nonEmpty)
          assert(qtysEcho.get(preset.id).contains(newQty))
          assert(reset.isEmpty)
      }
    }

    "Configurator computes live quote and unlocks B2B dual-pricing savings after B2B login" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          _          <- state.settled
          guestQuote <- state.configurator.quoteStatus.get
          auth       <- state.sessionToken.flatMap(t =>
            client.loginWithPassword(t, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _        <- state.completeAuth(auth)
          _        <- state.settled
          b2bQuote <- state.configurator.quoteStatus.get
          ui       <- ZIO.succeed(StorefrontApp.render(state))
          html     <- Dom.renderHtml(ui)
        yield
          val guestReady = guestQuote match
            case QuoteStatus.Ready(r) => Some(r)
            case _                    => None
          val b2bReady = b2bQuote match
            case QuoteStatus.Ready(r) => Some(r)
            case _                    => None
          assert(guestReady.isDefined)
          assert(b2bReady.isDefined)
          assert(guestReady.exists(g => g.pricing.savingsNet.isEmpty))
          assert(b2bReady.exists(b => b.pricing.savingsNet.exists(_.value > 0)))
          assert(
            b2bReady.exists(b =>
              b.pricing.walkInBaseQuote.exists(w => b.pricing.effectiveQuote.netTotal.value < w.netTotal.value)
            )
          )
          assert(html.contains("Print Shop Pro") || html.contains("Jan"))
          assert(html.contains("Instructions for production (optional)"))
          assert(!html.contains("‹") && !html.contains("›"))
      }
    }

    "Passwordless OTP authentication works end-to-end via Czech IČO + static demo OTP inbox" in {
      withRuntime { rt =>
        val client = rt.storefront
        for
          challenge <- client.requestCustomerOtp(LoginIdentifier.CompanyRegNo(NonEmptyString.unsafe("12345601")))
          codeOpt   <- rt.otpInbox.codeFor(challenge.challengeId)
          code      <- ZIO.fromEither(codeOpt.toRight("Expected demo OTP code in static inbox"))
          guest     <- client.startSession
          auth      <- client.verifyOtp(guest.token, challenge.challengeId, code)
        yield {
          assert(auth.session.customer.isDefined)
          assert(auth.session.customer.flatMap(_.company).exists(_.legalName.value.contains("Print Shop Pro")))
        }
      }
    }

    "A reload resumes the saved session with its server-side cart; signing in keeps the cart and signing out drops it" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          first   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          draft    <- first.configurator.draft.get
          added    <- first.addDraftToCart(draft)
          token    <- first.sessionToken
          reloaded <- StorefrontState.init(client, appI18n, savedSession = Some(token))(
            TestFiles.storefront(client),
            TestFiles.links
          )
          resumed <- reloaded.cart.get
          stale   <- StorefrontState.init(client, appI18n, savedSession = Some(SessionToken.unsafe("expired")))(
            TestFiles.storefront(client),
            TestFiles.links
          )
          fresh <- stale.cart.get
          auth  <- reloaded.sessionToken.flatMap(t =>
            client.loginWithPassword(t, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _        <- reloaded.completeAuth(auth)
          signedIn <- reloaded.cart.get
          _        <- reloaded.signOut
          out      <- reloaded.cart.get
          outTok   <- reloaded.sessionToken
        yield {
          assert(added)
          assert(resumed.map(_.lines.size) == Some(1))
          assert(fresh.isEmpty)
          assert(signedIn.exists(c => c.lines.size == 1 && c.customerId == auth.session.customer.map(_.id)))
          assert(out.isEmpty && outTok != auth.session.token)
        }
      }
    }

    "Refreshing directly on My Account loads order history and artworks for a resumed signed-in session" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          guest   <- client.startSession
          auth    <- client.loginWithPassword(
            guest.token,
            EmailAddress.unsafe("jan@printshoppro.cz"),
            NonEmptyString.unsafe("demo1234")
          )
          reloaded <- StorefrontState.init(
            client,
            appI18n,
            initialRoute = AppRoute.Account,
            savedSession = Some(auth.session.token)
          )(TestFiles.storefront(client), TestFiles.links)
          _        <- reloaded.settled
          orders   <- reloaded.orders.get
          artworks <- reloaded.orderArtworks.get
          ui       <- ZIO.succeed(StorefrontApp.render(reloaded))
          html     <- Dom.renderHtml(ui)
        yield {
          assert(orders.nonEmpty)
          assert(artworks.keySet == orders.map(_.id).toSet)
          assert(orders.forall(o => html.contains(o.orderNumber.value)))
          assert(!html.contains("‹") && !html.contains("›"))
        }
      }
    }

    "Cart, SAVE10 promo code, BankTransferQR checkout with SVG QR, and Account Order History work end-to-end" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          auth <- state.sessionToken.flatMap(t =>
            client.loginWithPassword(t, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _        <- state.completeAuth(auth)
          draft    <- state.configurator.draft.get
          _        <- state.addDraftToCart(draft)
          cart1    <- state.cart.get
          _        <- state.applyCartPromo("SAVE10")
          cart2    <- state.cart.get
          _        <- state.startCartCheckout
          sessOpt  <- state.checkoutSession.get
          sess     <- ZIO.fromEither(sessOpt.toRight("Expected initialized CheckoutSession"))
          _        <- sess.payment.set(PaymentMethod.BankTransferQR)
          _        <- sess.submitOrder(state)
          confOpt  <- sess.confirmation.get
          ui       <- ZIO.succeed(StorefrontApp.render(state))
          confHtml <- Dom.renderHtml(ui)
          _        <- state.openAccount
          _        <- state.settled
          orders   <- state.orders.get
          acctHtml <- Dom.renderHtml(ui)
        yield
          val hasQrInstructions = confOpt.exists { c =>
            c.paymentInstructions match
              case _: PaymentInstructions.BankTransferQR => true
              case _                                     => false
          }
          assert(cart1.exists(_.lines.size == 1))
          assert(cart2.exists(_.appliedPromoCode.contains("SAVE10")))
          assert(cart2.exists(_.promoDiscountNet.value > 0))
          assert(cart2.exists(c2 => cart1.exists(c1 => c2.netTotal.value < c1.netTotal.value)))
          assert(confOpt.isDefined)
          assert(hasQrInstructions)
          assert(confHtml.contains("<svg"))
          assert(confHtml.contains("CZ"))
          assert(!confHtml.contains("‹") && !confHtml.contains("›"))
          assert(orders.nonEmpty)
          assert(confOpt.exists(c => orders.exists(_.orderNumber == c.order.orderNumber)))
          assert(acctHtml.contains(confOpt.get.order.orderNumber.value))
          assert(!acctHtml.contains("‹") && !acctHtml.contains("›"))
      }
    }

    "Guest checkout offers sign-in and fills contact & billing details from the account after login (EN & CS)" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          draft       <- state.configurator.draft.get
          _           <- state.addDraftToCart(draft)
          _           <- state.startCartCheckout
          sessOpt     <- state.checkoutSession.get
          sess        <- ZIO.fromEither(sessOpt.toRight("Expected initialized CheckoutSession"))
          nameBefore  <- sess.fullName.raw.get
          emailBefore <- sess.email.raw.get
          ui          <- ZIO.succeed(StorefrontApp.render(state))
          guestHtml   <- Dom.renderHtml(ui)
          _           <- appI18n.setLanguage(Language.Cs)
          guestCsHtml <- Dom.renderHtml(ui)
          _           <- appI18n.setLanguage(Language.En)
          auth        <- state.sessionToken.flatMap(t =>
            client.loginWithPassword(t, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _          <- state.completeAuth(auth)
          _          <- state.settled
          sameSess   <- state.checkoutSession.get
          name       <- sess.fullName.raw.get
          email      <- sess.email.raw.get
          ico        <- sess.ico.raw.get
          street     <- sess.billing.street.raw.get
          city       <- sess.billing.city.raw.get
          authedHtml <- Dom.renderHtml(ui)
        yield
          assert(nameBefore.isEmpty && emailBefore.isEmpty)
          assert(guestHtml.contains("Already have an account?"))
          assert(guestCsHtml.contains("Už u nás máte účet?"))
          assert(!guestCsHtml.contains("‹") && !guestCsHtml.contains("›"))
          assert(sameSess.contains(sess))
          assert(email == "jan@printshoppro.cz")
          assert(name.nonEmpty)
          assert(ico == "12345601")
          assert(street.nonEmpty && city.nonEmpty)
          assert(!authedHtml.contains("Already have an account?"))
          assert(authedHtml.contains("details filled from your account"))
          assert(!authedHtml.contains("‹") && !authedHtml.contains("›"))
      }
    }

    "Company checkout: the IČO comes first, ARES autofill fills company & billing, invalid ids are caught before submit (EN & CS)" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          draft      <- state.configurator.draft.get
          _          <- state.addDraftToCart(draft)
          _          <- state.startCartCheckout
          sessOpt    <- state.checkoutSession.get
          sess       <- ZIO.fromEither(sessOpt.toRight("Expected initialized CheckoutSession"))
          ui         <- ZIO.succeed(StorefrontApp.render(state))
          personHtml <- Dom.renderHtml(ui)
          _          <- sess.companyMode.set(true)
          enHtml     <- Dom.renderHtml(ui)
          _          <- appI18n.setLanguage(Language.Cs)
          csHtml     <- Dom.renderHtml(ui)
          _          <- appI18n.setLanguage(Language.En)
          // Typing a complete, valid IČO looks the company up by itself
          _         <- sess.companyLookup.input("2899112")
          partial   <- sess.companyLookup.status.get
          _         <- sess.companyLookup.input("28991125")
          found     <- sess.companyLookup.status.get
          company   <- sess.companyName.raw.get
          dic       <- sess.dic.raw.get
          street    <- sess.billing.street.raw.get
          city      <- sess.billing.city.raw.get
          foundHtml <- Dom.renderHtml(ui)
          // A wrong check digit is reported immediately, and submit is blocked client-side
          _    <- sess.companyLookup.input("28991126")
          bad  <- sess.companyLookup.status.get
          _    <- sess.fullName.raw.set("Tereza Králová")
          _    <- sess.email.raw.set("tereza@ateliernova.cz")
          _    <- sess.submitOrder(state)
          err  <- sess.ico.visibleIssue.current
          html <- Dom.renderHtml(ui)
          conf <- sess.confirmation.get
        yield
          assert(!personHtml.contains("Load from ARES"))
          assert(enHtml.contains("Load from ARES") && enHtml.contains("Buying as"))
          assert(csHtml.contains("Načíst z ARES") && csHtml.contains("Nakupuji jako"))
          assert(!enHtml.contains("‹") && !csHtml.contains("‹"))
          assert(partial == CompanyLookup.Status.Idle)
          assert(found.isInstanceOf[CompanyLookup.Status.Found])
          assert(company == "Atelier Nova s.r.o.")
          assert(dic == "CZ28991125")
          assert(street == "Korunní 2569/108" && city == "Praha 10")
          assert(foundHtml.contains("filled in from ARES"))
          assert(bad.isInstanceOf[CompanyLookup.Status.Failed])
          assert(err.contains(FieldIssue.App("err-ico")))
          assert(html.contains("""id="checkout-ico-error""""))
          assert(conf.isEmpty)
      }
    }

    "Cart checkout renders the promo input, prefills the cart's code and applies a new one to cart & preview" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          draft   <- state.configurator.draft.get
          _       <- state.addDraftToCart(draft)
          _       <- state.startCartCheckout
          sessOpt <- state.checkoutSession.get
          sess    <- ZIO.fromEither(sessOpt.toRight("Expected initialized CheckoutSession"))
          before  <- sess.preview.get
          ui      <- ZIO.succeed(StorefrontApp.render(state))
          html    <- Dom.renderHtml(ui)
          _       <- sess.promo.raw.set("SAVE10")
          _       <- sess.applyPromo(state)
          after   <- sess.preview.get
          cart    <- state.cart.get
          // Re-entering checkout prefills the code already applied to the cart
          _        <- state.startCartCheckout
          sess2Opt <- state.checkoutSession.get
          sess2    <- ZIO.fromEither(sess2Opt.toRight("Expected CheckoutSession"))
          prefill  <- sess2.promo.raw.get
          // Clearing the field removes the promo from the cart
          _       <- sess2.promo.raw.set("")
          _       <- sess2.applyPromo(state)
          cleared <- state.cart.get
          after2  <- sess2.preview.get
        yield
          assert(html.contains("Promo Code"))
          assert(before.exists(_.promoDiscountNet.value == BigDecimal(0)))
          assert(after.exists(_.promoDiscountNet.value > 0))
          assert(cart.exists(_.appliedPromoCode.contains("SAVE10")))
          assert(prefill == "SAVE10")
          assert(cleared.exists(_.appliedPromoCode.isEmpty))
          assert(after2.exists(_.promoDiscountNet.value == BigDecimal(0)))
      }
    }

    "Signed-in checkout offers saved delivery addresses as a one-click picker, defaulting to the account's default (EN & CS)" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          auth <- state.sessionToken.flatMap(t =>
            client.loginWithPassword(t, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _       <- state.completeAuth(auth)
          draft   <- state.configurator.draft.get
          _       <- state.addDraftToCart(draft)
          _       <- state.startCartCheckout
          sessOpt <- state.checkoutSession.get
          sess    <- ZIO.fromEither(sessOpt.toRight("Expected initialized CheckoutSession"))
          opts    <- sess.options.get
          courier <- ZIO.fromEither(
            opts.flatMap(_.deliveryOptions.find(o => o.available && !o.isPickup)).toRight("Expected a courier option")
          )
          _          <- sess.delivery.set(Some(courier))
          saved      <- sess.savedShipping.get
          sameInit   <- sess.sameShipping.get
          streetInit <- sess.shipping.street.raw.get
          ui         <- ZIO.succeed(StorefrontApp.render(state))
          enHtml     <- Dom.renderHtml(ui)
          _          <- appI18n.setLanguage(Language.Cs)
          csHtml     <- Dom.renderHtml(ui)
          _          <- appI18n.setLanguage(Language.En)
          // One click on the other saved address fills the shipping fields
          _        <- sess.selectSavedShipping(saved.find(!_.isDefault).get.address)
          same2    <- sess.sameShipping.get
          street2  <- sess.shipping.street.raw.get
          city2    <- sess.shipping.city.raw.get
          postal2  <- sess.shipping.postalCode.raw.get
          country2 <- sess.shipping.country.raw.get
          // "Different address" clears the fields for a one-off address
          _       <- sess.selectNewShipping
          street3 <- sess.shipping.street.raw.get
          same3   <- sess.sameShipping.get
        yield
          assert(saved.map(_.address.street.value) == List("Průmyslová 45, Sklad B", "Vinohradská 10"))
          assert(saved.map(_.isDefault) == List(true, false))
          assert(!sameInit && streetInit == "Průmyslová 45, Sklad B")
          assert(ShippingChoice.of(sameInit, saved, streetInit, "Praha 10", "10200", "CZ") == ShippingChoice.Saved(0))
          assert(enHtml.contains("Ship to") && enHtml.contains("Different address"))
          assert(enHtml.contains("Průmyslová 45, Sklad B") && enHtml.contains("Vinohradská 10"))
          assert(enHtml.contains("mp-option-card-active mp-ship-choice"))
          assert(csHtml.contains("Doručit na") && csHtml.contains("Jiná adresa"))
          assert(!enHtml.contains("‹") && !enHtml.contains("›"))
          assert(!csHtml.contains("‹") && !csHtml.contains("›"))
          assert(!same2 && street2 == "Vinohradská 10" && city2 == "Praha" && postal2 == "12000" && country2 == "CZ")
          assert(ShippingChoice.of(same2, saved, street2, city2, postal2, country2) == ShippingChoice.Saved(1))
          assert(!same3 && street3.isEmpty)
          assert(ShippingChoice.of(same3, saved, street3, "", "", "CZ") == ShippingChoice.Other)
          assert(ShippingChoice.of(true, saved, street2, city2, postal2, country2) == ShippingChoice.SameAsBilling)
      }
    }

    "Material combo box search matches name, surface, CS diacritics & gsm ranges and offers weight variants" in {
      withClient { client =>
        for catalog <- client.getCatalog
        yield {
          val mats             = catalog.materials.values.toList.filter(_.enabled)
          def names(q: String) = MaterialSearch.search(mats, q, Language.En).map(_.name(Language.En))
          def gsms(q: String)  = MaterialSearch.search(mats, q, Language.En).flatMap(_.weight.grammageGsm)

          // Empty query lists everything, ordered by family then weight
          assert(MaterialSearch.search(mats, "", Language.En).size == mats.size)
          // Surface + plain number (AND across terms)
          assert(names("matte 350").nonEmpty)
          assert(names("matte 350").forall(n => n.contains("Matte") && n.contains("350")))
          // CS labels, case & diacritics folded ("matny" finds "matný")
          assert(names("MATNY").nonEmpty && names("matný") == names("matny"))
          // gsm range & comparators (with optional unit suffix)
          assert(gsms("200-300").nonEmpty && gsms("200-300").forall(g => g >= 200 && g <= 300))
          assert(gsms("250 - 300gsm") == gsms("250-300"))
          assert(gsms(">=350").nonEmpty && gsms(">=350").forall(_ >= 350))
          assert(gsms("<150g").forall(_ < 150))
          assert(
            MaterialSearch.parse("gloss >250") == List(
              MaterialSearch.Term.Text("gloss"),
              MaterialSearch.Term.GsmRange(251, Int.MaxValue)
            )
          )
          assert(MaterialSearch.highlightTerms("gloss 200-300") == List("gloss"))
          assert(names("zzz-no-such-paper").isEmpty)
          // Weight variants: the glossy line exposes several grammages incl. itself, sorted ascending
          val glossy =
            mats.find(m => m.surfaceCoating == SurfaceCoating.CoatedGloss && m.family == MaterialFamily.Paper).get
          val variants = MaterialSearch.weightVariants(glossy, mats)
          assert(variants.size > 1 && variants.exists(_.id == glossy.id))
          assert(variants.flatMap(_.weight.grammageGsm) == variants.flatMap(_.weight.grammageGsm).sorted)
          assert(variants.forall(_.surfaceCoating == SurfaceCoating.CoatedGloss))
          // Highlight segments are diacritic-insensitive and preserve original text
          val segs = mpbuilder.ui.kit.components.ComboBox.highlightSegments("Křídový papír matný", List("matny"))
          assert(segs.map(_._1).mkString == "Křídový papír matný")
          assert(segs.contains("matný" -> true))
        }
      }
    }

    "Configurator renders the material combo box (closed & open) in EN and CS without missing keys" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          catalog <- client.getCatalog
          curRef  <- VarRef.make(Currency.CZK)
          noTok   <- VarRef.make[Option[SessionToken]](None)
          ctrl    <- ConfiguratorController.init(client, catalog, appI18n, curRef, noTok, None)
          host = ConfiguratorHost.Calculator(None, (_, _) => ZIO.unit)
          ui   = ConfiguratorView.render(ctrl, host, idPrefix = "cfg")
          closed   <- Dom.renderHtml(ui)
          _        <- ctrl.materialPicker.openAt(0)
          _        <- ctrl.materialPicker.query.set("gloss")
          openEn   <- Dom.renderHtml(ui)
          _        <- appI18n.setLanguage(Language.Cs)
          openCs   <- Dom.renderHtml(ui)
          _        <- ctrl.materialPicker.close
          reClosed <- Dom.renderHtml(ui)
        yield {
          assert(closed.contains("mp-combo-trigger"))
          assert(!closed.contains("mp-combo-panel"))
          assert(openEn.contains("mp-combo-panel") && openEn.contains("mp-combo-option"))
          assert(openEn.contains("mp-combo-mark"))
          assert(openEn.contains("materials"))
          assert(openCs.contains("materiálů"))
          assert(reClosed.contains("mp-combo-trigger") && !reClosed.contains("mp-combo-panel"))
          List(closed, openEn, openCs).foreach(h => assert(!h.contains("‹") && !h.contains("›")))
        }
      }
    }

    "Customer sees color-coded tier badge in header, edits billing & multi-delivery addresses, tracks 5-step progress, views payment modal, and re-uploads artwork" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          auth    <- state.sessionToken.flatMap(t =>
            client.loginWithPassword(t, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _ <- state.completeAuth(auth)
          _ <- state.openAccount
          _ <- state.settled
          // Update billing + 2 delivery addresses with index 1 as default
          newBilling = Address(
            NonEmptyString.unsafe("Revoluční 22"),
            NonEmptyString.unsafe("Praha"),
            NonEmptyString.unsafe("110 00"),
            NonEmptyString.unsafe("CZ")
          )
          deliv1 = Address(
            NonEmptyString.unsafe("Sklepní 4"),
            NonEmptyString.unsafe("Brno"),
            NonEmptyString.unsafe("602 00"),
            NonEmptyString.unsafe("CZ")
          )
          deliv2 = Address(
            NonEmptyString.unsafe("Nádražní 15"),
            NonEmptyString.unsafe("Ostrava"),
            NonEmptyString.unsafe("702 00"),
            NonEmptyString.unsafe("CZ")
          )
          _       <- state.updateMyAddresses(newBilling, List(deliv1, deliv2), Some(1))
          updated <- state.currentCustomer.current
          // Open payment modal for first order (if any) and test artwork reupload if seeded
          orders <- state.orders.get
          _      <- orders.headOption match
            case Some(o) => state.openPaymentInstructions(o, OrderAccess.Mine(o.id))
            case None    => ZIO.unit
          artMap <- state.orderArtworks.get
          ui     <- ZIO.succeed(StorefrontApp.render(state))
          enHtml <- Dom.renderHtml(ui)
          _      <- state.setLanguage(Language.Cs)
          csHtml <- Dom.renderHtml(ui)
          _      <- state.closePaymentInstructions
        yield {
          assert(updated.exists(_.billingAddress.street.value == "Revoluční 22"))
          assert(updated.exists(_.shippingAddresses.size == 2))
          assert(updated.exists(_.defaultShippingIndex.contains(1)))
          assert(enHtml.contains("Gold"))
          assert(enHtml.contains("mp-stepper"))
          assert(enHtml.contains("Revoluční 22"))
          assert(enHtml.contains("Nádražní 15"))
          assert(artMap.values.flatten.nonEmpty || orders.nonEmpty)
          assert(!enHtml.contains("‹") && !enHtml.contains("›"))
          assert(csHtml.contains("Fakturační a doručovací adresy"))
          assert(!csHtml.contains("‹") && !csHtml.contains("›"))
        }
      }
    }

    "DataTable renders Vaadin Master-Detail with external header, resizable splitter, Full View action, create-in-detail, checkbox & multi-select filters, and ActionMenu" in {
      import mpbuilder.ui.kit.components.{ActionMenu, DataTable}
      final case class Row(id: String, name: String, smallTag: String, bigTag: String)
      val sampleRows = List(
        Row("r1", "Alpha", "One", "G1"),
        Row("r2", "Beta", "Two", "G2"),
        Row("r3", "Gamma", "Three", "G6")
      )
      val cols = List(
        DataTable.Column[Row]("name", "Name", r => span(r.name), sortKey = Some(_.name))
      )
      val filters = List(
        DataTable.FilterGroup[Row](
          id = "small",
          label = "Small",
          options = List("One", "Two", "Three").map(v => DataTable.FilterOption(v, v, _.smallTag == v))
        ),
        DataTable.FilterGroup[Row](
          id = "big",
          label = "Many",
          options = List("G1", "G2", "G3", "G4", "G5", "G6").map(v => DataTable.FilterOption(v, v, _.bigTag == v))
        )
      )
      val css = StorefrontTheme.pageCss
      locally {
        val dtState = DataTable.makeState[String]()
        for
          given AppI18n[Language] <- StorefrontTranslations.init(Language.En)
          menu                    <- ActionMenu.Handle.make
          fullRef                 <- VarRef.make[Option[String]](None)
          ui = DataTable.render[Row, String](
            tableId = "test.demo",
            title = Some("Demo Items"),
            subtitle = Some("A long wrapping description that should stay next to controls"),
            rows = Val(sampleRows),
            rowKey = _.id,
            columns = Val(cols),
            state = dtState,
            searchPlaceholder = "Search...",
            matchesSearch = (r, q) => r.name.toLowerCase.contains(q),
            filterGroups = Val(filters),
            renderDetail = Some((_, row) => div(span(child.text <-- row.map(r => s"DETAIL:${r.name}")))),
            onOpenFullScreen = Some(r => fullRef.set(Some(r.id))),
            createConfig = Some(
              DataTable.CreateConfig("+ Add Item", "New Demo Item", _ => div(span("CREATE_FORM_BODY")))
            )
          )
          menuUi = menu.render(
            key = "demo-menu",
            buttonLabel = span("Actions"),
            items = List(
              ActionMenu.Item(span("Edit"), () => ZIO.unit, ActionMenu.ItemTone.Primary),
              ActionMenu.Item(span("Delete"), () => ZIO.unit, ActionMenu.ItemTone.Danger, dividerBefore = true)
            )
          )
          // 1. Initial unselected state: external header, full-width table, no detail pane or splitter
          htmlInit <- Dom.renderHtml(ui)
          // 2. Select row r2 -> unified Master-Detail split with draggable splitter, scrollable detail body & Full View button
          _       <- dtState.updateAndGet(_.copy(selectedKey = Some("r2")))
          htmlSel <- Dom.renderHtml(ui)
          // 2b. The table's split ratio is clamped, survives selecting another row, ignores other tables' ratios,
          //     and reset restores the default
          _        <- SplitRatio.set("test.demo", 63)
          _        <- SplitRatio.set("test.other", 30)
          _        <- dtState.updateAndGet(_.copy(selectedKey = Some("r1")))
          htmlR63  <- Dom.renderHtml(ui)
          _        <- SplitRatio.adjust("test.demo", 50)
          htmlRMax <- Dom.renderHtml(ui)
          _        <- SplitRatio.reset("test.demo")
          htmlRDef <- Dom.renderHtml(ui)
          // 3. Create mode -> create form renders in detail pane
          _       <- dtState.updateAndGet(_.copy(selectedKey = None, isCreating = true))
          htmlNew <- Dom.renderHtml(ui)
          // 4. Multi-select checkbox OR filter (One OR Three) + open >5 dropdown
          _ <- dtState.updateAndGet(
            _.copy(isCreating = false, activeFilters = Map("small" -> Set("One", "Three")), openDropdown = Some("big"))
          )
          htmlFilt <- Dom.renderHtml(ui)
          // 5. ActionMenu closed -> open -> closed
          menuClosed <- Dom.renderHtml(menuUi)
          _          <- menu.toggle("demo-menu")
          menuOpen   <- Dom.renderHtml(menuUi)
          _          <- menu.close
          menuAgain  <- Dom.renderHtml(menuUi)
        yield {
          assert(htmlInit.contains("mp-dt-root"))
          assert(htmlInit.contains("mp-dt-header-top"))
          assert(htmlInit.contains("mp-dt-title-block"))
          assert(htmlInit.contains("mp-dt-controls"))
          assert(htmlInit.contains("mp-dt-header-filters"))
          assert(htmlInit.contains("mp-dt-check"))
          assert(htmlInit.contains("mp-dt-ms-wrap"))
          assert(!htmlInit.contains("One (1)"))
          assert(!htmlInit.contains("mp-dt-detail-pane"))
          assert(!htmlInit.contains("mp-dt-splitter"))
          assert(!htmlInit.contains("mp-dt-list-pane-split"))
          assert(htmlSel.contains("mp-dt-list-pane-split"))
          assert(htmlSel.contains("mp-dt-splitter"))
          assert(htmlSel.contains("data-mp-dt-splitter=\"test.demo\""))
          assert(htmlR63.contains("flex-basis: 63%") || htmlR63.contains("flex-basis:63%"), htmlR63)
          assert(htmlR63.contains("aria-valuenow=\"63\""))
          assert(htmlR63.contains("DETAIL:Alpha"))
          assert(!htmlR63.contains("flex-basis: 30%") && !htmlR63.contains("flex-basis:30%"))
          assert(htmlRMax.contains(s"aria-valuenow=\"${SplitRatio.MaxPct}\""))
          assert(htmlRDef.contains(s"aria-valuenow=\"${SplitRatio.DefaultPct}\""))
          assert(htmlSel.contains("mp-dt-detail-pane"))
          assert(htmlSel.contains("mp-dt-detail-body"))
          assert(htmlSel.contains("Full View"))
          assert(htmlSel.contains("DETAIL:Beta"))
          assert(htmlNew.contains("mp-dt-detail-pane"))
          assert(htmlNew.contains("CREATE_FORM_BODY"))
          assert(htmlFilt.contains("Alpha"))
          assert(htmlFilt.contains("Gamma"))
          assert(!htmlFilt.contains("Beta"))
          assert(htmlFilt.contains("mp-dt-ms-menu"))
          assert(menuClosed.contains("mp-action-menu-wrap"))
          assert(!menuClosed.contains("mp-action-menu-panel"))
          assert(menuOpen.contains("mp-action-menu-panel"))
          assert(menuOpen.contains("mp-action-menu-divider"))
          assert(menuOpen.contains("mp-action-menu-item-danger"))
          assert(!menuAgain.contains("mp-action-menu-panel"))
          assert(css.contains(".mp-tab-active"))
          assert(css.contains(".mp-tabs-sm"))
          assert(css.contains(".mp-dt-splitter"))
          assert(css.contains(".mp-detail-head-row"))
          assert(css.contains(".mp-detail-tags-row"))
          assert(css.contains(".mp-action-menu-panel"))
        }
      }
    }

    "Rejected artwork uploads explain why in the configurator (EN & CS) and clear after a good upload" in {
      import mpbuilder.ui.shared.components.ArtworkComponents
      import mpbuilder.ui.files.*
      import mpbuilder.ui.shared.files.*

      withClient { client =>
        val htmlFile = BrowserPickedFile.inMemory(
          "page.pdf",
          "<html><script>alert(1)</script></html>".getBytes("UTF-8"),
          Some("application/pdf")
        )
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          state <- StorefrontState.init(
            client,
            i18n,
            Currency.CZK,
            AppRoute.Builder(Some(CategoryId.unsafe("flyers")), None)
          )(TestFiles.storefront(client), TestFiles.links)
          appUi  <- ZIO.succeed(StorefrontApp.render(state))
          bad    <- uploadDraft(state, htmlFile)
          failed <- mainUploadState(state)
          enHtml <- Dom.renderHtml(appUi)
          _      <- state.setLanguage(Language.Cs)
          csHtml <- Dom.renderHtml(appUi)
          good   <- uploadDraft(state, ArtworkComponents.demoPrintReadyFile(ComponentKey.Main, Dimension2D.A5))
          done   <- mainUploadState(state)
          doneCs <- Dom.renderHtml(appUi)
        yield {
          assert(bad.isEmpty)
          failed match
            case UploadState.Failed(UploadIssue.UnsupportedFormat(allowed)) => assert(allowed.contains(FileFormat.Pdf))
            case other => fail(s"expected an unsupported-format failure, got $other")
          assert(
            enHtml.contains("mp-artwork-upload-error") && enHtml.contains("This file type is not accepted") && enHtml
              .contains("PDF")
          )
          assert(csHtml.contains("Tento typ souboru nepřijímáme"))
          assert(!enHtml.contains("‹") && !csHtml.contains("‹"))
          assert(good.isDefined)
          assert(done == UploadState.Done)
          assert(!doneCs.contains("mp-artwork-upload-error"))
        }
      }
    }

    "Artwork uploads run in the background: progress goes Uploading → Verifying → Done, and cancel claims nothing" in {
      import mpbuilder.artwork.{ArtworkStoragePolicy, UploadId, UploadPurpose}
      import mpbuilder.identity.SessionToken
      import mpbuilder.ui.shared.components.ArtworkComponents
      import mpbuilder.ui.files.*
      import mpbuilder.ui.shared.files.*

      // Small parts (the policy's minimum: one sniff window), so a 10 KB file is sent as three parts.
      val policy   = ArtworkStoragePolicy.default.copy(uploadPartSize = ByteSize.fromBytes(4096L))
      val svg      = ArtworkComponents.demoDraftRgbFile(ComponentKey.Main, Dimension2D.A5)
      val svgBytes = svg.source match
        case UploadSource.InMemory(b) => b.toArray
        case _                        => Array.emptyByteArray
      val big = BrowserPickedFile.inMemory(
        "big-web-draft.svg",
        new String(svgBytes, "UTF-8").replace("</svg>", "<!--" + ("x" * 6000) + "--></svg>").getBytes("UTF-8"),
        Some("image/svg+xml")
      )
      SampleShowcaseRuntime.make(storagePolicy = policy).map { rt =>
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          seen  <- Ref.make(Chunk.empty[UploadState])
          gate  <- Promise.make[Nothing, Unit]
          gated <- Ref.make(false)
          // When `gated`, reading any part after the first waits for the (never released) gate: the upload hangs
          // mid-way, as on a slow network.
          slicer = new FileSlicer:
            def slice(source: UploadSource, offset: Long, length: Int): IO[UploadIssue, Chunk[Byte]] =
              gated.get
                .flatMap(g => if g && offset > 0 then gate.await else ZIO.unit) *> FileSlicer.inMemory.slice(
                source,
                offset,
                length
              )
          inner = UploadTransport.ofStorefront(rt.storefront, slicer)
          // Records the zone's state after every part.
          stateRef <- Ref.make(Option.empty[StorefrontState])
          record = stateRef.get.flatMap {
            case Some(st) => mainUploadState(st).flatMap(s => seen.update(_ :+ s))
            case None     => ZIO.unit
          }
          recording = new UploadTransport:
            def upload(
                token: SessionToken,
                purpose: UploadPurpose,
                file: BrowserPickedFile,
                onProgress: TransferProgress => UIO[Unit]
            ): IO[UploadIssue, UploadId] =
              inner.upload(token, purpose, file, p => onProgress(p) *> record)
          state <- StorefrontState.init(
            rt.storefront,
            i18n,
            Currency.CZK,
            AppRoute.Builder(Some(CategoryId.unsafe("flyers")), None)
          )(recording, TestFiles.links)
          _ <- stateRef.set(Some(state))
          // 1. A full upload: progress per part, then verifying, then done (the artwork is attached).
          art    <- uploadDraft(state, big)
          states <- seen.get
          // 2. Cancel: the upload is held before it completes; cancelling interrupts it and nothing is claimed.
          _    <- state.configurator.removeDraftArtwork(ComponentKey.Main)
          _    <- gated.set(true)
          _    <- state.draftArtworkZone(ComponentKey.Main).pick(big)
          held <- awaitState(state) {
            case UploadState.Uploading(p) => p.sent.toBytes > 0
            case _                        => false
          }
          _      <- state.draftArtworkZone(ComponentKey.Main).cancel
          _      <- state.settled
          idle   <- mainUploadState(state)
          drafts <- state.configurator.draft.get.map(_.artworks)
        yield {
          assert(art.isDefined)
          val uploading = states.collect { case UploadState.Uploading(p) => p }
          assert(uploading.nonEmpty && uploading.map(_.sent.toBytes) == uploading.map(_.sent.toBytes).sorted)
          assert(states.last == UploadState.Verifying)
          held match
            case UploadState.Uploading(p) => assert(p.sent.toBytes == 4096L && !p.isComplete)
            case other                    => fail(s"expected a held upload, got $other")
          assert(idle == UploadState.Idle)
          assert(drafts.isEmpty)
        }
      }
    }

    "Each component's drop zone uploads on its own: a second zone never cancels the first; the same zone replaces" in {
      import mpbuilder.artwork.ArtworkStoragePolicy
      import mpbuilder.ui.shared.components.ArtworkComponents
      import mpbuilder.ui.files.*
      import mpbuilder.ui.shared.files.*

      val policy = ArtworkStoragePolicy.default.copy(uploadPartSize = ByteSize.fromBytes(4096L))
      def padded(key: ComponentKey, name: String): BrowserPickedFile =
        val pdf   = ArtworkComponents.demoPrintReadyFile(key, Dimension2D.A5)
        val bytes = pdf.source match
          case UploadSource.InMemory(b) => b.toArray
          case _                        => Array.emptyByteArray
        // Over one part, so the upload can be held after its first part.
        BrowserPickedFile.inMemory(name, bytes ++ Array.fill[Byte](6000)(' '.toByte), Some("application/pdf"))
      val cover  = padded(ComponentKey.Cover, "cover.pdf")
      val cover2 = padded(ComponentKey.Cover, "cover-v2.pdf")
      val body   = padded(ComponentKey.Body, "body.pdf")
      SampleShowcaseRuntime.make(storagePolicy = policy).map { rt =>
        for
          i18n <- StorefrontTranslations.init(Language.En)
          gate <- Promise.make[Nothing, Unit]
          // Every part after the first of the first cover file waits for `gate`: that upload hangs mid-way.
          slicer = new FileSlicer:
            def slice(source: UploadSource, offset: Long, length: Int): IO[UploadIssue, Chunk[Byte]] =
              (if source == cover.source && offset > 0 then gate.await else ZIO.unit) *>
                FileSlicer.inMemory.slice(source, offset, length)
          state <- StorefrontState.init(
            rt.storefront,
            i18n,
            Currency.CZK,
            AppRoute.Builder(Some(CategoryId.unsafe("flyers")), None)
          )(
            UploadTransport.ofStorefront(rt.storefront, slicer),
            TestFiles.links
          )
          coverZ = state.draftArtworkZone(ComponentKey.Cover)
          bodyZ  = state.draftArtworkZone(ComponentKey.Body)
          _    <- coverZ.pick(cover)
          held <- coverZ.state.current
            .repeatUntil {
              case UploadState.Uploading(p) => p.sent.toBytes > 0
              case _                        => false
            }
            .tap(_ => ZIO.unit)
          // A drop in another zone runs alongside, to completion…
          _      <- bodyZ.pick(body)
          bodyOk <- bodyZ.state.current.repeatUntil(_ == UploadState.Done)
          still  <- coverZ.state.current
          // …while picking again in the same zone replaces the held upload.
          _      <- coverZ.pick(cover2)
          _      <- state.settled
          coverS <- coverZ.state.current
          coverF <- coverZ.file.current
          drafts <- state.configurator.draft.get.map(_.artworks)
          _      <- gate.succeed(())
        yield {
          assert(held.isInstanceOf[UploadState.Uploading])
          assert(bodyOk == UploadState.Done)
          assert(still.isInstanceOf[UploadState.Uploading])
          assert(coverS == UploadState.Done && coverF.map(_.fileName).contains("cover-v2.pdf"))
          assert(drafts.get(ComponentKey.Body).exists(_.latestRevision.file.fileName.value == "body.pdf"))
          assert(drafts.get(ComponentKey.Cover).exists(_.latestRevision.file.fileName.value == "cover-v2.pdf"))
        }
      }
    }

    "My Account re-uploads order artwork in the background and refreshes the order's revisions" in {
      import mpbuilder.ui.shared.components.ArtworkComponents
      import mpbuilder.ui.shared.files.UploadState

      withClient { client =>
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          state <- StorefrontState.init(client, i18n)(TestFiles.storefront(client), TestFiles.links)
          auth  <- state.sessionToken.flatMap(t =>
            client.loginWithPassword(t, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _      <- state.completeAuth(auth)
          _      <- state.openAccount
          _      <- state.settled
          orders <- state.orders.get
          arts0  <- state.orderArtworks.get
          target = orders
            .filter(_.status.allowsCustomerArtworkUpload)
            .flatMap(o => arts0.getOrElse(o.id, Nil).map(o -> _))
            .headOption
          (order, art) = target.getOrElse(throw new AssertionError("a seeded editable order with artwork"))
          slot         =
            OrderArtworkSlot.Revision(
              OrderAccess.Mine(order.id),
              art.id,
              art.latestRevision.extractedSpecs.trimSize,
              None
            )
          _ <- state.orderUploads
            .zone(slot)
            .pick(ArtworkComponents.demoPrintReadyFile(art.componentKey, art.latestRevision.extractedSpecs.trimSize))
          _      <- state.settled
          status <- state.orderUploads.stateOf(slot).current
          arts1  <- state.orderArtworks.get
        yield {
          assert(status == UploadState.Done)
          assert(arts1.getOrElse(order.id, Nil).find(_.id == art.id).exists(_.revisionCount == art.revisionCount + 1))
        }
      }
    }

    "A guest opens their order from the e-mailed link without signing in and re-uploads its artwork there" in {
      import mpbuilder.ui.shared.components.ArtworkComponents
      import mpbuilder.ui.shared.files.UploadState

      withClient { client =>
        val key = OrderAccessKey.unsafe("demo-guest-order-0901")
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          state <- StorefrontState.init(client, i18n, initialRoute = AppRoute.OrderLink(key))(
            TestFiles.storefront(client),
            TestFiles.links
          )
          _      <- state.settled
          loaded <- state.linkedOrder.get
          (order, art) = loaded match
            case LinkedOrder.Loaded(_, o, arts) => (o, arts.head)
            case other                          => throw new AssertionError(s"linked order not loaded: $other")
          ui     <- ZIO.succeed(StorefrontApp.render(state))
          enHtml <- Dom.renderHtml(ui)
          _      <- state.setLanguage(Language.Cs)
          csHtml <- Dom.renderHtml(ui)
          slot = OrderArtworkSlot.Revision(
            OrderAccess.Link(key),
            art.id,
            art.latestRevision.extractedSpecs.trimSize,
            None
          )
          _ <- state.orderUploads
            .zone(slot)
            .pick(ArtworkComponents.demoPrintReadyFile(art.componentKey, art.latestRevision.extractedSpecs.trimSize))
          _      <- state.settled
          status <- state.orderUploads.stateOf(slot).current
          after  <- state.linkedOrder.get
          // A wrong key shows the invalid-link page, not someone's order.
          _        <- state.navigate(AppRoute.OrderLink(OrderAccessKey.unsafe("not-a-real-order-key")))
          _        <- state.settled
          invalid  <- state.linkedOrder.get
          badHtml  <- Dom.renderHtml(ui)
          signedIn <- state.authSession.current
        yield {
          assert(signedIn.isEmpty, "the link works for a guest session")
          assert(order.orderNumber.value == "ORD-2026-0901")
          assert(enHtml.contains("Order ORD-2026-0901") && enHtml.contains("Private order link"))
          assert(enHtml.contains(order.customer.email.value))
          assert(csHtml.contains("Objednávka ORD-2026-0901") && csHtml.contains("Soukromý odkaz na objednávku"))
          assert(!enHtml.contains("‹") && !csHtml.contains("‹") && !csHtml.contains("›"))
          assert(status == UploadState.Done)
          assert(after match
            case LinkedOrder.Loaded(_, _, arts) =>
              arts.find(_.id == art.id).exists(_.revisionCount == art.revisionCount + 1)
            case _ => false)
          assert(invalid == LinkedOrder.NotFound)
          assert(badHtml.contains("Tento odkaz na objednávku není platný") && !badHtml.contains("ORD-2026-0901"))
        }
      }
    }

    "A guest order link lets a customer sign in and link the order to their existing account" in {
      withClient { client =>
        val key = OrderAccessKey.unsafe("demo-guest-order-0901")
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          state <- StorefrontState.init(client, i18n, initialRoute = AppRoute.OrderLink(key))(
            TestFiles.storefront(client),
            TestFiles.links
          )
          _         <- state.settled
          ui        <- ZIO.succeed(StorefrontApp.render(state))
          guestHtml <- Dom.renderHtml(ui)
          // Sign in with an existing customer account while staying on the guest order link page.
          tok    <- state.sessionToken
          signed <- client.loginWithPassword(
            tok,
            EmailAddress.unsafe("jan@printshoppro.cz"),
            NonEmptyString.unsafe("demo1234")
          )
          _            <- state.completeAuth(signed)
          _            <- state.settled
          signedInHtml <- Dom.renderHtml(ui)
          // Link the guest order to the signed-in account.
          _          <- state.linkGuestOrderToAccount(key)
          _          <- state.settled
          routeAfter <- state.route.get
          myOrders   <- state.orders.get
          toastAfter <- state.toast.messages
          // Re-opening the old private link now shows NotFound.
          _            <- state.navigate(AppRoute.OrderLink(key))
          _            <- state.settled
          revokedState <- state.linkedOrder.get
        yield {
          assert(guestHtml.contains("Have an existing account?") && guestHtml.contains("Sign in to link order"))
          assert(signedInHtml.contains("Link to your account") && signedInHtml.contains("Link to my account"))
          assert(signedInHtml.contains("jan@printshoppro.cz"))
          assert(!signedInHtml.contains("‹") && !signedInHtml.contains("›"))
          assert(routeAfter == AppRoute.Account)
          assert(myOrders.exists(_.orderNumber.value == "ORD-2026-0901"))
          assert(toastAfter.exists(_.contains("ORD-2026-0901")))
          assert(revokedState == LinkedOrder.NotFound)
        }
      }
    }

    "A Design Studio proof is decoded once and uploaded through the same pipe as a dropped file" in {
      withClient { client =>
        val svg =
          """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10"/></svg>"""
        val dataUrl = "data:image/svg+xml;base64," + java.util.Base64.getEncoder.encodeToString(svg.getBytes("UTF-8"))
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          state <- StorefrontState.init(
            client,
            i18n,
            Currency.CZK,
            AppRoute.Builder(Some(CategoryId.unsafe("flyers")), None)
          )(
            TestFiles.storefront(client),
            TestFiles.links
          )
          proof = DesignArtwork.decodeProof(dataUrl)
          tok <- state.sessionToken
          doc = mpbuilder.design.DesignTemplates.blank(
            mpbuilder.design.TemplateContext(Language.En, 2027),
            mpbuilder.design.DesignProductKind.Flyer
          )
          _ <- client
            .createDesign(tok, DesignId.unsafe("dsg-1"), "My <flyer>", doc)
            .orDieWith(e => new RuntimeException(e.message))
          design = DesignArtwork(DesignId.unsafe("dsg-1"), "My <flyer>", proof.get, Some(300), 3.0, 1, Dimension2D.A5)
          _     <- state.attachDesignArtwork(ComponentKey.Main, design)
          _     <- state.settled
          draft <- state.configurator.draft.get
        yield {
          assert(DesignArtwork.decodeProof("not a data url").isEmpty)
          assert(proof.exists(p => new String(p.toArray, "UTF-8") == svg))
          assert(draft.designs.get(ComponentKey.Main).contains(DesignId.unsafe("dsg-1")))
          assert(
            draft.artworks
              .get(ComponentKey.Main)
              .exists(_.source == mpbuilder.artwork.ArtworkSource.DesignStudio(DesignId.unsafe("dsg-1"), None))
          )
          assert(draft.artworks.get(ComponentKey.Main).exists(_.latestRevision.file.original.format == FileFormat.Svg))
          assert(
            draft.artworks.get(ComponentKey.Main).exists(_.latestRevision.file.fileName.value == "My flyer.design.svg")
          )
        }
      }
    }

    "Artwork preview shows linked blob images, opens linked PDFs in a frame, and falls back to the proof SVG" in {
      import mpbuilder.artwork.*
      import mpbuilder.ui.shared.components.ArtworkComponents
      import mpbuilder.ui.files.BlobLinks
      import java.time.Instant

      def viewWith(fileName: String, format: FileFormat): ArtworkSubmissionView =
        val stored = StoredFile(
          BlobKey.unsafe(s"artwork/art-1/r1-$fileName"),
          format,
          ByteSize.fromBytes(1024L),
          Sha256Digest.unsafe("0" * 64)
        )
        val rev = ArtworkRevision(
          revisionNumber = 1,
          file = AssetFileMetadata(fileName = NonEmptyString.unsafe(fileName), original = stored),
          extractedSpecs =
            ExtractedFileSpecs(300, Dimension2D.A5, NonNegativeMm.unsafe(3), ColorSpace.CMYK, 1, fontsEmbedded = true),
          preflight = None,
          uploadedAt = Instant.EPOCH
        )
        ArtworkSubmissionView(
          id = ArtworkId.unsafe("art-1"),
          owner = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("g-1"))),
          componentKey = ComponentKey.Main,
          versionIndex = 1,
          status = ArtworkStatus.Uploaded,
          latestRevision = rev,
          revisionCount = 1,
          revisions = List(rev),
          createdAt = Instant.EPOCH
        )
      val apiLinks: BlobLinks = key => Some(s"/api/v1/blobs/${key.value}")
      val noLinks: BlobLinks  = _ => None

      for
        i18n     <- StorefrontTranslations.init(Language.En)
        linked   <- ArtworkComponents.PreviewModal.Handle.make(apiLinks)
        unlinked <- ArtworkComponents.PreviewModal.Handle.make(noLinks)
        _        <- linked.open(viewWith("photo.png", FileFormat.Png))
        imgHtml  <- Dom.renderHtml(linked.render(i18n.language, _ => ZIO.unit))
        _        <- linked.open(viewWith("flyer.pdf", FileFormat.Pdf))
        pdfHtml  <- Dom.renderHtml(linked.render(i18n.language, _ => ZIO.unit))
        _        <- linked.open(viewWith("scan.tif", FileFormat.Tiff))
        tifHtml  <- Dom.renderHtml(linked.render(i18n.language, _ => ZIO.unit))
        _        <- unlinked.open(viewWith("photo.png", FileFormat.Png))
        noneHtml <- Dom.renderHtml(unlinked.render(i18n.language, _ => ZIO.unit))
      yield {
        assert(
          ArtworkComponents
            .imageSrcFor("/api/v1/blobs/artwork/art-1/r1-photo.png")
            .contains("/api/v1/blobs/artwork/art-1/r1-photo.png")
        )
        assert(ArtworkComponents.imageSrcFor("//evil.example/a.png").isEmpty)
        assert(imgHtml.contains("/api/v1/blobs/artwork/art-1/r1-photo.png") && !imgHtml.contains("data:image/svg+xml"))
        assert(
          pdfHtml.contains("<iframe") && pdfHtml.contains("/api/v1/blobs/artwork/art-1/r1-flyer.pdf") && !pdfHtml
            .contains("data:image/svg+xml")
        )
        // TIFF cannot be shown by browsers: proof placeholder, but still downloadable.
        assert(tifHtml.contains("data:image/svg+xml") && tifHtml.contains("data-mp-download-url"))
        // Without links: placeholder, no download / copy actions.
        assert(
          noneHtml.contains("data:image/svg+xml") && !noneHtml.contains("data-mp-download-url") && !noneHtml.contains(
            "data-mp-copy-url"
          )
        )
      }
    }

    "Cart lines re-open in the configurator: edit saves in place, copy adds an alternative, missing artwork offers Add artwork (EN & CS)" in {
      import mpbuilder.ui.shared.components.ArtworkComponents

      withClient { client =>
        val flyers = mpbuilder.catalog.sample.SampleCatalog.flyersId
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          state <- StorefrontState.init(client, i18n, Currency.CZK, AppRoute.Builder(Some(flyers), None))(
            TestFiles.storefront(client),
            TestFiles.links
          )
          appUi  <- ZIO.succeed(StorefrontApp.render(state))
          draft0 <- state.configurator.draft.get
          _      <- state.addDraftToCart(draft0)
          cart0  <- state.cart.get
          line0 = cart0.get.lines.head
          _      <- state.cartDrawerOpen.set(true)
          drawer <- Dom.renderHtml(appUi)
          // ── Edit: the drawer's "Add artwork" re-opens the line; the hash echo of the navigation keeps it loaded
          _        <- state.editCartLine(line0.lineId)
          route    <- state.route.get
          _        <- state.navigate(route, syncHash = false)
          editMode <- state.configurator.lineMode.get
          drawerUp <- state.cartDrawerOpen.get
          _        <- state.settled // the re-opened line's quote loads in the background
          editHtml <- Dom.renderHtml(appUi)
          _        <- state.setLanguage(Language.Cs)
          editCs   <- Dom.renderHtml(appUi)
          _        <- state.setLanguage(Language.En)
          art      <- uploadDraft(state, ArtworkComponents.demoPrintReadyFile(ComponentKey.Main, Dimension2D.A5))
          _        <- state.configurator.updateSpecs(_.copy(quantity = Quantity.unsafe(1000)))
          draft1   <- state.configurator.draft.get
          _        <- state.addDraftToCart(draft1)
          cart1    <- state.cart.get
          afterEd  <- state.configurator.lineMode.get
          // ── Copy as alternative: a new line with its own copy of the artwork; the source line is untouched
          _        <- state.copyCartLine(line0.lineId)
          copyMode <- state.configurator.lineMode.get
          copyArt  <- state.configurator.draft.get.map(_.artworks.get(ComponentKey.Main).map(_.id))
          copyHtml <- Dom.renderHtml(appUi)
          _        <- state.configurator.updateSpecs(_.copy(quantity = Quantity.unsafe(250)))
          draft2   <- state.configurator.draft.get
          _        <- state.addDraftToCart(draft2)
          cart2    <- state.cart.get
          // ── Checkout: a line without artwork is edited from the summary and returns to the same checkout session
          _      <- state.openBuilder(Some(flyers))
          draft3 <- state.configurator.draft.get
          _      <- state.addDraftToCart(draft3)
          cart3  <- state.cart.get
          bare = cart3.get.lines.last
          _        <- state.startCartCheckout
          checkout <- state.checkoutSession.get
          _        <- checkout.get.fullName.raw.set("Anna Nová")
          chkHtml  <- Dom.renderHtml(appUi)
          _        <- state.editCartLine(bare.lineId, CartLineReturn.Checkout)
          _        <- uploadDraft(state, ArtworkComponents.demoPrintReadyFile(ComponentKey.Main, Dimension2D.A5))
          draft4   <- state.configurator.draft.get
          _        <- state.addDraftToCart(draft4)
          backTo   <- state.route.get
          sameSess <- state.checkoutSession.get
          keptName <- sameSess.get.fullName.raw.get
          cart4    <- state.cart.get
        yield {
          assert(CartLineArtwork.missing(line0) == List(ComponentKey.Main))
          assert(drawer.contains("mp-cart-add-artwork") && drawer.contains("Add artwork"))
          assert(drawer.contains("Edit") && drawer.contains("Copy as alternative"))
          assert(!drawer.contains("mp-production-note-add")) // instructions change only through Edit

          assert(editMode == Some(CartLineMode.Edit(line0.lineId, CartLineReturn.CartDrawer)))
          assert(route == AppRoute.Builder(Some(flyers), None))
          assert(!drawerUp)
          assert(editHtml.contains("Editing an item in your cart") && editHtml.contains("Save Changes"))
          assert(!editHtml.contains("Quick Order"))
          assert(editCs.contains("Upravujete položku v košíku") && editCs.contains("Uložit změny"))
          assert(!editHtml.contains("‹") && !editCs.contains("‹"))

          val edited = cart1.get.lines
          assert(edited.size == 1 && edited.head.lineId == line0.lineId)
          assert(edited.head.runQuantity == Quantity.unsafe(1000))
          assert(edited.head.artworkIds.get(ComponentKey.Main) == art.map(_.id))
          assert(afterEd.isEmpty)

          assert(copyMode == Some(CartLineMode.Copy(line0.lineId)))
          assert(copyArt == art.map(_.id))
          assert(copyHtml.contains("Alternative of an item in your cart") && copyHtml.contains("Add to Cart"))
          val lines2 = cart2.get.lines
          assert(lines2.size == 2 && lines2.head == edited.head)
          assert(lines2.last.runQuantity == Quantity.unsafe(250))
          assert(lines2.last.artworkIds.get(ComponentKey.Main).exists(id => !art.map(_.id).contains(id)))

          assert(CartLineArtwork.missing(bare) == List(ComponentKey.Main))
          assert(chkHtml.contains("mp-cart-add-artwork"))
          assert(backTo == AppRoute.Checkout(CheckoutSource.FromCart))
          assert(sameSess.exists(s => checkout.exists(_ eq s)))
          assert(keptName == "Anna Nová")
          assert(cart4.get.lines.find(_.lineId == bare.lineId).exists(CartLineArtwork.missing(_).isEmpty))
        }
      }
    }

    "Artwork management UI: configurator drag&drop upload, preview modal, cart/checkout badges, and AccountView upload/lock (EN & CS)" in {
      import mpbuilder.ui.shared.components.ArtworkComponents

      withClient { client =>
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          state <- StorefrontState.init(
            client,
            i18n,
            Currency.CZK,
            AppRoute.Builder(Some(CategoryId.unsafe("flyers")), None)
          )(TestFiles.storefront(client), TestFiles.links)
          appUi <- ZIO.succeed(StorefrontApp.render(state))
          // 1. Configurator renders dropzone for artwork upload
          cfgHtml0 <- Dom.renderHtml(appUi)
          // 2. Upload press-ready draft artwork in configurator
          demoFile = ArtworkComponents.demoPrintReadyFile(ComponentKey.Main, Dimension2D.A5)
          artOpt <- uploadDraft(state, demoFile)
          artView = artOpt.get
          cfgHtml1 <- Dom.renderHtml(appUi)
          // 3. Open lightbox artwork preview modal
          _        <- state.artworkPreview.open(artView, contextTitle = Some("Flyers · Main"))
          prevHtml <- Dom.renderHtml(appUi)
          _        <- state.artworkPreview.close
          // 4. Add configured item with attached artwork to cart -> badge appears in cart drawer & checkout
          _        <- state.configurator.draft.get.flatMap(state.addDraftToCart)
          _        <- state.cartDrawerOpen.set(true)
          cartHtml <- Dom.renderHtml(appUi)
          _        <- state.cartDrawerOpen.set(false)
          // 5. Login as Print Shop Pro -> AccountView shows seeded artworks, Preview/Download/Copy Link, and upload dropzone for non-accepted orders
          auth <- state.sessionToken.flatMap(t =>
            client.loginWithPassword(t, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _      <- state.completeAuth(auth)
          _      <- state.openAccount
          _      <- state.settled
          acctEn <- Dom.renderHtml(appUi)
          _      <- state.setLanguage(Language.Cs)
          _      <- state.settled
          acctCs <- Dom.renderHtml(appUi)
          // 6. Verify artwork CSS rules emitted
          css = StorefrontTheme.pageCss
        yield {
          assert(cfgHtml0.contains("mp-dropzone"))
          assert(cfgHtml0.contains("data-mp-dropzone"))
          assert(cfgHtml1.contains(demoFile.fileName))
          assert(cfgHtml1.contains("mp-art-thumb"))
          assert(cfgHtml1.contains("data-mp-download-url"))
          assert(cfgHtml1.contains("data-mp-copy-url"))
          assert(prevHtml.contains("mp-art-preview-modal"))
          assert(prevHtml.contains("mp-art-preview-frame"))
          assert(prevHtml.contains("Flyers · Main"))
          assert(cartHtml.contains("1 artwork attached"))
          assert(acctEn.contains("data-mp-download-url"))
          assert(acctEn.contains("data-mp-copy-url"))
          assert(acctEn.contains("mp-art-thumb"))
          assert(!cfgHtml1.contains("‹") && !cfgHtml1.contains("›"))
          assert(!acctEn.contains("‹") && !acctEn.contains("›"))
          assert(!acctCs.contains("‹") && !acctCs.contains("›"))
          assert(css.contains(".mp-dropzone"))
          assert(css.contains(".mp-art-preview-modal"))
        }
      }
    }

    "Configurator numeric inputs wire input & numeric-change handlers and highlight Custom pill for manual quantity/dimensions" in {
      withClient { client =>
        for
          i18n  <- StorefrontTranslations.init(Language.En)
          state <- StorefrontState.init(
            client,
            i18n,
            Currency.CZK,
            AppRoute.Builder(Some(CategoryId.unsafe("cat-flyers")), None)
          )(TestFiles.storefront(client), TestFiles.links)
          appUi <- ZIO.succeed(StorefrontApp.render(state))
          // 1. Standard preset values (A5, 250 or 100 pcs): preset pills active, no Custom pill yet
          _ <- state.configurator.updateSpecs(
            _.copy(
              dimensions = ProductDimensions.Flat2D(Dimension2D.A5),
              quantity = Quantity.unsafe(100)
            )
          )
          stdHtml <- Dom.renderHtml(appUi)
          // 2. Manual custom quantity & dimensions: preset pills unselected, Custom pill highlighted
          _ <- state.configurator.updateSpecs(
            _.copy(
              dimensions = ProductDimensions.Flat2D(Dimension2D(PositiveMm.unsafe(120), PositiveMm.unsafe(77))),
              quantity = Quantity.unsafe(333)
            )
          )
          enHtml  <- Dom.renderHtml(appUi)
          _       <- state.setLanguage(Language.Cs)
          csHtml  <- Dom.renderHtml(appUi)
          _       <- state.settled // the quote for the custom quantity loads in the background
          qStatus <- state.configurator.quoteStatus.get
        yield {
          // Numeric fields are filtered text inputs, not `type="number"`: the configurator re-renders on every
          // keystroke and the focus keeper can only restore the caret on inputs exposing `selectionStart` (number
          // inputs don't, so the refocused field came back fully selected and the next digit overwrote it).
          assert(!stdHtml.contains("type=\"number\""))
          assert(stdHtml.contains("inputmode=\"numeric\""))
          assert(stdHtml.contains("inputmode=\"decimal\""))
          assert(stdHtml.contains("input"))
          assert(!stdHtml.contains(">Custom</span>"))
          // Custom values render active Custom / Vlastní pill and update input values
          assert(enHtml.contains("value=\"333\""))
          assert(enHtml.contains("value=\"120\""))
          assert(enHtml.contains("value=\"77\""))
          assert(enHtml.contains("mp-pill-active"))
          assert(enHtml.contains("Custom"))
          assert(!enHtml.contains("‹") && !enHtml.contains("›"))
          assert(csHtml.contains("Vlastní"))
          assert(!csHtml.contains("‹") && !csHtml.contains("›"))
          assert(qStatus match
            case QuoteStatus.Ready(res) => res.pricing.effectiveQuote.quantity.value == 333
            case _                      => false)
        }
      }
    }

    "Header removes CZK/USD switch and Live Price Summary switches between CZK and EUR via backend storefront conversion" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          _        <- state.settled
          appUi    <- ZIO.succeed(StorefrontApp.render(state))
          czkHtml  <- Dom.renderHtml(appUi)
          czkQuote <- state.configurator.quoteStatus.get
          _        <- state.configurator.setDisplayCurrency(Currency.EUR)
          _        <- state.settled
          eurQuote <- state.configurator.quoteStatus.get
          eurHtml  <- Dom.renderHtml(appUi)
          storeCur <- state.currency.get
        yield {
          val czkReady = czkQuote match
            case QuoteStatus.Ready(r) => Some(r)
            case _                    => None
          val eurReady = eurQuote match
            case QuoteStatus.Ready(r) => Some(r)
            case _                    => None
          assert(!czkHtml.contains("USD"))
          assert(czkHtml.contains("Live Price Summary"))
          assert(czkHtml.contains("CZK"))
          assert(czkHtml.contains("EUR"))
          assert(czkReady.exists(_.pricing.effectiveQuote.currency == Currency.CZK))
          assert(eurReady.exists(_.pricing.effectiveQuote.currency == Currency.EUR))
          assert(
            eurReady.exists(e =>
              czkReady.exists(c => e.pricing.effectiveQuote.netTotal.value < c.pricing.effectiveQuote.netTotal.value)
            )
          )
          assert(eurHtml.contains("€"))
          assert(storeCur == Currency.CZK)
          assert(!eurHtml.contains("‹") && !eurHtml.contains("›"))
        }
      }
    }

    "NetworkActivity counts in-flight work and releases it on success, failure, panic and interruption" in {
      for
        activity <- NetworkActivity.make
        started  <- Promise.make[Nothing, Unit]
        okResult <- activity.track(activity.inFlight.current)
        failed   <- activity.track(ZIO.fail("boom"): IO[String, Int]).exit
        panicked <- activity.track(ZIO.die(new RuntimeException("io")): IO[String, Int]).exit
        afterErr <- activity.inFlight.current
        fiber    <- activity.track(started.succeed(()) *> ZIO.never).forkDaemon
        _        <- started.await
        during   <- activity.inFlight.current
        _        <- fiber.interrupt
        afterInt <- activity.inFlight.current
      yield
        assert(okResult == 1)
        assert(failed.causeOption.exists(_.failureOption.contains("boom")))
        assert(panicked.causeOption.exists(_.isDie))
        assert(afterErr == 0)
        assert(during == 1)
        assert(afterInt == 0)
    }

    "Network progress bar renders only while requests are in flight, accessibly and in the storefront shell" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          counter <- VarRef.make(0)
          ui      <- ZIO.succeed(StorefrontApp.render(state, networkActivity = Some(counter)))
          idle    <- Dom.renderHtml(ui)
          _       <- counter.set(2)
          busyEn  <- Dom.renderHtml(ui)
          _       <- appI18n.setLanguage(Language.Cs)
          busyCs  <- Dom.renderHtml(ui)
          noBarUi <- ZIO.succeed(StorefrontApp.render(state))
          noBar   <- Dom.renderHtml(noBarUi)
        yield
          val css = StorefrontTheme.pageDocumentCss
          assert(!idle.contains("mp-net-bar"))
          assert(busyEn.contains("mp-net-bar") && busyEn.contains("role=\"progressbar\""))
          assert(busyEn.contains("aria-busy=\"true\"") && busyEn.contains("Loading…"))
          assert(busyCs.contains("Načítání…") && !busyCs.contains("‹"))
          assert(!noBar.contains("mp-net-bar"))
          // Delayed fade-in (no flicker on fast calls) + reduced-motion fallbacks
          val sheet = StorefrontTheme.pageCss.replace(" ", "")
          assert(sheet.contains("animation-delay:150ms"))
          assert(css.contains("@keyframes mp-net-sweep") && css.contains("@keyframes mp-skel-shimmer"))
          assert(css.contains("prefers-reduced-motion: reduce){.mp-skel{animation:none"))
      }
    }

    "Loading price matrix renders a grid-shaped skeleton with a polite live label" in {
      for
        appI18n <- StorefrontTranslations.init(Language.En)
        status  <- VarRef.make("")
        ui = PriceMatrixView.render(
          mpbuilder.ui.shared.components.PriceMatrixStatus.Loading,
          Quantity.unsafe(100),
          ManufacturingSpeed.Standard,
          appI18n,
          Language.En,
          status,
          (_, _) => ZIO.unit
        )
        html <- Dom.renderHtml(ui)
      yield
        assert(html.contains("mp-skel-matrix"))
        assert(html.contains("aria-live=\"polite\""))
        assert(html.contains("Calculating volume tiers"))
        assert(
          "mp-skel-cell".r
            .findAllMatchIn(html)
            .size == PriceMatrixView.DefaultMatrixRows * ManufacturingSpeed.values.length
        )
        assert(!html.contains("mp-matrix-cell-btn"))
    }

    "ProductDetailView shows skeletons per preset while quotes load and fills each preset independently" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          catalog <- state.catalogRef.get
          cat = catalog.categories.values.find(c => c.enabled && c.presets.size > 1).get
          _     <- state.openProductDetail(cat.id)
          _     <- state.settled
          ready <- state.presetQuotes.get
          ui    <- ZIO.succeed(StorefrontApp.render(state))
          ids = ready.keys.toList
          _ <- state.presetQuotes.set(ids.map(_ -> QuoteStatus.Loading).toMap)
          _ <- state.presetMatrices.set(ids.map(_ -> mpbuilder.ui.shared.components.PriceMatrixStatus.Loading).toMap)
          loading <- Dom.renderHtml(ui)
          first = cat.presets.head.id
          _       <- state.presetQuotes.updateAndGet(_.updated(first, ready(first))).unit
          partial <- Dom.renderHtml(ui)
          // Switching language re-prices the page (prices are localized); hold it on loading again for the CS check
          _      <- appI18n.setLanguage(Language.Cs)
          _      <- state.settled
          _      <- state.presetQuotes.set(ids.map(_ -> QuoteStatus.Loading).toMap)
          loadCs <- Dom.renderHtml(ui)
        yield
          assert(ids.size > 1)
          assert(loading.contains("mp-skel-price"))
          assert(loading.contains("mp-skel-matrix"))
          assert(loading.contains("Loading prices…"))
          assert(!loading.contains("Calculating..."))
          assert(!loading.contains("mp-pd-price "))
          // First preset's quote arrived: its price renders while the others keep their skeletons
          assert(partial.contains("mp-pd-price mp-num"))
          assert(partial.contains("mp-skel-inline"))
          assert(loadCs.contains("Načítám ceny…") && !loadCs.contains("‹") && !loadCs.contains("›"))
      }
    }

    "Configurator quote panel renders a price skeleton while the quote is calculating" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          ui   <- ZIO.succeed(StorefrontApp.render(state))
          _    <- state.settled
          _    <- state.configurator.quoteStatus.set(QuoteStatus.Loading)
          html <- Dom.renderHtml(ui)
        yield
          assert(html.contains("mp-skel-price"))
          assert(html.contains("mp-skel-btn"))
          assert(html.contains("Calculating quote"))
      }
    }

    "Configurator opens Quantity & Speed Price Matrix as popup modal and ProductDetailView places it below details" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState
            .init(client, appI18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(client), TestFiles.links)
          ui <- ZIO.succeed(StorefrontApp.render(state))
          // Hidden by default in configurator; trigger button is visible
          closedEn <- Dom.renderHtml(ui)
          _        <- state.configurator.openPriceMatrix
          _        <- state.settled
          openEn   <- Dom.renderHtml(ui)
          mat      <- state.configurator.priceMatrix.get
          _        <- state.setLanguage(Language.Cs)
          openCs   <- Dom.renderHtml(ui)
          // Selecting a cell applies quantity + speed and closes the modal
          _      <- state.configurator.selectQuantityAndSpeed(Quantity.unsafe(1000), ManufacturingSpeed.Economy)
          _      <- state.settled
          isOpen <- state.configurator.priceMatrixOpen.get
          draft  <- state.configurator.draft.get
          quote  <- state.configurator.quoteStatus.get
          // ProductDetailView places the matrix below the details section and flows selection into cart
          listings <- state.listingsRef.get
          catalog  <- state.catalogRef.get
          catId  = listings.head.categoryId
          preset = catalog.categories(catId).presets.head
          _    <- state.setLanguage(Language.En)
          _    <- state.openProductDetail(catId)
          _    <- state.settled
          pdEn <- Dom.renderHtml(ui)
          _    <- state.setPresetQuantityAndSpeed(catId, preset.id, Quantity.unsafe(1000), ManufacturingSpeed.Economy)
          _    <- state.settled
          _    <- state.addPresetToCart(catId, preset.id)
          cart <- state.cart.get
          _    <- state.setLanguage(Language.Cs)
          pdCs <- Dom.renderHtml(ui)
        yield {
          assert(closedEn.contains("mp-matrix-trigger"))
          assert(closedEn.contains("Compare volume prices"))
          assert(!closedEn.contains("mp-price-matrix"))
          assert(openEn.contains("mp-matrix-modal"))
          assert(openEn.contains("mp-price-matrix"))
          assert(openEn.contains("Quantity &amp; Speed Price Matrix"))
          assert(openEn.contains("mp-matrix-cell-active"))
          assert(!openEn.contains("‹") && !openEn.contains("›"))
          assert(openCs.contains("Cenová matice nákladu a rychlosti"))
          assert(!openCs.contains("‹") && !openCs.contains("›"))
          assert(mat match
            case mpbuilder.ui.shared.components.PriceMatrixStatus.Ready(m) => m.rows.nonEmpty && m.speeds.size == 3
            case _                                                         => false)
          assert(!isOpen)
          assert(draft.specs.quantity.value == 1000)
          assert(draft.speed == ManufacturingSpeed.Economy)
          assert(quote match
            case QuoteStatus.Ready(r) => r.pricing.effectiveQuote.quantity.value == 1000
            case _                    => false)
          assert(pdEn.contains("mp-price-matrix"))
          assert(pdEn.indexOf("mp-pd-details") < pdEn.indexOf("mp-price-matrix"))
          assert(pdEn.contains("Quantity &amp; Speed Price Matrix"))
          assert(!pdEn.contains("‹") && !pdEn.contains("›"))
          assert(pdCs.contains("Cenová matice nákladu a rychlosti"))
          assert(!pdCs.contains("‹") && !pdCs.contains("›"))
          assert(cart.exists(_.lines.exists(l => l.runQuantity.value == 1000 && l.speed == ManufacturingSpeed.Economy)))
        }
      }
    }

    "Changing one preset's quantity re-prices only that preset, and catalog updates invalidate the configurator matrix" in {
      withClient { rawClient =>
        for
          priced   <- Ref.make(List.empty[PresetId])
          matrices <- Ref.make(0)
          client = new CountingStorefrontFacade(rawClient, priced, matrices)
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)
          catalog <- state.catalogRef.get
          cat   = catalog.categories.values.find(c => c.enabled && c.presets.size > 1).get
          first = cat.presets.head
          _ <- state.openProductDetail(cat.id)
          _ <- state.settled
          _ <- priced.set(Nil)
          nextQty = Quantity.unsafe(first.defaultSpecs.quantity.value * 2)
          _        <- state.setPresetQuantity(cat.id, first.id, nextQty)
          _        <- state.settled
          repriced <- priced.get
          // Configurator price matrix: quantity/speed changes reuse it; a catalog update reloads it
          _         <- state.navigate(AppRoute.Builder())
          _         <- state.settled
          _         <- matrices.set(0)
          _         <- state.configurator.openPriceMatrix
          _         <- state.settled
          afterOpen <- matrices.get
          _         <- state.configurator.updateSpeed(ManufacturingSpeed.Express)
          _         <- state.settled
          afterSpd  <- matrices.get
          _         <- state.configurator.updateCatalog(catalog)
          _         <- state.settled
          afterCat  <- matrices.get
        yield
          assert(repriced == List(first.id))
          assert(afterOpen == 1)
          assert(afterSpd == 1)
          assert(afterCat == 2)
      }
    }

    // ── Assistant chat (Phase 1: scripted demo) ──────────────────────────────

    "Assistant launcher shows only on the catalog, product and builder pages, and only when the page has an assistant" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- withAssistant(client, appI18n)
          plain   <-
            StorefrontState.init(client, appI18n)(TestFiles.storefront(client), TestFiles.links)

          ui          <- ZIO.succeed(StorefrontApp.render(state))
          catalogHtml <- Dom.renderHtml(ui)
          _           <- state.openBuilder()
          builderHtml <- Dom.renderHtml(ui)
          _           <- state.openAccount
          accountHtml <- Dom.renderHtml(ui)
          _           <- state.openProductDetail(CategoryId.unsafe("cat-business-cards"))
          detailHtml  <- Dom.renderHtml(ui)
          plainUi     <- ZIO.succeed(StorefrontApp.render(plain))
          plainHtml   <- Dom.renderHtml(plainUi)
        yield {
          assert(catalogHtml.contains("mp-assistant-launcher") && catalogHtml.contains("Ask the assistant"))
          assert(builderHtml.contains("mp-assistant-launcher"))
          assert(!accountHtml.contains("mp-assistant-launcher"))
          assert(detailHtml.contains("mp-assistant-launcher"))
          assert(plain.assistant.isEmpty, "no assistant port (the production bundle) means no chat")
          assert(!plainHtml.contains("mp-assistant"))
        }
      }
    }

    "Assistant is open to guests by default: a guest chats and gets an engine-priced proposal" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- withAssistant(client, appI18n)
          chat = state.assistant.get
          _         <- chat.toggle
          ui        <- ZIO.succeed(StorefrontApp.render(state))
          _         <- chat.send("Shiny business cards, 250 pcs, double-sided, gloss lamination")
          _         <- state.settled
          html      <- Dom.renderHtml(ui)
          signedIn  <- state.authSession.current.map(_.isDefined)
          proposals <- chat.transcript.get.map(_.flatMap(_.proposal))
        yield {
          assert(!chat.requiresSignIn && !signedIn)
          assert(!html.contains("mp-assistant-gate"))
          assert(html.contains("mp-assistant-compose"))
          assert(proposals.nonEmpty, "the guest's request is answered with a proposal")
          assert(html.contains("mp-assistant-proposal") && html.contains("Apply to configurator"))
          assert(!html.contains("‹"))
        }
      }
    }

    "Assistant that requires sign-in shows guests a sign-in prompt and sends nothing for them; signing in opens the chat" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- withAssistant(client, appI18n, requiresSignIn = true)
          chat = state.assistant.get
          _        <- chat.toggle
          ui       <- ZIO.succeed(StorefrontApp.render(state))
          guestEn  <- Dom.renderHtml(ui)
          _        <- appI18n.setLanguage(Language.Cs)
          guestCs  <- Dom.renderHtml(ui)
          _        <- appI18n.setLanguage(Language.En)
          _        <- chat.send("I want nice shiny business cards")
          _        <- state.settled
          sent     <- chat.transcript.get
          status   <- chat.status.get
          _        <- signInJan(state, client)
          signedIn <- Dom.renderHtml(ui)
        yield {
          assert(guestEn.contains("mp-assistant-gate") && guestEn.contains("Sign in to chat with the assistant"))
          assert(guestEn.contains("AI assistant · demo"), "the panel always discloses that it is an AI demo")
          assert(!guestEn.contains("mp-assistant-compose"))
          assert(guestCs.contains("Pro chat s asistentem se přihlaste"))
          assert(sent.isEmpty && status == AssistantStatus.Idle)
          assert(!signedIn.contains("mp-assistant-gate"))
          assert(signedIn.contains("mp-assistant-compose") && signedIn.contains("I want nice shiny business cards"))
          assert(!guestEn.contains("‹") && !guestCs.contains("‹") && !signedIn.contains("‹"))
        }
      }
    }

    "Assistant proposal applies to the configurator: the builder opens with exactly the proposed, engine-priced configuration" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- withAssistant(client, appI18n)
          chat = state.assistant.get
          _        <- signInJan(state, client)
          _        <- chat.toggle
          _        <- chat.send("shiny business cards, 250, both sides, gold foil")
          _        <- state.settled
          messages <- chat.transcript.get
          proposal = messages.last.proposal.get
          ui       <- ZIO.succeed(StorefrontApp.render(state))
          cardHtml <- Dom.renderHtml(ui)
          _        <- state.applyAssistantProposal(proposal)
          _        <- state.settled
          route    <- state.route.get
          draft    <- state.configurator.draft.get
          cmd      <- state.configurator.buildConfigureCmd(draft)
          quote    <- state.configurator.quoteStatus.get
          confirm  <- chat.confirm.config.get
          open     <- chat.open.get
          edited   <- state.configurator.hasUserEdits
          builder  <- Dom.renderHtml(ui)
        yield {
          assert(messages.map(_.role) == List(AssistantRole.Shopper, AssistantRole.Assistant))
          assert(cardHtml.contains("mp-assistant-proposal") && cardHtml.contains("Apply to configurator"))
          assert(cardHtml.contains("Hot Foil Stamping: Gold"))
          assert(route == AppRoute.Builder(Some(proposal.cmd.categoryId), None))
          assert(cmd.categoryId == proposal.cmd.categoryId)
          assert(cmd.components == proposal.cmd.components)
          assert(cmd.specs == proposal.cmd.specs)
          assert(draft.speed == proposal.speed && draft.activePresetId.isEmpty && draft.artworks.isEmpty)
          quote match
            case QuoteStatus.Ready(q) =>
              assert(q.pricing.effectiveQuote.grossTotal == proposal.quote.pricing.effectiveQuote.grossTotal)
            case other => throw new AssertionError(s"configurator quote: $other")
          assert(confirm.isEmpty, "an unedited draft is replaced without asking")
          assert(!open, "the chat window closes so the shopper sees the configurator")
          assert(!edited)
          assert(builder.contains("mp-assistant-launcher"))
        }
      }
    }

    "Assistant asks before a proposal replaces a draft the shopper edited, and \"make it 500\" edits the draft on screen" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- withAssistant(client, appI18n, AppRoute.Builder())
          chat = state.assistant.get
          _          <- signInJan(state, client)
          _          <- state.settled
          pristine   <- state.configurator.hasUserEdits
          _          <- state.configurator.updateSpecs(_.copy(quantity = Quantity.unsafe(1000)))
          edited     <- state.configurator.hasUserEdits
          _          <- chat.toggle
          _          <- chat.send("make it 500")
          _          <- state.settled
          proposal   <- chat.transcript.get.map(_.last.proposal.get)
          _          <- state.applyAssistantProposal(proposal)
          _          <- state.settled
          asked      <- chat.confirm.config.get
          kept       <- state.configurator.draft.get.map(_.specs.quantity.value)
          ui         <- ZIO.succeed(StorefrontApp.render(state))
          dialogHtml <- Dom.renderHtml(ui)
          _          <- asked.get.onConfirm(None)
          _          <- state.settled
          replaced   <- state.configurator.draft.get
          after      <- state.configurator.hasUserEdits
        yield {
          assert(!pristine && edited)
          assert(proposal.cmd.specs.quantity.value == 500, "the edit started from the 1000 pieces on screen")
          assert(asked.isDefined && kept == 1000, "nothing is replaced before the shopper confirms")
          assert(dialogHtml.contains("Replace your configuration?") && dialogHtml.contains("Keep mine"))
          assert(replaced.specs.quantity.value == 500)
          assert(replaced.components.map(_.materialId) == proposal.cmd.components.toList.map(_.materialId))
          assert(!after)
        }
      }
    }

    "The assistant conversation lives in memory only and is cleared on sign-out" in {
      withClient { client =>
        for
          appI18n <- StorefrontTranslations.init(Language.En)
          state   <- withAssistant(client, appI18n)
          chat = state.assistant.get
          _      <- signInJan(state, client)
          _      <- chat.send("I want nice shiny business cards")
          _      <- state.settled
          before <- chat.transcript.get
          _      <- state.signOut
          _      <- state.settled
          after  <- chat.transcript.get
          status <- chat.status.get
          _      <- chat.send("250")
          _      <- state.settled
          guest  <- chat.transcript.get
        yield {
          assert(before.size == 2)
          assert(after.isEmpty && status == AssistantStatus.Idle)
          // The (now guest) shopper may keep chatting, but starts from scratch: "250" no longer answers the
          // signed-in customer's business-card question, so no proposal comes back.
          assert(guest.size == 2 && guest.head.role == AssistantRole.Shopper && guest.forall(_.proposal.isEmpty))
        }
      }
    }
  }

/** Delegates to `underlying`, holding the preset quotes & price matrices of `slowCategory` until `gate` opens. */
private final class GatedStorefrontFacade(
    underlying: StorefrontFacade,
    slowCategory: CategoryId,
    gate: Promise[Nothing, Unit]
) extends StorefrontFacade:
  export underlying.{pricePreset as _, quotePriceMatrix as _, *}

  private def hold(categoryId: CategoryId): UIO[Unit] =
    if categoryId == slowCategory then gate.await else ZIO.unit

  override def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed,
      specsOverride: Option[ProductSpecs],
      sessionToken: Option[SessionToken],
      lang: Language
  ): zio.IO[StorefrontError, ProductBuilderQuoteResult] =
    hold(categoryId) *>
      underlying.pricePreset(categoryId, presetId, currency, speed, specsOverride, sessionToken, lang)

  override def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken],
      promoCode: Option[String]
  ): zio.IO[StorefrontError, PriceMatrix] =
    hold(cmd.categoryId) *> underlying.quotePriceMatrix(cmd, quantities, currency, sessionToken, promoCode)

/** Delegates to `underlying`, recording `pricePreset` and `quotePriceMatrix` calls. */
private final class CountingStorefrontFacade(
    underlying: StorefrontFacade,
    pricedPresets: Ref[List[PresetId]],
    matrixCalls: Ref[Int]
) extends StorefrontFacade:
  export underlying.{pricePreset as _, quotePriceMatrix as _, *}

  override def pricePreset(
      categoryId: CategoryId,
      presetId: PresetId,
      currency: Currency,
      speed: ManufacturingSpeed,
      specsOverride: Option[ProductSpecs],
      sessionToken: Option[SessionToken],
      lang: Language
  ): zio.IO[StorefrontError, ProductBuilderQuoteResult] =
    pricedPresets.update(presetId :: _) *>
      underlying.pricePreset(categoryId, presetId, currency, speed, specsOverride, sessionToken, lang)

  override def quotePriceMatrix(
      cmd: ConfigureProductCmd,
      quantities: List[Quantity],
      currency: Currency,
      sessionToken: Option[SessionToken],
      promoCode: Option[String]
  ): zio.IO[StorefrontError, PriceMatrix] =
    matrixCalls.update(_ + 1) *>
      underlying.quotePriceMatrix(cmd, quantities, currency, sessionToken, promoCode)
