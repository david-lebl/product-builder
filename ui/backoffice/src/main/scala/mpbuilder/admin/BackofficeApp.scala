package mpbuilder.admin

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.theme.AdminTheme.AdminPalette.*
import mpbuilder.admin.views.*
import mpbuilder.shared.Language
import mpbuilder.ui.shared.components.CommonComponents.*
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{Controls, Icons, LoadingIndicators}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Complete responsive Backoffice SPA shell (Login gate, Left Sidebar, Mobile Nav, Topbar, Routed Views & Toasts). */
object BackofficeApp:

  def render(
      state: BackofficeState,
      onBackToStorefront: Option[() => Any] = None,
      networkActivity: Option[Signal[Int]] = None
  ): HtmlElement =
    val loginUI       = AdminLoginView.render(state, onBackToStorefront)
    val orderIntakeUI = OrderIntakeView.render(state)
    val orderDetailUI = OrderDetailView.render(state)
    val catalogMgrUI  = CatalogManagerView.render(state)
    val pricingMgrUI  = PricingManagerView.render(state)
    val customerMgrUI = CustomerManagerView.render(state)
    val staffSetUI    = StaffSettingsView.render(state)
    val shellUI       =
      div(
        display.contents,
        child <-- state.auth.map({
          case None            => loginUI
          case Some(staffAuth) =>
            div(
              cls := "mp-admin-shell", // Desktop Left Sidebar
              renderSidebar(state, staffAuth, onBackToStorefront),

              // Fluid Workspace
              div(
                cls := "mp-admin-workspace", // Sticky wrapper so the mobile nav opens under the topbar at the current scroll position
                div(
                  cls := "mp-admin-topbar-wrap",
                  renderTopbar(state, staffAuth, onBackToStorefront),
                  renderMobileNav(state, onBackToStorefront)
                ),
                mainTag(
                  cls := "mp-admin-content", // Dismissible error banner
                  child <-- state.errorBanner.map({
                    case None      => emptyNode: Node
                    case Some(err) =>
                      div(
                        role := "alert",
                        rowBetween,
                        padding         := "10px 10px 10px 14px",
                        borderRadius    := "12px",
                        backgroundColor := roseSoft,
                        border          := s"1px solid ${roseBorder}",
                        color           := roseInk,
                        div(rowSm, Icons(Icon.AlertTriangle, 17), span(fontSize := "13px", fontWeight := "600", err)),
                        button(
                          cls        := "mp-icon-btn mp-icon-btn-sm",
                          color      := roseInk,
                          aria.label := "Dismiss",
                          onClick.run(state.dismissError),
                          Icons(Icon.Close, 15)
                        )
                      )
                  }),

                  // Routed View
                  child <-- state.route.map({
                    case AdminRoute.Dashboard        => DashboardView.render(state)
                    case AdminRoute.Orders           => orderIntakeUI
                    case AdminRoute.OrderDetail(_)   => orderDetailUI
                    case AdminRoute.Catalog          => catalogMgrUI
                    case AdminRoute.Pricing          => pricingMgrUI
                    case AdminRoute.Customers        => customerMgrUI
                    case AdminRoute.StaffAndSettings => staffSetUI
                  })
                )
              )
            )
        })
      )

    div(
      display.contents,
      networkActivity.map(LoadingIndicators.networkBar(_, state.i18n.t("net-loading"))).getOrElse(emptyNode),
      shellUI,
      state.artworkPreview.render(state.i18n.language, url => state.notifyLinkCopied(url)),
      renderToast(state)
    )

  private final case class NavItem(route: AdminRoute, icon: Icon, labelKey: String)

  private val navItems: List[NavItem] = List(
    NavItem(AdminRoute.Dashboard, Icon.Dashboard, "adm-nav-dashboard"),
    NavItem(AdminRoute.Orders, Icon.Inbox, "adm-nav-orders"),
    NavItem(AdminRoute.Catalog, Icon.Layers, "adm-nav-catalog"),
    NavItem(AdminRoute.Pricing, Icon.Tag, "adm-nav-pricing"),
    NavItem(AdminRoute.Customers, Icon.Users, "adm-nav-customers"),
    NavItem(AdminRoute.StaffAndSettings, Icon.Settings, "adm-nav-settings")
  )

  private def isActive(item: NavItem, active: AdminRoute): Boolean = (item.route, active) match
    case (AdminRoute.Orders, AdminRoute.OrderDetail(_)) => true
    case (r, a)                                         => r == a

  private def navCount(item: NavItem, dashOpt: Option[mpbuilder.backoffice.BackofficeDashboardSummary]): Option[Int] =
    item.route match
      case AdminRoute.Orders    => dashOpt.map(_.ordersAwaitingIntake).filter(_ > 0)
      case AdminRoute.Customers => dashOpt.map(_.pendingB2BCustomers).filter(_ > 0)
      case _                    => None

  private def renderSidebar(
      state: BackofficeState,
      staffAuth: mpbuilder.backoffice.StaffAuthResult,
      onBackToStorefront: Option[() => Any]
  ): Node =
    val navSignal = state.route.combineLatest(state.dashboard)

    div(
      cls := "mp-admin-sidebar", // Brand Header
      div(
        flexDirection.row,
        alignItems := "center",
        gap        := "11px",
        padding    := "4px 6px 8px 6px",
        div(cls := "mp-logo-mark", Icons(Icon.Printer, 19)),
        div(
          flexDirection.column,
          gap      := "1px",
          minWidth := "0",
          span(
            fontSize      := "15px",
            fontWeight    := "800",
            letterSpacing := "-0.2px",
            color         := "white",
            child.text <-- state.i18n.t("brand-name")
          ),
          span(
            fontSize   := "11px",
            color      := sidebarMuted,
            fontWeight := "600",
            child.text <-- state.i18n.t("adm-brand-subtitle")
          )
        )
      ),

      // Navigation Links
      child <-- navSignal.map({ case (activeRoute, dashOpt) =>
        navTag(
          flexDirection.column,
          gap        := "3px",
          flexGrow   := 1.0,
          aria.label := "Backoffice",
          navItems.map { item =>
            val active = isActive(item, activeRoute)
            button(
              cls          := (if active then "mp-admin-nav-btn-active" else "mp-admin-nav-btn"),
              aria.current := (if active then "page" else "false"),
              onClick.run(state.navigate(item.route)),
              span(color := (if active then sidebarAccent else sidebarMuted), flexDirection.row, Icons(item.icon, 18)),
              span(flexGrow := 1.0, minWidth := "0", child.text <-- state.i18n.t(item.labelKey)),
              navCount(item, dashOpt) match
                case Some(cnt) => span(cls := "mp-admin-nav-count", cnt.toString)
                case None      => emptyNode
            )
          }
        )
      }),

      // Staff Profile Card
      div(
        cls := "mp-admin-profile",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          Controls.avatar(staffAuth.employee.displayName.value),
          div(
            flexDirection.column,
            gap      := "1px",
            minWidth := "0",
            flexGrow := 1.0,
            span(fontSize := "13px", fontWeight := "700", color := "white", staffAuth.employee.displayName.value),
            span(
              fontSize     := "11px",
              color        := sidebarMuted,
              overflow     := "hidden",
              textOverflow := "ellipsis",
              whiteSpace   := "nowrap",
              staffAuth.employee.email.value
            )
          )
        ),
        div(
          rowWrap,
          gap := "4px",
          staffAuth.employee.roles.toList.sortBy(_.ordinal).map { r =>
            span(
              padding         := "2px 7px",
              borderRadius    := "6px",
              backgroundColor := sidebarHover,
              color           := sidebarText,
              fontSize        := "10px",
              fontWeight      := "700",
              letterSpacing   := "0.3px",
              r.toString
            )
          }
        ),
        div(
          flexDirection.row,
          gap := "6px",
          onBackToStorefront match
            case Some(goBack) =>
              button(
                cls := "mp-admin-side-btn",
                onClick.run(goBack()),
                Icons(Icon.Store, 15),
                span(child.text <-- state.i18n.t("adm-back-to-storefront"))
              )
            case None => emptyNode,
          button(
            cls        := "mp-admin-side-btn",
            flexGrow   := 0.0,
            aria.label := "Sign out",
            onClick.run(state.logout),
            Icons(Icon.LogOut, 15)
          )
        )
      )
    )

  private def renderTopbar(
      state: BackofficeState,
      staffAuth: mpbuilder.backoffice.StaffAuthResult,
      onBackToStorefront: Option[() => Any]
  ): Node =
    headerTag(
      cls := "mp-admin-topbar",
      div(
        rowSm,
        minWidth := "0",
        div(
          cls := "mp-mobile-only",
          child <-- state.mobileNavOpen.map({ open =>
            Controls.iconButton(
              if open then Icon.Close else Icon.Menu,
              "Menu",
              state.mobileNavOpen.update(!_),
              outlined = true
            )
          })
        ),
        // Breadcrumb: Backoffice / <Section>
        child <-- state.route.map({ r =>
          val item = navItems.find(i => isActive(i, r)).getOrElse(navItems.head)
          div(
            rowSm,
            minWidth   := "0",
            aria.label := "Breadcrumb",
            span(
              cls        := "mp-hide-sm",
              fontSize   := "14px",
              fontWeight := "600",
              color      := inkMuted,
              child.text <-- state.i18n.t("adm-brand-subtitle")
            ),
            span(cls   := "mp-hide-sm", color := edgeStrong, flexDirection.row, Icons(Icon.ChevronRight, 15)),
            span(color := brand, flexDirection.row, Icons(item.icon, 17)),
            span(
              fontSize   := "15px",
              fontWeight := "700",
              color      := ink,
              whiteSpace := "nowrap",
              child.text <-- state.i18n.t(item.labelKey)
            )
          )
        })
      ),
      div(
        rowSm,
        onBackToStorefront match
          case Some(goBack) =>
            button(
              cls := "mp-btn mp-btn-ghost mp-btn-sm mp-hide-sm",
              onClick.run(goBack()),
              Icons(Icon.Store, 15),
              span(child.text <-- state.i18n.t("adm-back-to-storefront"))
            )
          case None => emptyNode,
        div(
          cls := "mp-hide-sm",
          Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l))
        ),
        Controls.themeToggle(state.theme, state.i18n),
        child <-- state.i18n.language.map({ lang =>
          Controls
            .iconButton(
              Icon.Refresh,
              if lang == Language.Cs then "Obnovit" else "Refresh",
              UiRuntime.run(state.refreshCurrentRoute)
            )
        }),
        div(width := "1px", height := "24px", backgroundColor := Palette.edge, margin := "0 4px", cls := "mp-hide-sm"),
        button(
          cls          := "mp-btn mp-btn-ghost mp-btn-sm",
          padding      := "3px 10px 3px 3px",
          borderRadius := "999px",
          onClick.run(state.logout),
          Controls.avatar(staffAuth.employee.displayName.value, "sm"),
          span(cls := "mp-hide-sm", child.text <-- state.i18n.t("adm-sign-out")),
          Icons(Icon.LogOut, 15)
        )
      )
    )

  private def renderMobileNav(
      state: BackofficeState,
      onBackToStorefront: Option[() => Any]
  ): Node =
    div(
      display.contents,
      child <-- state.mobileNavOpen.map(if _ then
        div(
          display.contents,
          child <-- state.route.map({ activeRoute =>
            div(
              cls := "mp-admin-mobile-nav",
              navItems.map { item =>
                val active = isActive(item, activeRoute)
                button(
                  cls            := (if active then "mp-btn mp-btn-nav-active" else "mp-btn mp-btn-ghost"),
                  justifyContent := "flex-start",
                  width          := "100%",
                  padding        := "10px 12px",
                  onClick.run {
                    state.mobileNavOpen.set(false)
                    state.navigate(item.route)
                  },
                  Icons(item.icon, 18),
                  span(child.text <-- state.i18n.t(item.labelKey))
                )
              },
              div(
                flexDirection.row,
                gap        := "8px",
                alignItems := "center",
                padding    := "10px 0 2px 0",
                borderTop  := s"1px solid ${Palette.edge}",
                Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l)),
                onBackToStorefront match
                  case Some(goBack) =>
                    button(
                      cls      := "mp-btn mp-btn-secondary mp-btn-sm",
                      flexGrow := 1.0,
                      onClick.run {
                        state.mobileNavOpen.set(false)
                        goBack()
                      },
                      Icons(Icon.Store, 15),
                      span(child.text <-- state.i18n.t("adm-back-to-storefront"))
                    )
                  case None => emptyNode
              )
            )
          })
        )
      else emptyNode)
    )

  private def renderToast(state: BackofficeState): Node =
    div(
      display.contents,
      child <-- state.toast.signal.map({
        case None      => emptyNode
        case Some(msg) => Controls.toast(msg, state.dismissToast)
      })
    )
