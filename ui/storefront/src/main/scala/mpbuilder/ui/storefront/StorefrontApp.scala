package mpbuilder.ui.storefront

import kyo.*
import kyo.UI.*
import kyo.Style.*
import mpbuilder.catalog.{PresetId, ProductCategory}
import mpbuilder.shared.*
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{Controls, Icons, LoadingIndicators}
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
      onDesignOnline: Option[DesignOnlineRequest => Unit < Async] = None,
      designStudioHref: Option[String] = None,
      networkActivity: Option[Signal[Int]] = None,
      showDemoNote: Boolean = false
  ): UI < Async =
    for
      catalogUI    <- CatalogView.render(state, designStudioHref)
      detailPreset <- Signal.initRef[Option[PresetId]](None)
      accountUI    <- AccountView.render(state)
      orderLinkUI = OrderLinkView.render(state)
      cartDrawerUI <- CartDrawer.render(state)
      authModalUI  <- AuthModal.render(state)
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
      val designFromDetail: Option[(ProductCategory, PresetId) => Unit < Async] =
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
              case _ => Kyo.unit
          yield ()
        }

      div.cssClass("mp-app")(
        networkActivity.map(LoadingIndicators.networkBar(_, state.i18n.t("net-loading"))).getOrElse(UI.empty),
        renderHeader(state, adminHref, designStudioHref),
        // Main Content
        main.cssClass("mp-container mp-main")(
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
        ),
        // Footer
        footer.style(
          Style
            .width(100.pct)
            .borderTop(1.px, Palette.border)
            .bg(surface)
            .padding(22.px, 0.px)
            .margin(32.px, 0.px, 0.px, 0.px)
        )(
          div
            .cssClass("mp-container")
            .style(
              Style.row.flexWrap(FlexWrap.wrap).justify(Justification.spaceBetween).align(Alignment.center).gap(12.px)
            )(
              div.style(rowSm)(
                logoMark(26),
                span(state.i18n.t("brand-name")).style(Style.fontWeight(FontWeight.w700).fontSize(14.px).color(ink))
              ),
              div.style(Style.row.flexWrap(FlexWrap.wrap).align(Alignment.center).gap(12.px))(
                if showDemoNote then span(state.i18n.t("footer-static-note")).style(smallText) else UI.empty,
                adminHref match
                  case Some(href) =>
                    a.cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                      .href(UI.Href.Path(href))(Icons(Icon.Shield, 14), span(state.i18n.t("nav-admin")))
                  case None => UI.empty
              )
            )
        ),
        // Overlays
        state.assistant.fold(UI.empty: UI)(AssistantPanel.render(state, _)),
        cartDrawerUI,
        authModalUI,
        state.artworkPreview.render(state.i18n.language, url => state.notifyLinkCopied(url)),
        renderToast(state)
      )

  private def logoMark(size: Int = 34): UI =
    div
      .cssClass("mp-logo-mark")
      .style(Style.width(size.px).height(size.px))(Icons(Icon.Printer, (size * 0.55).toInt, 2.0))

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

    def navBtn(icon: Icon, labelKey: String, active: Boolean, action: => Unit < Async): UI =
      button
        .cssClass(if active then "mp-btn mp-btn-nav-active mp-btn-sm" else "mp-btn mp-btn-ghost mp-btn-sm")
        .aria("current", if active then "page" else "false")
        .onClick(action)(Icons(icon, 16), span(state.i18n.t(labelKey)).cssClass("mp-nav-label"))

    // The mobile menu lives inside the sticky header so it opens under the header
    // at the current scroll position instead of at the top of the document.
    header.cssClass("mp-header")(
      div.cssClass("mp-header-inner")(
        // Brand
        button
          .cssClass("mp-btn mp-btn-ghost")
          .style(Style.padding(4.px, 8.px, 4.px, 4.px).gap(10.px).hover(Style.bg(Color.transparent)))
          .aria("label", "PrintCraft Studio")
          .onClick(state.openCatalog)(
            logoMark(),
            span(state.i18n.t("brand-name"))
              .style(Style.fontSize(17.px).fontWeight(FontWeight.w800).letterSpacing((-0.3).px).color(ink))
          ),

        // Navigation & Controls
        headerSignal.render { case ((((activeRoute, lang), sessOpt), custOpt), cartCount) =>
          val isCatalog = activeRoute match
            case AppRoute.Catalog | _: AppRoute.ProductDetail => true
            case _                                            => false
          val isBuilder = activeRoute.isInstanceOf[AppRoute.Builder]
          val isAccount = activeRoute == AppRoute.Account
          val isCs      = lang == Language.Cs

          div.style(Style.row.align(Alignment.center).gap(10.px).flexWrap(FlexWrap.noWrap).minWidth(0.px))(
            nav
              .cssClass("mp-desktop-nav")
              .aria("label", if isCs then "Hlavní navigace" else "Main navigation")(
                navBtn(Icon.Grid, "nav-catalog", isCatalog, state.openCatalog),
                navBtn(Icon.Wand, "nav-builder", isBuilder, state.openBuilder()),
                designStudioHref match
                  case Some(href) =>
                    a.cssClass("mp-btn mp-btn-ghost mp-btn-sm")
                      .href(UI.Href.Path(href))(
                        Icons(Icon.Pencil, 16),
                        span(state.i18n.t("nav-design-studio")).cssClass("mp-nav-label")
                      )
                  case None => UI.empty,
                if sessOpt.isDefined then navBtn(Icon.User, "nav-account", isAccount, state.openAccount) else UI.empty,
                adminHref match
                  case Some(href) =>
                    a.cssClass("mp-btn mp-btn-ghost mp-btn-sm")
                      .href(UI.Href.Path(href))(
                        Icons(Icon.Shield, 16),
                        span(state.i18n.t("nav-admin")).cssClass("mp-nav-label")
                      )
                  case None => UI.empty
              ),

            div
              .cssClass("mp-desktop-nav")
              .style(Style.gap(8.px))(
                Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l))
              ),

            Controls.themeToggle(state.theme, state.i18n),

            // Account (desktop)
            div.cssClass("mp-desktop-nav")(
              sessOpt match
                case Some(sess) =>
                  button
                    .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                    .style(Style.padding(3.px, 10.px, 3.px, 3.px).gap(8.px).rounded(999.px))
                    .onClick(state.openAccount)(
                      Controls.avatar(sess.displayName, "sm"),
                      span(sess.displayName)
                        .cssClass("mp-nav-label")
                        .style(Style.fontSize(13.px).fontWeight(FontWeight.w700).color(ink)),
                      custOpt match
                        case Some(c) => tierBadge(c.tier, compact = true)
                        case None    => UI.empty
                    )
                case None =>
                  button
                    .cssClass("mp-btn mp-btn-secondary mp-btn-sm")
                    .onClick(state.authModalOpen.set(true))(
                      Icons(Icon.LogIn, 15),
                      span(state.i18n.t("nav-sign-in")).cssClass("mp-nav-label")
                    )
            ),

            // Cart
            button
              .cssClass("mp-btn mp-btn-primary mp-btn-sm")
              .style(Style.padding(7.px, 12.px))
              .aria("label", if isCs then s"Košík ($cartCount)" else s"Cart ($cartCount)")
              .onClick(state.cartDrawerOpen.set(true))(
                Icons(Icon.Cart, 16),
                span(state.i18n.t("nav-cart")).cssClass("mp-hide-sm"),
                Controls.countPill(cartCount)
              ),

            // Mobile menu toggle
            div.cssClass("mp-mobile-only")(
              state.mobileMenuOpen.render { open =>
                Controls.iconButton(
                  if open then Icon.Close else Icon.Menu,
                  if isCs then "Menu" else "Menu",
                  state.mobileMenuOpen.updateAndGet(!_).unit,
                  outlined = true
                )
              }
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
    def item(icon: Icon, labelNode: UI, action: => Unit < Async): UI =
      button
        .cssClass("mp-btn mp-btn-ghost")
        .style(Style.justify(Justification.start).width(100.pct).padding(11.px, 12.px).fontSize(15.px))
        .onClick(state.mobileMenuOpen.set(false).andThen(action))(Icons(icon, 18), labelNode)

    UI.when(state.mobileMenuOpen)(
      state.authSession.combineLatest(state.currentCustomer).render { case (sessOpt, custOpt) =>
        div
          .cssClass("mp-mobile-menu")
          .style(Style.animation("mp-drop-in", 160, Easing.easeOut))(
            sessOpt match
              case Some(sess) =>
                div.style(rowMd.padding(4.px, 4.px, 10.px, 4.px).borderBottom(1.px, Palette.border))(
                  Controls.avatar(sess.displayName, "lg"),
                  div.style(stackXs)(
                    span(sess.displayName).style(Style.fontWeight(FontWeight.w700).fontSize(15.px)),
                    custOpt.fold(UI.empty: UI)(c => tierBadge(c.tier, compact = true))
                  )
                )
              case None =>
                button
                  .cssClass("mp-btn mp-btn-primary")
                  .style(Style.width(100.pct))
                  .onClick(state.mobileMenuOpen.set(false).andThen(state.authModalOpen.set(true)))(
                    Icons(Icon.LogIn, 16),
                    span(state.i18n.t("nav-sign-in"))
                  ),
            nav.style(Style.column.gap(2.px))(
              item(Icon.Grid, span(state.i18n.t("nav-catalog")), state.openCatalog),
              item(Icon.Wand, span(state.i18n.t("nav-builder")), state.openBuilder()),
              designStudioHref match
                case Some(href) =>
                  a.cssClass("mp-btn mp-btn-ghost")
                    .style(Style.justify(Justification.start).width(100.pct).padding(11.px, 12.px).fontSize(15.px))
                    .href(UI.Href.Path(href))(Icons(Icon.Pencil, 18), span(state.i18n.t("nav-design-studio")))
                case None => UI.empty,
              if sessOpt.isDefined then item(Icon.User, span(state.i18n.t("nav-account")), state.openAccount)
              else UI.empty,
              adminHref match
                case Some(href) =>
                  a.cssClass("mp-btn mp-btn-ghost")
                    .style(Style.justify(Justification.start).width(100.pct).padding(11.px, 12.px).fontSize(15.px))
                    // No onClick: Kyo UI prevents the default navigation of an anchor that has a click handler.
                    .href(UI.Href.Path(href))(Icons(Icon.Shield, 18), span(state.i18n.t("nav-admin")))
                case None => UI.empty
            ),
            div.style(
              Style.row
                .gap(8.px)
                .align(Alignment.center)
                .padding(10.px, 0.px, 0.px, 0.px)
                .borderTop(1.px, Palette.border)
            )(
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
