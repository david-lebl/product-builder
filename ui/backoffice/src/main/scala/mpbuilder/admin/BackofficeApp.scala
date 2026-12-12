package mpbuilder.admin

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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
      onBackToStorefront: Option[() => IO[Unit]] = None,
      networkActivity: Option[Signal[Int]] = None
  ): IO[UI] =
    for
      loginUI       <- AdminLoginView.render(state, onBackToStorefront)
      orderIntakeUI <- OrderIntakeView.render(state)
      orderDetailUI <- OrderDetailView.render(state)
      catalogMgrUI  <- CatalogManagerView.render(state)
      pricingMgrUI  <- PricingManagerView.render(state)
      customerMgrUI <- CustomerManagerView.render(state)
      staffSetUI    <- StaffSettingsView.render(state)
    yield
      val shellUI =
        state.auth.render {
          case None            => loginUI
          case Some(staffAuth) =>
            div(
              cls := "mp-admin-shell", // Desktop Left Sidebar
              renderSidebar(state, staffAuth, onBackToStorefront), // Fluid Workspace
              div(
                cls := "mp-admin-workspace", // Sticky wrapper so the mobile nav opens under the topbar at the current scroll position
                div(
                  cls := "mp-admin-topbar-wrap",
                  renderTopbar(state, staffAuth, onBackToStorefront),
                  renderMobileNav(state, onBackToStorefront)
                ),
                mainTag(
                  cls := "mp-admin-content", // Dismissible error banner
                  state.errorBanner.render {
                    case None      => UI.empty: UI
                    case Some(err) =>
                      div(
                        role            := "alert",
                        cls             := "mp-row-between",
                        padding         := "10px 10px 10px 14px",
                        borderRadius    := "12px",
                        backgroundColor := roseSoft,
                        border          := s"1px solid ${roseBorder}",
                        color           := roseInk,
                        div(
                          cls := "mp-row-sm",
                          Icons(Icon.AlertTriangle, 17),
                          span(fontSize := "13px", fontWeight := ("600"), err)
                        ),
                        button(
                          cls        := "mp-icon-btn mp-icon-btn-sm",
                          color      := roseInk,
                          aria.label := "Dismiss",
                          onClick.run(state.dismissError),
                          Icons(Icon.Close, 15)
                        )
                      )
                  }, // Routed View
                  state.route.render {
                    case AdminRoute.Dashboard        => DashboardView.render(state)
                    case AdminRoute.Orders           => orderIntakeUI
                    case AdminRoute.OrderDetail(_)   => orderDetailUI
                    case AdminRoute.Catalog          => catalogMgrUI
                    case AdminRoute.Pricing          => pricingMgrUI
                    case AdminRoute.Customers        => customerMgrUI
                    case AdminRoute.StaffAndSettings => staffSetUI
                  }
                )
              )
            )
        }

      UI.fragment(
        networkActivity.map(LoadingIndicators.networkBar(_, state.i18n.t("net-loading"))).getOrElse(UI.empty),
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
      onBackToStorefront: Option[() => IO[Unit]]
  ): UI =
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
          minWidth := "0px",
          span(
            fontSize      := "15px",
            fontWeight    := ("800"),
            letterSpacing := "-0.2px",
            color         := "#FFFFFF",
            state.i18n.t("brand-name")
          ),
          span(fontSize := "11px", color := sidebarMuted, fontWeight := ("600"), state.i18n.t("adm-brand-subtitle"))
        )
      ), // Navigation Links
      navSignal.render { case (activeRoute, dashOpt) =>
        navTag(
          flexDirection.column,
          gap        := "3px",
          flexGrow   := "1",
          aria.label := "Backoffice",
          UI.fragment(
            navItems.map { item =>
              val active = isActive(item, activeRoute)
              button(
                cls          := (if active then "mp-admin-nav-btn-active" else "mp-admin-nav-btn"),
                aria.current := (if active then "page" else "false"),
                onClick.run(state.navigate(item.route)),
                span(
                  color := (if active then sidebarAccent else sidebarMuted),
                  flexDirection.row,
                  Icons(item.icon, 18)
                ),
                span(flexGrow := "1", minWidth := "0px", state.i18n.t(item.labelKey)),
                (navCount(item, dashOpt) match
                  case Some(cnt) => span(cls := "mp-admin-nav-count", cnt.toString)
                  case None      => UI.empty
                )
              )
            }*
          )
        )
      }, // Staff Profile Card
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
            minWidth := "0px",
            flexGrow := "1",
            span(fontSize := "13px", fontWeight := ("700"), color := "#FFFFFF", staffAuth.employee.displayName.value),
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
          cls := "mp-row-wrap",
          gap := "4px",
          staffAuth.employee.roles.toList.sortBy(_.ordinal).map { r =>
            span(
              padding         := "2px 7px",
              borderRadius    := "6px",
              backgroundColor := sidebarHover,
              color           := sidebarText,
              fontSize        := "10px",
              fontWeight      := ("700"),
              letterSpacing   := "0.3px",
              r.toString
            )
          }
        ),
        div(
          flexDirection.row,
          gap := "6px",
          (onBackToStorefront match
            case Some(goBack) =>
              button(
                cls := "mp-admin-side-btn",
                onClick.run(goBack()),
                Icons(Icon.Store, 15),
                span(state.i18n.t("adm-back-to-storefront"))
              )
            case None => UI.empty
          ),
          button(
            cls        := "mp-admin-side-btn",
            flexGrow   := "0",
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
      onBackToStorefront: Option[() => IO[Unit]]
  ): UI =
    headerTag(
      cls := "mp-admin-topbar",
      div(
        cls      := "mp-row-sm",
        minWidth := "0px",
        div(
          cls := "mp-mobile-only",
          state.mobileNavOpen.render { open =>
            Controls.iconButton(
              if open then Icon.Close else Icon.Menu,
              "Menu",
              state.mobileNavOpen.updateAndGet(!_).void,
              outlined = true
            )
          }
        ), // Breadcrumb: Backoffice / <Section>
        state.route.render { r =>
          val item = navItems.find(i => isActive(i, r)).getOrElse(navItems.head)
          div(
            cls        := "mp-row-sm",
            minWidth   := "0px",
            aria.label := "Breadcrumb",
            span(
              cls        := "mp-hide-sm",
              fontSize   := "14px",
              fontWeight := ("600"),
              color      := inkMuted,
              state.i18n.t("adm-brand-subtitle")
            ),
            span(cls   := "mp-hide-sm", color := borderStrong, flexDirection.row, Icons(Icon.ChevronRight, 15)),
            span(color := brand, flexDirection.row, Icons(item.icon, 17)),
            span(
              fontSize   := "15px",
              fontWeight := ("700"),
              color      := ink,
              whiteSpace := "nowrap",
              state.i18n.t(item.labelKey)
            )
          )
        }
      ),
      div(
        cls := "mp-row-sm",
        (onBackToStorefront match
          case Some(goBack) =>
            button(
              cls := "mp-btn mp-btn-ghost mp-btn-sm mp-hide-sm",
              onClick.run(goBack()),
              Icons(Icon.Store, 15),
              span(state.i18n.t("adm-back-to-storefront"))
            )
          case None => UI.empty
        ),
        div(
          cls := "mp-hide-sm",
          Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l))
        ),
        Controls.themeToggle(state.theme, state.i18n),
        state.i18n.language.render { lang =>
          Controls
            .iconButton(Icon.Refresh, if lang == Language.Cs then "Obnovit" else "Refresh", state.refreshCurrentRoute)
        },
        div(
          width           := "1px",
          height          := "24px",
          backgroundColor := Palette.borderDefault,
          margin          := "0px 4px",
          cls             := "mp-hide-sm"
        ),
        button(
          cls          := "mp-btn mp-btn-ghost mp-btn-sm",
          padding      := "3px 10px 3px 3px",
          borderRadius := "999px",
          onClick.run(state.logout),
          Controls.avatar(staffAuth.employee.displayName.value, "sm"),
          span(cls := "mp-hide-sm", state.i18n.t("adm-sign-out")),
          Icons(Icon.LogOut, 15)
        )
      )
    )

  private def renderMobileNav(
      state: BackofficeState,
      onBackToStorefront: Option[() => IO[Unit]]
  ): UI =
    UI.when(state.mobileNavOpen)(
      state.route.render { activeRoute =>
        div(
          cls := "mp-admin-mobile-nav",
          UI.fragment(
            navItems.map { item =>
              val active = isActive(item, activeRoute)
              button(
                cls            := (if active then "mp-btn mp-btn-nav-active" else "mp-btn mp-btn-ghost"),
                justifyContent := "flex-start",
                width          := "100%",
                padding        := "10px 12px",
                onClick.run(state.mobileNavOpen.set(false).flatMap(_ => state.navigate(item.route))),
                Icons(item.icon, 18),
                span(state.i18n.t(item.labelKey))
              )
            }*
          ),
          div(
            flexDirection.row,
            gap        := "8px",
            alignItems := "center",
            padding    := "10px 0px 2px 0px",
            borderTop  := s"1px solid ${Palette.borderDefault}",
            Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l)),
            (onBackToStorefront match
              case Some(goBack) =>
                button(
                  cls      := "mp-btn mp-btn-secondary mp-btn-sm",
                  flexGrow := "1",
                  onClick.run(state.mobileNavOpen.set(false).flatMap(_ => goBack())),
                  Icons(Icon.Store, 15),
                  span(state.i18n.t("adm-back-to-storefront"))
                )
              case None => UI.empty
            )
          )
        )
      }
    )

  private def renderToast(state: BackofficeState): UI =
    state.toast.render {
      case None      => UI.empty
      case Some(msg) => Controls.toast(msg, state.dismissToast)
    }
