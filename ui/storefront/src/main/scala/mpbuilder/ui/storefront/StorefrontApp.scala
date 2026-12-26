package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.catalog.{PresetId, ProductCategory}
import mpbuilder.shared.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{Button, Controls, IconButton, Icons, KitMod, LoadingIndicators}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.storefront.assistant.AssistantPanel
import mpbuilder.ui.configurator.{ConfiguratorHost, ConfiguratorView, DesignOnlineRequest}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Complete responsive Storefront SPA shell (Header, Mobile Drawer, Routed Views, Cart Drawer, Auth Modal, Toast & Footer). */
object StorefrontApp:

  /** @param adminHref
    *   link to the staff backoffice ("Admin" in the header, mobile menu and footer): `#/admin` in the unified static
    *   demo, `admin/` in production; `None` hides it.
    * @param showDemoNote
    *   footer note that the page runs entirely client-side (the static demo).
    */
  def render(
      state: StorefrontState,
      adminHref: Option[String] = None,
      onDesignOnline: Option[DesignOnlineRequest => IO[Unit]] = None,
      designStudioHref: Option[String] = None,
      networkActivity: Option[Signal[Int]] = None,
      showDemoNote: Boolean = false
  ): IO[UI] =
    for
      catalogUI    <- CatalogView.render(state, designStudioHref)
      detailPreset <- Ref.init[Option[PresetId]](None)
      accountUI    <- AccountView.render(state)
      orderLinkUI = OrderLinkView.render(state)
      cartDrawerUI <- CartDrawer.render(state)
      signIn       <- IO(SignInSession(state))
    yield
      val builderHost = ConfiguratorHost.Storefront(
        onAddToCart = (draft, _) => state.addDraftToCart(draft),
        onQuickOrder = (draft, _) => state.startQuickOrder(draft),
        artworkUpload = state.draftArtworkZone,
        blobLinks = state.blobLinks,
        onPreviewArtwork = (art, ctx) => state.artworkPreview.open(art, contextTitle = ctx),
        onLinkCopied = url => state.notifyLinkCopied(url),
        onArtworkRemoved = () => state.i18n.now("cfg-artwork-removed-toast").flatMap(state.showToast),
        onDesignOnline = onDesignOnline
      )

      val builderUI: UI = ConfiguratorView.render(state.configurator, builderHost, showHeader = true)

      // "Design in Design Studio" from the product detail page: load the preset into the configurator, then open
      // the editor for its first printable part so the finished design attaches to that configuration.
      val designFromDetail: Option[(ProductCategory, PresetId) => IO[Unit]] =
        onDesignOnline.map { open => (cat: ProductCategory, presetId: PresetId) =>
          for
            _    <- state.openBuilder(Some(cat.id), Some(presetId))
            d    <- state.configurator.draft.get
            lang <- state.i18n.currentLanguage
            _    <- d.components.find(c => cat.templateFor(c.key).forall(_.printable)) match
              case Some(comp) if d.categoryId == cat.id =>
                open(
                  DesignOnlineRequest(
                    categoryId = cat.id,
                    categoryName = cat.name(Language.En),
                    componentKey = comp.key,
                    componentLabel = cat.templateFor(comp.key).map(_.label(lang)).getOrElse(comp.key.value),
                    trimSize = d.specs.dimensions.finishedBoundingBox,
                    pageCount = d.specs.binding.map(_.totalPages),
                    designId = d.designs.get(comp.key)
                  )
                )
              case _ => IO.unit
          yield ()
        }

      div(
        cls := "mp-app",
        networkActivity.map(LoadingIndicators.networkBar(_, state.i18n.t("net-loading"))).getOrElse(UI.empty),
        renderHeader(state, adminHref, designStudioHref), // Main Content
        mainTag(
          cls := "mp-container mp-main",
          state.route.combineLatest(state.checkoutSession).render { case (currentRoute, checkoutOpt) =>
            currentRoute match
              case AppRoute.Catalog              => catalogUI
              case AppRoute.ProductDetail(catId) =>
                ProductDetailView.render(state, catId, detailPreset, designFromDetail, designStudioHref)
              case AppRoute.Builder(_, _) => builderUI
              case AppRoute.Checkout(_)   =>
                checkoutOpt match
                  case Some(sess) => CheckoutView.render(state, sess)
                  case None       => catalogUI
              case AppRoute.Account      => accountUI
              case AppRoute.OrderLink(_) => orderLinkUI
          }
        ), // Footer
        footerTag(
          width           := "100%",
          borderTop       := s"1px solid ${Palette.borderDefault}",
          backgroundColor := surface,
          padding         := "22px 0px",
          margin          := "32px 0px 0px 0px",
          div(
            cls := "mp-container",
            flexDirection.row,
            flexWrap       := "wrap",
            justifyContent := "space-between",
            alignItems     := "center",
            gap            := "12px",
            div(
              cls := "mp-row-sm",
              logoMark(26),
              span(fontWeight := ("700"), fontSize := "14px", color := ink, state.i18n.t("brand-name"))
            ),
            div(
              flexDirection.row,
              flexWrap   := "wrap",
              alignItems := "center",
              gap        := "12px",
              if showDemoNote then span(cls := "mp-small", state.i18n.t("footer-static-note")) else UI.empty,
              (adminHref match
                case Some(href) =>
                  Button(state.i18n.t("nav-admin"))(_.small, _.icon := Icon.Shield, _.href := href)
                case None => UI.empty
              )
            )
          )
        ), // Overlays
        state.assistant.fold(UI.empty)(AssistantPanel.render(state, _)),
        cartDrawerUI,
        AuthModal.render(state, signIn),
        state.artworkPreview.render(state.i18n.language, url => state.notifyLinkCopied(url)),
        renderToast(state)
      )

  private def logoMark(size: Int = 34): UI =
    div(
      cls    := "mp-logo-mark",
      width  := s"${size}px",
      height := s"${size}px",
      Icons(Icon.Printer, (size * 0.55).toInt, 2.0)
    )

  private def renderHeader(
      state: StorefrontState,
      adminHref: Option[String],
      designStudioHref: Option[String]
  ): UI =
    val headerSignal =
      state.route
        .combineLatest(state.i18n.language)
        .combineLatest(state.authSession)
        .combineLatest(state.currentCustomer)
        .combineLatest(state.cartItemCountSignal)

    def navItem(icon: Icon, labelKey: String)(mods: KitMod[Button.Options]*): UI =
      val look: Seq[KitMod[Button.Options]] = Seq(_.ghost, _.small, _.icon := icon, _.iconOnCompact)
      Button(state.i18n.t(labelKey))((look ++ mods)*)

    // The mobile menu lives inside the sticky header so it opens under the header
    // at the current scroll position instead of at the top of the document.
    headerTag(
      cls := "mp-header",
      div(
        cls := "mp-header-inner", // Brand
        button(
          typ        := "button",
          cls        := "mp-brand",
          aria.label := "PrintCraft Studio",
          onClick.run(state.openCatalog),
          logoMark(),
          span(
            fontSize      := "17px",
            fontWeight    := ("800"),
            letterSpacing := "-0.3px",
            color         := ink,
            state.i18n.t("brand-name")
          )
        ), // Navigation & Controls
        headerSignal.render { case ((((activeRoute, lang), sessOpt), custOpt), cartCount) =>
          val isCatalog = activeRoute match
            case AppRoute.Catalog | _: AppRoute.ProductDetail => true
            case _                                            => false
          val isBuilder = activeRoute.isInstanceOf[AppRoute.Builder]
          val isAccount = activeRoute == AppRoute.Account
          val isCs      = lang == Language.Cs

          div(
            flexDirection.row,
            alignItems := "center",
            gap        := "10px",
            flexWrap   := "nowrap",
            minWidth   := "0px",
            navTag(
              cls        := "mp-desktop-nav",
              aria.label := (if isCs then "Hlavní navigace" else "Main navigation"),
              navItem(Icon.Grid, "nav-catalog")(_.current := isCatalog, onClick.run(state.openCatalog)),
              navItem(Icon.Wand, "nav-builder")(_.current := isBuilder, onClick.run(state.openBuilder())),
              (designStudioHref match
                case Some(href) =>
                  navItem(Icon.Pencil, "nav-design-studio")(_.href := href)
                case None => UI.empty
              ),
              if sessOpt.isDefined then
                navItem(Icon.User, "nav-account")(_.current := isAccount, onClick.run(state.openAccount))
              else UI.empty,
              (adminHref match
                case Some(href) =>
                  navItem(Icon.Shield, "nav-admin")(_.href := href)
                case None => UI.empty
              )
            ),
            div(
              cls := "mp-desktop-nav",
              gap := "8px",
              Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l))
            ),
            Controls.themeToggle(state.theme, state.i18n), // Account (desktop)
            div(
              cls := "mp-desktop-nav",
              (sessOpt match
                case Some(sess) =>
                  Button(sess.displayName)(
                    _.extraSmall,
                    _.leading(Controls.avatar(sess.displayName, "sm")),
                    _.trailing(custOpt.fold(UI.empty)(c => tierBadge(c.tier, compact = true))),
                    _.iconOnCompact,
                    onClick.run(state.openAccount)
                  )
                case None =>
                  Button(state.i18n.t("nav-sign-in"))(
                    _.small,
                    _.icon := Icon.LogIn,
                    _.iconOnCompact,
                    onClick.run(state.authModalOpen.set(true))
                  )
              )
            ), // Cart
            Button(state.i18n.t("nav-cart"))(
              _.primary,
              _.small,
              _.icon   := Icon.Cart,
              _.count  := cartCount,
              _.spoken := (if isCs then s"Košík ($cartCount)" else s"Cart ($cartCount)"),
              _.iconOnPhone,
              onClick.run(state.cartDrawerOpen.set(true))
            ), // Mobile menu toggle
            div(
              cls := "mp-mobile-only",
              IconButton(
                state.mobileMenuOpen.signal.map(if _ then Icon.Close else Icon.Menu),
                state.i18n.t("nav-menu")
              )(
                _.outlined,
                _.expanded <-- state.mobileMenuOpen.signal,
                onClick.run(state.mobileMenuOpen.update(!_))
              )
            )
          )
        }
      ),
      renderMobileMenu(state, adminHref, designStudioHref)
    )

  private def renderMobileMenu(
      state: StorefrontState,
      adminHref: Option[String],
      designStudioHref: Option[String]
  ): UI =
    def item(icon: Icon, labelKey: String)(mods: KitMod[Button.Options]*): UI =
      val look: Seq[KitMod[Button.Options]] = Seq(_.ghost, _.large, _.fullWidth, _.alignStart, _.icon := icon)
      Button(state.i18n.t(labelKey))((look ++ mods)*)
    def goTo(page: IO[Unit]): KitMod[Button.Options] = onClick.run(state.mobileMenuOpen.set(false) *> page)

    UI.when(state.mobileMenuOpen)(
      state.authSession.combineLatest(state.currentCustomer).render { case (sessOpt, custOpt) =>
        div(
          cls       := "mp-mobile-menu",
          animation := s"${"mp-drop-in"} 160ms ease-out both",
          (sessOpt match
            case Some(sess) =>
              div(
                cls          := "mp-row-md",
                padding      := "4px 4px 10px 4px",
                borderBottom := s"1px solid ${Palette.borderDefault}",
                Controls.avatar(sess.displayName, "lg"),
                div(
                  cls := "mp-stack-xs",
                  span(fontWeight := ("700"), fontSize := "15px", sess.displayName),
                  custOpt.fold(UI.empty: UI)(c => tierBadge(c.tier, compact = true))
                )
              )
            case None =>
              Button(state.i18n.t("nav-sign-in"))(
                _.primary,
                _.fullWidth,
                _.icon := Icon.LogIn,
                goTo(state.authModalOpen.set(true))
              )
          ),
          navTag(
            flexDirection.column,
            gap := "2px",
            item(Icon.Grid, "nav-catalog")(goTo(state.openCatalog)),
            item(Icon.Wand, "nav-builder")(goTo(state.openBuilder())),
            (designStudioHref match
              case Some(href) =>
                item(Icon.Pencil, "nav-design-studio")(_.href := href)
              case None => UI.empty
            ),
            if sessOpt.isDefined then item(Icon.User, "nav-account")(goTo(state.openAccount))
            else UI.empty,
            (adminHref match
              case Some(href) =>
                item(Icon.Shield, "nav-admin")(_.href := href)
              case None => UI.empty
            )
          ),
          div(
            flexDirection.row,
            gap        := "8px",
            alignItems := "center",
            padding    := "10px 0px 0px 0px",
            borderTop  := s"1px solid ${Palette.borderDefault}",
            Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l))
          ),
          Controls.themeSegmented(state.theme, state.i18n)
        )
      }
    )

  private def renderToast(state: StorefrontState): UI =
    state.toast.render {
      case None      => UI.empty
      case Some(msg) => Controls.toast(msg, state.dismissToast)
    }
