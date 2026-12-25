package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.catalog.{PresetId, ProductCategory}
import mpbuilder.shared.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{Button, Controls, Icons, LoadingIndicators}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.configurator.{ConfiguratorHost, ConfiguratorView, DesignOnlineRequest}
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import mpbuilder.ui.storefront.assistant.AssistantPanel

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
      onDesignOnline: Option[DesignOnlineRequest => UIO[Unit]] = None,
      designStudioHref: Option[String] = None,
      networkActivity: Option[Signal[Int]] = None,
      showDemoNote: Boolean = false
  ): HtmlElement =
    val catalogUI    = CatalogView.render(state, designStudioHref)
    val detailPreset = VarRef[Option[PresetId]](None)
    val accountUI    = AccountView.render(state)
    val orderLinkUI  = OrderLinkView.render(state)
    val cartDrawerUI = CartDrawer.render(state)
    val authModalUI  = AuthModal.render(state)
    val builderHost  = ConfiguratorHost.Storefront(
      onAddToCart = (draft, _) => state.addDraftToCart(draft),
      onQuickOrder = (draft, _) => state.startQuickOrder(draft),
      artworkUpload = state.draftArtworkZone,
      blobLinks = state.blobLinks,
      onPreviewArtwork = (art, ctx) => state.artworkPreview.open(art, contextTitle = ctx),
      onLinkCopied = url => state.notifyLinkCopied(url),
      onArtworkRemoved = () => state.i18n.now("cfg-artwork-removed-toast").flatMap(state.showToast),
      onDesignOnline = onDesignOnline
    )

    val builderUI: Node = ConfiguratorView.render(state.configurator, builderHost, showHeader = true)

    // "Design in Design Studio" from the product detail page: load the preset into the configurator, then open
    // the editor for its first printable part so the finished design attaches to that configuration.
    val designFromDetail: Option[(ProductCategory, PresetId) => UIO[Unit]] =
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
            case _ => ZIO.unit
        yield ()
      }

    div(
      cls := "mp-app",
      networkActivity.map(LoadingIndicators.networkBar(_, state.i18n.t("net-loading"))).getOrElse(emptyNode),
      renderHeader(state, adminHref, designStudioHref),
      // Main Content
      mainTag(
        cls := "mp-container mp-main",
        // The open checkout matters only on its own page: elsewhere a change of it must not remount the page.
        child <-- state.route.signal
          .combineWithFn(state.checkoutSession.signal)((route, open) =>
            route match
              case _: AppRoute.Checkout => (route, open)
              case _                    => (route, None)
          )
          .distinct
          .map({ case (currentRoute, checkoutOpt) =>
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
          })
      ),
      // Footer
      footerTag(
        width           := "100%",
        borderTop       := s"1px solid ${Palette.edge}",
        backgroundColor := surface,
        padding         := "22px 0",
        margin          := "32px 0 0 0",
        div(
          cls := "mp-container",
          flexDirection.row,
          flexWrap       := "wrap",
          justifyContent := "space-between",
          alignItems     := "center",
          gap            := "12px",
          div(
            rowSm,
            logoMark(26),
            span(fontWeight := "700", fontSize := "14px", color := ink, child.text <-- state.i18n.t("brand-name"))
          ),
          div(
            flexDirection.row,
            flexWrap   := "wrap",
            alignItems := "center",
            gap        := "12px",
            if showDemoNote then span(smallText, child.text <-- state.i18n.t("footer-static-note")) else emptyNode,
            adminHref match
              case Some(href) =>
                a(
                  cls    := "mp-btn mp-btn-secondary mp-btn-sm",
                  L.href := href,
                  Icons(Icon.Shield, 14),
                  span(child.text <-- state.i18n.t("nav-admin"))
                )
              case None => emptyNode
          )
        )
      ),
      // Overlays
      state.assistant.fold(emptyNode)(AssistantPanel.render(state, _)),
      cartDrawerUI,
      authModalUI,
      state.artworkPreview.render(state.i18n.language, url => state.notifyLinkCopied(url)),
      renderToast(state)
    )

  private def logoMark(size: Int = 34): Node =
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
  ): Node =
    val headerSignal =
      state.route
        .combineLatest(state.i18n.language)
        .combineLatest(state.authSession)
        .combineLatest(state.currentCustomer)
        .combineLatest(state.cartItemCountSignal)

    def navBtn(icon: Icon, labelKey: String, active: Boolean, action: => UIO[Unit]): Node =
      button(
        typ          := "button",
        cls          := (if active then "mp-btn mp-btn-nav-active mp-btn-sm" else "mp-btn mp-btn-ghost mp-btn-sm"),
        aria.current := (if active then "page" else "false"),
        onClick.run(action),
        Icons(icon, 16),
        span(cls := "mp-nav-label", child.text <-- state.i18n.t(labelKey))
      )

    // The mobile menu lives inside the sticky header so it opens under the header
    // at the current scroll position instead of at the top of the document.
    headerTag(
      cls := "mp-header",
      div(
        cls := "mp-header-inner", // Brand
        button(
          typ        := "button",
          cls        := "mp-btn mp-btn-ghost",
          padding    := "4px 8px 4px 4px",
          gap        := "10px",
          cls        := "mp-hover-clear",
          aria.label := "PrintCraft Studio",
          onClick.run(state.openCatalog),
          logoMark(),
          span(
            fontSize      := "17px",
            fontWeight    := "800",
            letterSpacing := "-0.3px",
            color         := ink,
            child.text <-- state.i18n.t("brand-name")
          )
        ),

        // Navigation & Controls
        child <-- headerSignal.map({ case ((((activeRoute, lang), sessOpt), custOpt), cartCount) =>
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
            minWidth   := "0",
            navTag(
              cls        := "mp-desktop-nav",
              aria.label := (if isCs then "Hlavní navigace" else "Main navigation"),
              navBtn(Icon.Grid, "nav-catalog", isCatalog, state.openCatalog),
              navBtn(Icon.Wand, "nav-builder", isBuilder, state.openBuilder()),
              designStudioHref match
                case Some(href) =>
                  a(
                    cls    := "mp-btn mp-btn-ghost mp-btn-sm",
                    L.href := href,
                    Icons(Icon.Pencil, 16),
                    span(cls := "mp-nav-label", child.text <-- state.i18n.t("nav-design-studio"))
                  )
                case None => emptyNode,
              if sessOpt.isDefined then navBtn(Icon.User, "nav-account", isAccount, state.openAccount) else emptyNode,
              adminHref match
                case Some(href) =>
                  a(
                    cls    := "mp-btn mp-btn-ghost mp-btn-sm",
                    L.href := href,
                    Icons(Icon.Shield, 16),
                    span(cls := "mp-nav-label", child.text <-- state.i18n.t("nav-admin"))
                  )
                case None => emptyNode
            ),

            div(
              cls := "mp-desktop-nav",
              gap := "8px",
              Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l))
            ),

            Controls.themeToggle(state.theme, state.i18n),

            // Account (desktop)
            div(
              cls := "mp-desktop-nav",
              sessOpt match
                case Some(sess) =>
                  button(
                    typ          := "button",
                    cls          := "mp-btn mp-btn-secondary mp-btn-sm",
                    padding      := "3px 10px 3px 3px",
                    gap          := "8px",
                    borderRadius := "999px",
                    onClick.run(state.openAccount),
                    Controls.avatar(sess.displayName, "sm"),
                    span(
                      cls        := "mp-nav-label",
                      fontSize   := "13px",
                      fontWeight := "700",
                      color      := ink,
                      sess.displayName
                    ),
                    custOpt match
                      case Some(c) => tierBadge(c.tier, compact = true)
                      case None    => emptyNode
                  )
                case None =>
                  Button(state.i18n.t("nav-sign-in"), state.authModalOpen.set(true)).small.icon(Icon.LogIn).ui
            ),

            // Cart
            button(
              typ        := "button",
              cls        := "mp-btn mp-btn-primary mp-btn-sm",
              padding    := "7px 12px",
              aria.label := (if isCs then s"Košík ($cartCount)" else s"Cart ($cartCount)"),
              onClick.run(state.cartDrawerOpen.set(true)),
              Icons(Icon.Cart, 16),
              span(cls := "mp-hide-sm", child.text <-- state.i18n.t("nav-cart")),
              Controls.countPill(cartCount)
            ),

            // Mobile menu toggle
            div(
              cls := "mp-mobile-only",
              child <-- state.mobileMenuOpen.map({ open =>
                Controls.iconButton(
                  if open then Icon.Close else Icon.Menu,
                  if isCs then "Menu" else "Menu",
                  state.mobileMenuOpen.updateAndGet(!_).unit,
                  outlined = true
                )
              })
            )
          )
        })
      ),
      renderMobileMenu(state, adminHref, designStudioHref)
    )

  private def renderMobileMenu(
      state: StorefrontState,
      adminHref: Option[String],
      designStudioHref: Option[String]
  ): Node =
    def item(icon: Icon, labelNode: Node, action: => UIO[Unit]): Node =
      button(
        typ            := "button",
        cls            := "mp-btn mp-btn-ghost",
        justifyContent := "flex-start",
        width          := "100%",
        padding        := "11px 12px",
        fontSize       := "15px",
        onClick.run(state.mobileMenuOpen.set(false) *> action),
        Icons(icon, 18),
        labelNode
      )

    div(
      display.contents,
      child <-- state.mobileMenuOpen.map(if _ then
        div(
          display.contents,
          child <-- state.authSession
            .combineLatest(state.currentCustomer)
            .map({ case (sessOpt, custOpt) =>
              div(
                cls       := "mp-mobile-menu",
                animation := "mp-drop-in 160ms ease-out both",
                sessOpt match
                  case Some(sess) =>
                    div(
                      rowMd,
                      padding      := "4px 4px 10px 4px",
                      borderBottom := s"1px solid ${Palette.edge}",
                      Controls.avatar(sess.displayName, "lg"),
                      div(
                        stackXs,
                        span(fontWeight := "700", fontSize := "15px", sess.displayName),
                        custOpt.fold(emptyNode: Node)(c => tierBadge(c.tier, compact = true))
                      )
                    )
                  case None =>
                    Button(
                      state.i18n.t("nav-sign-in"),
                      state.mobileMenuOpen.set(false) *> state.authModalOpen.set(true)
                    ).primary.fullWidth
                      .icon(Icon.LogIn)
                      .ui,
                navTag(
                  flexDirection.column,
                  gap := "2px",
                  item(Icon.Grid, span(child.text <-- state.i18n.t("nav-catalog")), state.openCatalog),
                  item(Icon.Wand, span(child.text <-- state.i18n.t("nav-builder")), state.openBuilder()),
                  designStudioHref match
                    case Some(href) =>
                      a(
                        cls            := "mp-btn mp-btn-ghost",
                        justifyContent := "flex-start",
                        width          := "100%",
                        padding        := "11px 12px",
                        fontSize       := "15px",
                        L.href         := href,
                        Icons(Icon.Pencil, 18),
                        span(child.text <-- state.i18n.t("nav-design-studio"))
                      )
                    case None => emptyNode,
                  if sessOpt.isDefined then
                    item(Icon.User, span(child.text <-- state.i18n.t("nav-account")), state.openAccount)
                  else emptyNode,
                  adminHref match
                    case Some(href) =>
                      a(
                        cls            := "mp-btn mp-btn-ghost",
                        justifyContent := "flex-start",
                        width          := "100%",
                        padding        := "11px 12px",
                        fontSize       := "15px",
                        L.href         := href,
                        Icons(Icon.Shield, 18),
                        span(child.text <-- state.i18n.t("nav-admin"))
                      )
                    case None => emptyNode
                ),
                div(
                  flexDirection.row,
                  gap        := "8px",
                  alignItems := "center",
                  padding    := "10px 0 0 0",
                  borderTop  := s"1px solid ${Palette.edge}",
                  Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l))
                ),
                Controls.themeSegmented(state.theme, state.i18n)
              )
            })
        )
      else emptyNode)
    )

  private def renderToast(state: StorefrontState): Node =
    div(
      display.contents,
      child <-- state.toast.signal.map({
        case None      => emptyNode
        case Some(msg) => Controls.toast(msg, state.dismissToast)
      })
    )
