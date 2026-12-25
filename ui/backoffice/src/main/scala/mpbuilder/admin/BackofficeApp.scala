package mpbuilder.admin

import com.raquo.laminar.api.L.{Button as _, *}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.admin.theme.AdminTheme.AdminPalette.*
import mpbuilder.admin.views.*
import mpbuilder.backoffice.{BackofficeDashboardSummary, StaffAuthResult}
import mpbuilder.shared.Language
import mpbuilder.ui.kit.form.FieldIssue
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.kit.components.{Button, Controls, Icons, LoadingIndicators}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.theme.KitTheme.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Complete responsive Backoffice SPA shell (Login gate, Left Sidebar, Mobile Nav, Topbar, Routed Views & Toasts). */
object BackofficeApp:

  def render(
      state: BackofficeState,
      onBackToStorefront: Option[() => UIO[Unit]] = None,
      networkActivity: Option[Signal[Int]] = None
  ): HtmlElement =
    // The pages are built once and keep their state (tables, half-filled forms) while others are shown.
    val login       = AdminLoginView.render(state, onBackToStorefront)
    val dashboard   = DashboardView.render(state)
    val orderIntake = OrderIntakeView.render(state)
    val orderDetail = OrderDetailView.render(state)
    val catalog     = CatalogManagerView.render(state)
    val pricing     = PricingManagerView.render(state)
    val customers   = CustomerManagerView.render(state)
    val settings    = StaffSettingsView.render(state)

    val page = state.route.map {
      case AdminRoute.Dashboard        => dashboard
      case AdminRoute.Orders           => orderIntake
      case AdminRoute.OrderDetail(_)   => orderDetail
      case AdminRoute.Catalog          => catalog
      case AdminRoute.Pricing          => pricing
      case AdminRoute.Customers        => customers
      case AdminRoute.StaffAndSettings => settings
    }.distinctByRef

    def shell(staff: Signal[StaffAuthResult]): HtmlElement =
      div(
        cls := "mp-admin-shell",
        renderSidebar(state, staff, onBackToStorefront),
        div(
          cls := "mp-admin-workspace",
          // Sticky wrapper so the mobile nav opens under the topbar at the current scroll position
          div(
            cls := "mp-admin-topbar-wrap",
            renderTopbar(state, staff, onBackToStorefront),
            renderMobileNav(state, onBackToStorefront)
          ),
          mainTag(cls := "mp-admin-content", renderError(state), child <-- page)
        )
      )

    val shellUI = div(
      display.contents,
      child <-- state.auth.signal.splitOption((_, staff) => shell(staff), ifEmpty = login)
    )

    div(
      display.contents,
      networkActivity.map(LoadingIndicators.networkBar(_, state.i18n.t("net-loading"))).getOrElse(emptyNode),
      shellUI,
      state.artworkPreview.render(state.i18n.language, url => state.notifyLinkCopied(url)),
      renderToast(state)
    )

  /** The dismissible banner for what went wrong outside a form. */
  private def renderError(state: BackofficeState): Mod[HtmlElement] =
    given AppI18n[Language] = state.i18n
    child.maybe <-- state.errorBanner.map(
      _.map(issue =>
        div(
          role := "alert",
          rowBetween,
          padding         := "10px 10px 10px 14px",
          borderRadius    := "12px",
          backgroundColor := roseSoft,
          border          := s"1px solid ${roseBorder}",
          color           := roseInk,
          div(
            rowSm,
            Icons(Icon.AlertTriangle, 17),
            span(fontSize := "13px", fontWeight := "600", child.text <-- FieldIssue.text(issue))
          ),
          Button.icon(Icon.Close, state.i18n.t("adm-dismiss"), state.dismissError).small.mods(color := roseInk).ui
        )
      )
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

  private def navCount(item: NavItem, dashOpt: Option[BackofficeDashboardSummary]): Option[Int] =
    item.route match
      case AdminRoute.Orders    => dashOpt.map(_.ordersAwaitingIntake).filter(_ > 0)
      case AdminRoute.Customers => dashOpt.map(_.pendingB2BCustomers).filter(_ > 0)
      case _                    => None

  private def renderSidebar(
      state: BackofficeState,
      staff: Signal[StaffAuthResult],
      onBackToStorefront: Option[() => UIO[Unit]]
  ): Node =
    val displayName = staff.map(_.employee.displayName.value)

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
      navTag(
        flexDirection.column,
        gap      := "3px",
        flexGrow := 1.0,
        aria.label <-- state.i18n.t("adm-nav-label"),
        navItems.map { item =>
          val active = state.route.mapDistinct(isActive(item, _))
          button(
            typ := "button",
            cls <-- active.map(if _ then "mp-admin-nav-btn-active" else "mp-admin-nav-btn"),
            aria.current <-- active.map(if _ then "page" else "false"),
            onClick.run(state.navigate(item.route)),
            span(
              color <-- active.map(if _ then sidebarAccent else sidebarMuted),
              flexDirection.row,
              Icons(item.icon, 18)
            ),
            span(flexGrow := 1.0, minWidth := "0", child.text <-- state.i18n.t(item.labelKey)),
            child.maybe <-- state.dashboard
              .mapDistinct(navCount(item, _))
              .map(_.map(count => span(cls := "mp-admin-nav-count", count.toString)))
          )
        }
      ),

      // Staff Profile Card
      div(
        cls := "mp-admin-profile",
        div(
          flexDirection.row,
          alignItems := "center",
          gap        := "10px",
          child <-- displayName.map(Controls.avatar(_)),
          div(
            flexDirection.column,
            gap      := "1px",
            minWidth := "0",
            flexGrow := 1.0,
            span(fontSize := "13px", fontWeight := "700", color := "white", child.text <-- displayName),
            span(
              fontSize     := "11px",
              color        := sidebarMuted,
              overflow     := "hidden",
              textOverflow := "ellipsis",
              whiteSpace   := "nowrap",
              child.text <-- staff.map(_.employee.email.value)
            )
          )
        ),
        div(
          rowWrap,
          gap := "4px",
          children <-- staff.map(
            _.employee.roles.toList
              .sortBy(_.ordinal)
              .map(r =>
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
              )
          )
        ),
        div(
          flexDirection.row,
          gap := "6px",
          onBackToStorefront.map(goBack =>
            button(
              typ := "button",
              cls := "mp-admin-side-btn",
              onClick.run(goBack()),
              Icons(Icon.Store, 15),
              span(child.text <-- state.i18n.t("adm-back-to-storefront"))
            )
          ),
          button(
            typ      := "button",
            cls      := "mp-admin-side-btn",
            flexGrow := 0.0,
            aria.label <-- state.i18n.t("adm-sign-out"),
            onClick.run(state.logout),
            Icons(Icon.LogOut, 15)
          )
        )
      )
    )

  private def renderTopbar(
      state: BackofficeState,
      staff: Signal[StaffAuthResult],
      onBackToStorefront: Option[() => UIO[Unit]]
  ): Node =
    headerTag(
      cls := "mp-admin-topbar",
      div(
        rowSm,
        minWidth := "0",
        div(
          cls := "mp-mobile-only",
          child <-- state.mobileNavOpen.map(open =>
            Button
              .icon(
                if open then Icon.Close else Icon.Menu,
                state.i18n.t("adm-menu"),
                state.mobileNavOpen.update(!_)
              )
              .secondary
              .mods(aria.expanded := open)
              .ui
          )
        ),
        // Breadcrumb: Backoffice / <Section>
        child <-- state.route.mapDistinct(r => navItems.find(isActive(_, r)).getOrElse(navItems.head)).map { item =>
          navTag(
            rowSm,
            minWidth := "0",
            aria.label <-- state.i18n.t("adm-breadcrumb"),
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
        }
      ),
      div(
        rowSm,
        onBackToStorefront.map(goBack =>
          Button(state.i18n.t("adm-back-to-storefront"), goBack()).ghost.small
            .icon(Icon.Store)
            .mods(cls := "mp-hide-sm")
            .ui
        ),
        div(
          cls := "mp-hide-sm",
          Controls.languageSwitch(state.i18n, Languages.switchOptions, l => state.setLanguage(l))
        ),
        Controls.themeToggle(state.theme, state.i18n),
        Button.icon(Icon.Refresh, state.i18n.t("adm-refresh"), state.refreshCurrentRoute).ui,
        div(width := "1px", height := "24px", backgroundColor := Palette.edge, margin := "0 4px", cls := "mp-hide-sm"),
        button(
          typ          := "button",
          cls          := "mp-btn mp-btn-ghost mp-btn-sm",
          padding      := "3px 10px 3px 3px",
          borderRadius := "999px",
          aria.label <-- state.i18n.t("adm-sign-out"),
          onClick.run(state.logout),
          child <-- staff.map(s => Controls.avatar(s.employee.displayName.value, "sm")),
          span(cls := "mp-hide-sm", child.text <-- state.i18n.t("adm-sign-out")),
          Icons(Icon.LogOut, 15)
        )
      )
    )

  private def renderMobileNav(
      state: BackofficeState,
      onBackToStorefront: Option[() => UIO[Unit]]
  ): Node =
    div(
      display.contents,
      child.maybe <-- state.mobileNavOpen.map(
        Option.when(_)(
          div(
            cls := "mp-admin-mobile-nav",
            navItems.map { item =>
              button(
                typ := "button",
                cls <-- state.route
                  .mapDistinct(isActive(item, _))
                  .map(if _ then "mp-btn mp-btn-nav-active" else "mp-btn mp-btn-ghost"),
                justifyContent := "flex-start",
                width          := "100%",
                padding        := "10px 12px",
                onClick.run(state.mobileNavOpen.set(false) *> state.navigate(item.route)),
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
              onBackToStorefront.map(goBack =>
                Button(state.i18n.t("adm-back-to-storefront"), state.mobileNavOpen.set(false) *> goBack()).small
                  .icon(Icon.Store)
                  .mods(flexGrow := 1.0)
                  .ui
              )
            )
          )
        )
      )
    )

  private def renderToast(state: BackofficeState): Node =
    div(
      display.contents,
      child.maybe <-- state.toast.signal
        .combineLatest(state.i18n.t("adm-dismiss"))
        .map((message, dismiss) => message.map(Controls.toast(_, state.dismissToast, dismiss)))
    )
